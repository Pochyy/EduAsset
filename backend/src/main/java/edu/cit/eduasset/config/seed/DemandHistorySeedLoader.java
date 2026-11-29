package edu.cit.eduasset.config.seed;

import edu.cit.eduasset.common.time.AppClock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Dev-only second seed step: the issuance history and the prior term that Module 1's forecast needs.
 *
 * <p>{@code docs/SEED-DATA.json} has no {@code item_issuances} list and only one term, so straight
 * from {@link DevSeedLoader} every item is {@code NO_RECENT_USE}. The frontend prototype, however,
 * ships a worked sample in {@code src/data/reorder.ts} ({@code issues14}, {@code issues42},
 * {@code lastTermIssues} per item), and the API contract's §5 example is TNR out of that sample:
 * {@code burnRate 0.21}, {@code daysToDepletion 9.3}, {@code projectedDemand 6},
 * {@code status ALERT_PR_DRAFTED}. This step lays down the rows that make the real forecast
 * reproduce those numbers, so a dev database behaves like the prototype.
 *
 * <p>Why a loader step and not a Flyway migration: every date here is relative to <em>today</em>
 * (the 14- and 42-day windows, and the week-of-term position the seasonal window is taken from).
 * A migration runs once, at an arbitrary past moment, and its rows would silently age out of those
 * windows. This step recomputes them on each boot instead.
 *
 * <h2>What it writes</h2>
 * <ol>
 *   <li><b>A prior term</b> — {@code BR_season} is only non-zero when a term precedes the current
 *       one, because {@link edu.cit.eduasset.demand.forecast.ForecastService} reads last term's
 *       same-weeks window. Placed 180 days before the current term's start, which puts the seasonal
 *       window about 180 days back: far outside the 42-day window, so the two never overlap.</li>
 *   <li><b>Stock top-ups</b> — the sample's stock figures for the unit-tracked items (CTN 4, PLA 12,
 *       DRM 3) are higher than the units {@code SEED-DATA.json} provides, and stock is derived from
 *       real inventory rather than asserted. A few extra {@code IN_STOCK} units close the gap.
 *       TNR (2) already matches; A4 (40) and THRM (10) are lot-tracked and already match.</li>
 *   <li><b>Issuances</b> — per item: {@code issues14} rows inside the 14-day window,
 *       {@code issues42 - issues14} rows inside the 42-day window but outside the 14-day one, and
 *       {@code lastTermIssues} rows inside last term's seasonal window.</li>
 * </ol>
 *
 * <h2>Idempotence</h2>
 * Runs on every boot, after {@link DevSeedLoader} and regardless of whether that one skipped
 * because the main seed was already loaded. The prior term and the top-up units use fixed IDs with
 * {@code ON CONFLICT}; the issuances carry the marker actor {@link #MARKER_ACTOR} and are deleted
 * and rewritten, which both keeps the row set exact and refreshes the dates against today.
 * Issuances recorded by the application (any other actor) are never touched.
 */
@Component
@Profile("dev")
@Order(20)
public class DemandHistorySeedLoader implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(DemandHistorySeedLoader.class);

    /** Marks the rows this loader owns, so rewriting them cannot disturb real issuances. */
    static final String MARKER_ACTOR = "seed_demand";

    private static final String PRIOR_TERM_ID = "TERM-2025-S2";
    private static final int PRIOR_TERM_OFFSET_DAYS = 180;

    /** Where in each window the rows are placed. Both are comfortably inside their window. */
    private static final int SHORT_WINDOW_DAYS_AGO = 3;
    private static final int LONG_WINDOW_DAYS_AGO = 30;

    /**
     * One row of the frontend's {@code src/data/reorder.ts} sample.
     *
     * @param itemId         catalogue item
     * @param stock          the sample's on-hand figure
     * @param unitTracked    true when stock is counted as {@code units} rows (false = lot-tracked)
     * @param issues14       issuances inside the standard 14-day window
     * @param issues42       issuances inside the 42-day low-volume window (includes the 14)
     * @param lastTermIssues issuances in the same weeks of the previous term
     */
    record SampleHistory(String itemId, int stock, boolean unitTracked,
                         int issues14, int issues42, int lastTermIssues) { }

    /**
     * Mirrors {@code initialForecast} in {@code src/data/reorder.ts}.
     * Do not change one without the other.
     */
    static final List<SampleHistory> SAMPLE = List.of(
            new SampleHistory("TNR", 2, true, 3, 8, 4),
            new SampleHistory("A4", 40, false, 22, 55, 30),
            new SampleHistory("CTN", 4, true, 2, 6, 3),
            new SampleHistory("PLA", 12, true, 4, 9, 6),
            new SampleHistory("DRM", 3, true, 1, 3, 2),
            new SampleHistory("THRM", 10, false, 0, 0, 0));

    private final JdbcTemplate jdbc;
    private final AppClock clock;

    public DemandHistorySeedLoader(JdbcTemplate jdbc, AppClock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    @Transactional
    public void run(String... args) {
        Integer items = jdbc.queryForObject("SELECT count(*) FROM items", Integer.class);
        if (items == null || items == 0) {
            log.info("No items in the database; skipping the demand history seed.");
            return;
        }

        LocalDate priorTermStart = insertPriorTerm();
        topUpStock();
        OffsetDateTime seasonalPoint = seasonalPoint(priorTermStart);
        insertIssuances(seasonalPoint);

        log.info("Demand history seed loaded (prior term {}, seasonal rows at {}).",
                priorTermStart, seasonalPoint);
    }

    // -------------------------------------------------------------------------
    // 1. The prior term
    // -------------------------------------------------------------------------

    /**
     * Inserts the term before the current one, 180 days earlier, and returns its start date.
     * Returns null when no term is marked current, in which case every BR_season stays zero.
     */
    private LocalDate insertPriorTerm() {
        List<LocalDate> current = jdbc.queryForList(
                "SELECT starts_on FROM terms WHERE is_current ORDER BY starts_on DESC LIMIT 1",
                LocalDate.class);
        if (current.isEmpty()) {
            log.warn("No current term; BR_season will be zero for every item.");
            return null;
        }

        LocalDate priorStart = current.get(0).minusDays(PRIOR_TERM_OFFSET_DAYS);
        jdbc.update("""
                INSERT INTO terms (term_id, label, starts_on, weeks_in_term, is_current)
                VALUES (?, '2025 Second Semester', ?, 16, false)
                ON CONFLICT (term_id) DO UPDATE SET starts_on = excluded.starts_on
                """,
                PRIOR_TERM_ID, priorStart);
        return priorStart;
    }

    /**
     * The instant the seasonal rows are written at.
     *
     * <p>{@code ForecastService} takes last term's window as {@code [end - triggerDays, end)} where
     * {@code end = priorTermStart + daysIntoCurrentTerm}, at start of day. Half a day before that
     * end is inside the window for every trigger value in the catalogue (the smallest is 21 days).
     */
    private OffsetDateTime seasonalPoint(LocalDate priorTermStart) {
        if (priorTermStart == null) {
            return null;
        }
        LocalDate currentStart = priorTermStart.plusDays(PRIOR_TERM_OFFSET_DAYS);
        long daysIntoTerm = ChronoUnit.DAYS.between(currentStart, clock.today());
        return priorTermStart.plusDays(daysIntoTerm)
                .atStartOfDay()
                .atOffset(clock.now().getOffset())
                .minusHours(12);
    }

    // -------------------------------------------------------------------------
    // 2. Stock top-ups for the unit-tracked sample items
    // -------------------------------------------------------------------------

    /**
     * Adds {@code IN_STOCK} units until each unit-tracked sample item holds the sample's stock.
     *
     * <p>The shortfall is measured against the units the main seed supplied — rows this loader
     * added are excluded from the count — so the same number of fixed asset IDs is generated on
     * every boot and the repeat insert is a no-op.
     */
    private void topUpStock() {
        jdbc.update("""
                INSERT INTO delivery_records (delivery_record_id, type, delivered_on)
                VALUES ('DR-DEMO', 'DR', ?)
                ON CONFLICT DO NOTHING
                """,
                clock.today().minusDays(PRIOR_TERM_OFFSET_DAYS));

        for (SampleHistory s : SAMPLE) {
            if (!s.unitTracked()) {
                continue;
            }
            Integer seeded = jdbc.queryForObject("""
                    SELECT count(*) FROM units
                     WHERE item_id = ? AND inventory_status = 'IN_STOCK'
                       AND asset_id NOT LIKE 'DEMO-%'
                    """,
                    Integer.class, s.itemId());
            int needed = s.stock() - (seeded == null ? 0 : seeded);
            for (int i = 1; i <= needed; i++) {
                String assetId = "DEMO-%s-%03d".formatted(s.itemId(), i);
                jdbc.update("""
                        INSERT INTO units (asset_id, item_id, serial_number, location,
                            inventory_status, health_state, delivery_record_id, qr_payload)
                        VALUES (?, ?, ?, 'Property storeroom', 'IN_STOCK', 'NOT_APPLICABLE',
                                'DR-DEMO', ?)
                        ON CONFLICT DO NOTHING
                        """,
                        assetId, s.itemId(), "SN-" + assetId, "/items/" + assetId);
            }
            if (needed > 0) {
                log.debug("Topped up {} with {} IN_STOCK unit(s) to reach the sample stock {}.",
                        s.itemId(), needed, s.stock());
            }
        }
    }

    // -------------------------------------------------------------------------
    // 3. The issuance history
    // -------------------------------------------------------------------------

    private void insertIssuances(OffsetDateTime seasonalPoint) {
        jdbc.update("DELETE FROM item_issuances WHERE actor_id = ?", MARKER_ACTOR);

        OffsetDateTime inShortWindow = clock.now().minusDays(SHORT_WINDOW_DAYS_AGO);
        OffsetDateTime inLongWindowOnly = clock.now().minusDays(LONG_WINDOW_DAYS_AGO);

        for (SampleHistory s : SAMPLE) {
            issue(s.itemId(), s.issues14(), inShortWindow);
            // issues42 is cumulative over 42 days, so only the remainder goes in the older slot.
            issue(s.itemId(), Math.max(0, s.issues42() - s.issues14()), inLongWindowOnly);
            if (seasonalPoint != null) {
                issue(s.itemId(), s.lastTermIssues(), seasonalPoint);
            }
        }
    }

    /** Writes {@code n} single-quantity issuances for an item at one instant. */
    private void issue(String itemId, int n, OffsetDateTime at) {
        for (int i = 0; i < n; i++) {
            jdbc.update("""
                    INSERT INTO item_issuances (item_id, quantity, source, actor_id, issued_at)
                    VALUES (?, 1, 'SEED', ?, ?)
                    """,
                    itemId, MARKER_ACTOR, at);
        }
    }
}
