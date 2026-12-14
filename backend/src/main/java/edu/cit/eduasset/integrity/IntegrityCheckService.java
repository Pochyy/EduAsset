package edu.cit.eduasset.integrity;

import edu.cit.eduasset.common.AuditFlagService;
import edu.cit.eduasset.common.AuditLogService;
import edu.cit.eduasset.common.enums.AuditFlagType;
import edu.cit.eduasset.common.enums.FlagSeverity;
import edu.cit.eduasset.demand.policy.PolicyService;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The passive half of the integrity controls: patterns nobody is looking at, surfaced into the
 * Audit Queue (FR-3.25 suspicious patterns, FR-3.27 dormant assets).
 *
 * <p>Run nightly by {@link IntegrityCheckJob} as the system actor. The two checks are separate
 * public methods, each with its own transaction, and the job calls them separately: a failure in
 * the replacement-rate aggregate must not roll back the dormancy flags it had already raised.
 *
 * <p>Neither check decides anything. Both raise flags, and
 * {@link AuditFlagService#create} is idempotent per (type, entityId) while a flag is open, so a
 * pattern that persists for a month produces one flag, not thirty. A flag the custodian has
 * reviewed can be raised again later, which is what you want — a unit that goes quiet again after
 * being reallocated is news a second time.
 */
@Service
public class IntegrityCheckService {

    /**
     * How many times the peer median a lab's replacement count must reach to be flagged.
     *
     * <p><b>Assumption, not a requirement.</b> Neither the SRS nor the SDD defines "replacement
     * rate far above peer locations"; seed flag {@code f9} only says "about 4x as often". Listed
     * as an open question in docs/BACKEND-PLAN.md — confirm with WIL before this goes live.
     */
    static final double LOCATION_RATE_MULTIPLE = 2.0;

    /**
     * The floor below which a lab is never flagged, however quiet its peers.
     *
     * <p><b>Assumption, not a requirement</b>, same open question as
     * {@link #LOCATION_RATE_MULTIPLE}. It exists because a multiple alone is meaningless against
     * small numbers: one replacement in a quiet period is infinitely above a median of zero, and
     * flagging it would teach the custodian to ignore the tab.
     */
    static final int LOCATION_RATE_MIN_REPLACEMENTS = 3;

    /**
     * When a unit was last put to work, as the data we actually have can answer it.
     *
     * <p>SRS v1.0 FR-3.27 defines "recorded use" as an issuance, turnover, incident, work order or
     * QR scan logged for the unit. Four sources cover that, newest wins, because each catches
     * something the others miss. {@code reconciliation_scans} is the QR scan: a unit scanned in a
     * room reconciliation was physically handled even though nothing about it changed.
     * {@code units.last_activity_at} is the column the schema nominates for this check and
     * {@code UnitStatusService} stamps it on every transition, but it is null for anything that
     * has never moved since intake. {@code item_issuances} is the real record of a unit being
     * issued. {@code unit_history} catches handling that changed no status at all — a serial
     * number corrected, a repair returned — which is still evidence somebody had the asset in
     * front of them.
     *
     * <p>{@code created_at} is the fallback when all three are empty, so a unit intaken yesterday
     * is not reported as dormant on its first night. Note it is a <em>fallback</em>, not a fourth
     * candidate in the {@code GREATEST}: a unit created long ago and used recently must read as
     * recent, and one created long ago and never used must read as old.
     *
     * <p>{@code GREATEST} ignores nulls in Postgres, which is what makes the three-way comparison
     * work without a pile of coalesces.
     */
    private static final String DORMANT_SQL = """
            SELECT u.asset_id,
                   u.location,
                   u.lab_id,
                   (now()::date - COALESCE(GREATEST(u.last_activity_at, iss.last_issued,
                                                    hist.last_at, scan.last_scanned),
                                           u.created_at)::date) AS idle_days
              FROM units u
              LEFT JOIN (SELECT asset_id, max(issued_at) AS last_issued
                           FROM item_issuances
                          WHERE asset_id IS NOT NULL
                          GROUP BY asset_id) iss ON iss.asset_id = u.asset_id
              LEFT JOIN (SELECT asset_id, max(at) AS last_at
                           FROM unit_history
                          GROUP BY asset_id) hist ON hist.asset_id = u.asset_id
              LEFT JOIN (SELECT asset_id, max(at) AS last_scanned
                           FROM reconciliation_scans
                          GROUP BY asset_id) scan ON scan.asset_id = u.asset_id
             WHERE u.health_state = 'OPERATIONAL'
               AND u.inventory_status <> 'RETIRED'
               AND COALESCE(GREATEST(u.last_activity_at, iss.last_issued, hist.last_at,
                                     scan.last_scanned),
                            u.created_at) < now() - make_interval(days => ?)
             ORDER BY u.asset_id
            """;

    /**
     * Completed replacements per lab inside the window, attributed through the <b>old</b> unit's
     * lab: the replacement happened where the broken asset was, not where the new one came from
     * (the new one is in central storage, which is no lab at all). A replacement whose old unit
     * belongs to no lab is left out rather than pooled into a phantom location.
     */
    private static final String REPLACEMENTS_BY_LAB_SQL = """
            SELECT u.lab_id, count(*) AS n
              FROM replacements r
              JOIN units u ON u.asset_id = r.old_asset_id
             WHERE r.status = 'COMPLETED'
               AND r.completed_at IS NOT NULL
               AND r.completed_at >= now() - make_interval(days => ?)
               AND u.lab_id IS NOT NULL
             GROUP BY u.lab_id
            """;

    private final JdbcTemplate jdbc;
    private final AuditFlagService flags;
    private final AuditLogService audit;
    private final PolicyService policy;

    IntegrityCheckService(JdbcTemplate jdbc, AuditFlagService flags, AuditLogService audit,
                          PolicyService policy) {
        this.jdbc = jdbc;
        this.flags = flags;
        this.audit = audit;
        this.policy = policy;
    }

    // -------------------------------------------------------------------------
    // FR-3.27: dormant assets
    // -------------------------------------------------------------------------

    /**
     * Flags every {@code OPERATIONAL} unit with no recorded use for longer than
     * {@code policy.dormantDays}, so the custodian can consider reallocating it.
     *
     * <p>The threshold is read per run, not cached, so a change in Policy Settings takes effect
     * the next night — FR-3.27 made the number configurable precisely so it could be tuned without
     * a deploy.
     *
     * <p>Retired and condemned units are out of scope: a unit nobody can use any more is supposed
     * to be idle, and flagging it would mean every write-off sat in the queue forever.
     *
     * @return how many flags this run created, not counting units that already had an open one
     */
    @Transactional
    public int flagDormantUnits() {
        int threshold = policy.current().dormantDays();
        var rows = jdbc.queryForList(DORMANT_SQL, threshold);

        int created = 0;
        for (Map<String, Object> row : rows) {
            String assetId = (String) row.get("asset_id");
            int idleDays = ((Number) row.get("idle_days")).intValue();
            String location = (String) row.get("location");

            if (flags.hasOpenFlag(AuditFlagType.DORMANT, assetId)) {
                continue;
            }
            flags.create(AuditFlagType.DORMANT, FlagSeverity.MEDIUM,
                    "%s dormant for %d days".formatted(assetId, idleDays),
                    assetId,
                    "OPERATIONAL · no recorded use for %d days".formatted(idleDays),
                    ("%s at %s is operational but has no recorded use — no issuance, no status "
                            + "change and no history entry — for %d days, past the configured "
                            + "dormancy threshold of %d. Consider reallocating it to a lab that "
                            + "needs it.")
                            .formatted(assetId, location, idleDays, threshold));
            audit.recordSystem("DORMANT_UNIT_FLAGGED", "UNIT", assetId,
                    "No recorded use for %d days (threshold %d).".formatted(idleDays, threshold));
            created++;
        }
        return created;
    }

    // -------------------------------------------------------------------------
    // FR-3.25: replacement rate by location
    // -------------------------------------------------------------------------

    /**
     * Flags a lab whose completed replacements over the policy forecast window stand out against
     * its peers: at least {@link #LOCATION_RATE_MULTIPLE} times the median of the other labs, and
     * at least {@link #LOCATION_RATE_MIN_REPLACEMENTS} of its own.
     *
     * <p>A lab replacing consumables far more often than comparable labs is either being misused
     * or has a machine quietly destroying them, and neither shows up in any single replacement
     * form — which is why this is a nightly aggregate rather than a rule inside the replacement
     * flow. The person filling in one form cannot see the rate.
     *
     * <p>The median, not the mean, so one outlier lab does not raise the bar it is being measured
     * against and hide itself.
     *
     * @return how many flags this run created
     */
    @Transactional
    public int flagLocationRateOutliers() {
        int window = policy.current().forecastWindowDays();

        Map<String, Integer> counts = new HashMap<>();
        jdbc.queryForList("SELECT lab_id FROM labs", String.class)
                .forEach(labId -> counts.put(labId, 0));
        for (Map<String, Object> row : jdbc.queryForList(REPLACEMENTS_BY_LAB_SQL, window)) {
            counts.put((String) row.get("lab_id"), ((Number) row.get("n")).intValue());
        }
        if (counts.size() < 2) {
            // Nothing to compare against: a single lab has no peers, so it cannot be an outlier.
            return 0;
        }

        int created = 0;
        for (var entry : counts.entrySet()) {
            String labId = entry.getKey();
            int own = entry.getValue();
            if (own < LOCATION_RATE_MIN_REPLACEMENTS) {
                continue;
            }
            List<Integer> peers = new ArrayList<>();
            counts.forEach((peer, n) -> {
                if (!peer.equals(labId)) {
                    peers.add(n);
                }
            });
            double peerMedian = median(peers);
            if (own < LOCATION_RATE_MULTIPLE * peerMedian) {
                continue;
            }
            if (flags.hasOpenFlag(AuditFlagType.LOCATION_RATE, labId)) {
                continue;
            }

            flags.create(AuditFlagType.LOCATION_RATE, FlagSeverity.MEDIUM,
                    "Replacement rate far above peer locations",
                    labId,
                    "%d replacements in %d days · %s".formatted(own, window, labId),
                    ("%s completed %d replacements in the last %d days against a median of %s "
                            + "across the other labs. Review for possible misuse or a recurring "
                            + "machine fault. Threshold: at least %.1fx the peer median and at "
                            + "least %d replacements of its own.")
                            .formatted(labId, own, window, formatMedian(peerMedian),
                                    LOCATION_RATE_MULTIPLE, LOCATION_RATE_MIN_REPLACEMENTS));
            audit.recordSystem("LOCATION_RATE_FLAGGED", "LAB", labId,
                    "%d replacements in %d days against a peer median of %s."
                            .formatted(own, window, formatMedian(peerMedian)));
            created++;
        }
        return created;
    }

    /** Median of an unsorted list; 0 for an empty one, so a lone lab is never a 2x outlier. */
    private static double median(List<Integer> values) {
        if (values.isEmpty()) {
            return 0;
        }
        var sorted = new ArrayList<>(values);
        sorted.sort(null);
        int mid = sorted.size() / 2;
        return sorted.size() % 2 == 1
                ? sorted.get(mid)
                : (sorted.get(mid - 1) + sorted.get(mid)) / 2.0;
    }

    private static String formatMedian(double value) {
        return value == Math.rint(value) ? String.valueOf((long) value) : String.valueOf(value);
    }
}
