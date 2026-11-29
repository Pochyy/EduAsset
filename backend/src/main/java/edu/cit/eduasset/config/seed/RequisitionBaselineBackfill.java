package edu.cit.eduasset.config.seed;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.cit.eduasset.config.EduAssetProperties;
import java.io.File;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Dev-only third seed step: brings a database that was seeded before V2 up to date.
 *
 * <p>{@link DevSeedLoader} skips entirely once any user exists, which is the right guard for a
 * loader that writes the whole seed — but it means two things added to {@code SEED-DATA.json}
 * after a shared dev database was first populated never arrive:
 *
 * <ol>
 *   <li><b>{@code lab_item_baselines}</b> (V2) — the H_base and consumption-to-date that
 *       {@code POST /requisitions} reads. Without a row, every item looks like
 *       {@code NO_BASELINE} and every lab request locks for manual review.</li>
 *   <li><b>{@code users.lab_id} for lab users</b> — {@code AuthenticatedUser.canAccessLab} treats
 *       a null lab as belonging to no lab, so a lab user cannot submit for any lab at all.</li>
 * </ol>
 *
 * <p>Like {@link DemandHistorySeedLoader}, this runs on every boot regardless of whether the main
 * seed skipped, and is written to be safe to run against a database that already has real data.
 *
 * <h2>Idempotence</h2>
 * Strictly additive. Baselines insert with {@code ON CONFLICT DO NOTHING}, so a lab that has
 * already begun consuming this term keeps its own figures rather than being reset to the seed's.
 * The lab assignment is {@code WHERE lab_id IS NULL}, so a user who has been moved to another lab
 * is left where they are. Nothing here updates or deletes an existing row.
 */
@Component
@Profile("dev")
@Order(15)
public class RequisitionBaselineBackfill implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(RequisitionBaselineBackfill.class);

    private static final List<String> LAB_ROLES = List.of("LAB_ASSISTANT", "LAB_MANAGER");

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final EduAssetProperties props;

    public RequisitionBaselineBackfill(JdbcTemplate jdbc, ObjectMapper mapper,
                                       EduAssetProperties props) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.props = props;
    }

    @Override
    @Transactional
    public void run(String... args) throws Exception {
        Map<String, Object> seed = readSeed();
        if (seed == null) {
            return;
        }
        int labs = backfillUserLabs(seed);
        int baselines = backfillBaselines(seed);
        if (labs > 0 || baselines > 0) {
            log.info("Requisition backfill: {} lab user(s) assigned a lab, {} baseline row(s) added.",
                    labs, baselines);
        } else {
            log.debug("Requisition backfill: nothing missing.");
        }
    }

    /**
     * Sets {@code lab_id} on seed lab users that have none, from the {@code labId} now carried in
     * {@code SEED-DATA.json}. Matched on the seed's user ID, and only where the column is null.
     */
    @SuppressWarnings("unchecked")
    private int backfillUserLabs(Map<String, Object> seed) {
        List<Map<String, Object>> users = (List<Map<String, Object>>) seed.get("users");
        if (users == null) {
            return 0;
        }
        int updated = 0;
        for (Map<String, Object> u : users) {
            String labId = (String) u.get("labId");
            String role = (String) u.get("role");
            if (labId == null || role == null || !LAB_ROLES.contains(role)) {
                continue;
            }
            updated += jdbc.update(
                    "UPDATE users SET lab_id = ? WHERE id = ? AND lab_id IS NULL",
                    labId, u.get("id"));
        }
        return updated;
    }

    /**
     * Inserts the {@code requisitionBaselines} rows that are missing for the current term.
     *
     * <p>The term comes from {@code terms.is_current} rather than a constant: a shared dev database
     * may have been rolled on to a later term, and a baseline filed against the wrong term would
     * not be read by anything.
     *
     * <p>A row whose lab or item is not in this database is skipped rather than failing the boot —
     * the seed describes three labs, and a database may legitimately hold fewer.
     */
    @SuppressWarnings("unchecked")
    private int backfillBaselines(Map<String, Object> seed) {
        List<Map<String, Object>> rows = (List<Map<String, Object>>) seed.get("requisitionBaselines");
        if (rows == null || rows.isEmpty()) {
            return 0;
        }
        String termId = currentTermId();
        if (termId == null) {
            log.warn("No current term in the database; skipping the requisition baseline backfill.");
            return 0;
        }

        int inserted = 0;
        for (Map<String, Object> b : rows) {
            String labId = (String) b.get("labId");
            String itemId = (String) b.get("itemId");
            if (!exists("labs", "lab_id", labId) || !exists("items", "item_id", itemId)) {
                log.debug("Skipping baseline {}/{}: lab or item not in this database.", labId, itemId);
                continue;
            }
            inserted += jdbc.update("""
                    INSERT INTO lab_item_baselines
                        (lab_id, item_id, term_id, baseline_volume, current_term_volume)
                    VALUES (?,?,?,?,?)
                    ON CONFLICT (lab_id, item_id, term_id) DO NOTHING
                    """,
                    labId, itemId, termId,
                    b.get("baselineVolume"), b.get("currentTermVolume"));
        }
        return inserted;
    }

    private String currentTermId() {
        List<String> ids = jdbc.queryForList(
                "SELECT term_id FROM terms WHERE is_current LIMIT 1", String.class);
        return ids.isEmpty() ? null : ids.get(0);
    }

    private boolean exists(String table, String column, String value) {
        Integer n = jdbc.queryForObject(
                "SELECT count(*) FROM " + table + " WHERE " + column + " = ?",
                Integer.class, value);
        return n != null && n > 0;
    }

    private Map<String, Object> readSeed() throws Exception {
        Path seedPath = Paths.get(props.seed().path()).toAbsolutePath().normalize();
        File seedFile = seedPath.toFile();
        if (!seedFile.exists()) {
            log.warn("Seed file not found: {}; skipping the requisition baseline backfill.", seedPath);
            return null;
        }
        return mapper.readValue(seedFile, new TypeReference<>() { });
    }
}
