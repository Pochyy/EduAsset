package edu.cit.eduasset.integrity;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The nightly integrity checks (FR-3.25, FR-3.27) against the real schema and the dev seed.
 *
 * <p>These call {@link IntegrityCheckService} directly rather than through the scheduler:
 * {@code IntegrityCheckJob} is {@code @Profile("!test")} for exactly that reason, like
 * {@code ForecastRefreshJob}.
 *
 * <p><b>The seed carries no usage history</b>, so every unit's {@code last_activity_at},
 * issuances and history rows are empty and {@code created_at} is seed time. A fresh seed is
 * therefore not dormant in any unit, which is correct — there is nothing to be dormant against.
 * Each case below sets up the activity it wants to test.
 *
 * <p>Two seeded open {@code DORMANT} flags exist, on {@code WIL-3DP-001} and {@code LAM-0001};
 * {@code WIL-3DP-001} is the fixture for "do not raise a second flag".
 */
@SpringBootTest
@ActiveProfiles({"test", "dev"})
// Each test rolls back: audit_log is append-only, so it cannot be cleaned between tests.
@Transactional
class IntegrityCheckServiceTest {

    /** OPERATIONAL, IN_USE in WIL-LAB-3, with no issuance or history rows in the seed. */
    private static final String QUIET_UNIT = "MON-0031";
    /** Another OPERATIONAL unit in the same room, used as the recently-active control. */
    private static final String BUSY_UNIT = "KB-0031";
    /** OPERATIONAL in WIL-LAB-3; used for the "history counts as use" case. */
    private static final String HANDLED_UNIT = "SHR-0003";
    /** Already carries an open DORMANT flag (seed f3). */
    private static final String ALREADY_FLAGGED = "WIL-3DP-001";
    /** RETIRED and CONDEMNED_BER: out of scope however long it has sat there. */
    private static final String RETIRED_UNIT = "KB-0007";

    /** The lab the seed's open LOCATION_RATE flag (f9) is attached to. */
    private static final String OUTLIER_LAB = "WIL-LAB-3";

    private static final int DAY = 1;

    static EmbeddedPostgres pg;

    static {
        try {
            pg = EmbeddedPostgres.start();
        } catch (Exception ex) {
            throw new ExceptionInInitializerError(ex);
        }
    }

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",        () -> pg.getJdbcUrl("postgres", "postgres"));
        registry.add("spring.datasource.username",   () -> "postgres");
        registry.add("spring.datasource.password",   () -> "");
        registry.add("eduasset.jwt.secret",          () -> "test-secret-not-for-production-32ch!");
        registry.add("eduasset.jwt.ttl-hours",       () -> "8");
        registry.add("eduasset.supabase.url",        () -> "http://localhost:9999");
        registry.add("eduasset.supabase.secret-key", () -> "test-key");
        registry.add("eduasset.supabase.bucket",     () -> "test-bucket");
        registry.add("eduasset.supabase.signed-url-ttl-seconds", () -> "60");
        registry.add("eduasset.cors.allowed-origins", () -> "http://localhost:5173");
        registry.add("eduasset.seed.path", () -> {
            String base = System.getProperty("user.dir");
            return java.nio.file.Paths.get(base).getParent()
                    .resolve("docs/SEED-DATA.json").toAbsolutePath().toString();
        });
        registry.add("eduasset.seed.user-password",   () -> "DevPassword1!");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
    }

    @Autowired IntegrityCheckService checks;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    /** Sets a unit's recorded use to N days ago via {@code last_activity_at}. */
    private void lastActive(String assetId, int daysAgo) {
        jdbc.update("UPDATE units SET last_activity_at = now() - make_interval(days => ?) "
                + "WHERE asset_id = ?", daysAgo, assetId);
    }

    /**
     * Reviews the seed's open {@code LOCATION_RATE} flag on WIL-LAB-3 (f9).
     *
     * <p>{@code AuditFlagService.create} is idempotent on (type, entityId) among open flags, so
     * while f9 is open the check correctly declines to raise a second one — which is the behaviour
     * {@link LocationRate#doesNotDuplicateAnOpenFlag} pins. Every other case here needs to see the
     * flag the check itself raises, so it closes f9 first.
     */
    private void reviewSeededLocationRateFlag() {
        jdbc.update("""
                UPDATE audit_flags SET reviewed = true, reviewed_by = 'usr_01',
                       reviewed_at = now(), review_note = 'Closed by the test fixture.'
                 WHERE id = 'f9'
                """);
    }

    /**
     * Sets the dormancy threshold.
     *
     * <p>The raw update has to be followed by clearing the persistence context, because
     * {@code PolicyService.current()} reads the singleton row through JPA: once this test's
     * transaction has loaded it, the first-level cache would keep serving the old
     * {@code dormantDays} however many times the column is updated underneath it. Production never
     * hits this — each nightly run reads the policy in a transaction of its own — so it is a
     * harness concern, not a behaviour under test.
     */
    private void dormantDays(int days) {
        jdbc.update("UPDATE policy_settings SET dormant_days = ? WHERE id = 1", days);
        em.flush();
        em.clear();
    }

    /**
     * Audit flags and audit entries are written through JPA, so the raw-SQL assertions below only
     * see them once the persistence context has been flushed. The test transaction is never
     * committed, so this is the only thing that makes those writes visible to JdbcTemplate.
     */
    private void flush() {
        em.flush();
    }

    private int openFlagCount(String type, String entityId) {
        flush();
        return jdbc.queryForObject("""
                SELECT count(*) FROM audit_flags
                 WHERE type = ? AND entity_id = ? AND reviewed = false
                """, Integer.class, type, entityId);
    }

    /** Inserts {@code count} COMPLETED replacements whose old unit sits in {@code labId}. */
    private void completedReplacements(String labId, int count, int daysAgo) {
        var oldUnits = jdbc.queryForList("""
                SELECT asset_id FROM units WHERE lab_id = ? ORDER BY asset_id
                """, String.class, labId);
        var spares = jdbc.queryForList("""
                SELECT asset_id FROM units WHERE lab_id IS NULL AND inventory_status = 'IN_STOCK'
                 ORDER BY asset_id
                """, String.class);
        assertThat(oldUnits.size()).as("seeded units in %s", labId).isGreaterThanOrEqualTo(count);
        assertThat(spares.size()).as("spare IN_STOCK units").isGreaterThanOrEqualTo(count);

        for (int i = 0; i < count; i++) {
            jdbc.update("""
                    INSERT INTO replacements (replacement_id, old_asset_id, new_asset_id, reason,
                        requester_name, status, requested_at, completed_at)
                    VALUES (?, ?, ?, 'Test fixture replacement.', 'Test', 'COMPLETED',
                            now() - make_interval(days => ?), now() - make_interval(days => ?))
                    """,
                    "RRT-%s-%d".formatted(labId.replace("-", ""), i),
                    oldUnits.get(i), spares.get(i), daysAgo + 1, daysAgo);
        }
    }

    // -------------------------------------------------------------------------

    @Nested
    @DisplayName("dormant units (FR-3.27)")
    class Dormancy {

        @Test
        @DisplayName("an OPERATIONAL unit unused for longer than policy.dormantDays is flagged")
        void flagsAUnitPastTheThreshold() {
            dormantDays(60);
            lastActive(QUIET_UNIT, 100 * DAY);
            assertThat(openFlagCount("DORMANT", QUIET_UNIT)).isZero();

            int flagged = checks.flagDormantUnits();

            assertThat(flagged).isPositive();
            assertThat(openFlagCount("DORMANT", QUIET_UNIT)).isEqualTo(1);
        }

        @Test
        @DisplayName("a unit inside the threshold is left alone")
        void leavesARecentlyUsedUnit() {
            dormantDays(60);
            lastActive(BUSY_UNIT, 10 * DAY);

            checks.flagDormantUnits();

            assertThat(openFlagCount("DORMANT", BUSY_UNIT)).isZero();
        }

        @Test
        @DisplayName("the threshold comes from policy, so raising it un-flags the same unit")
        void thresholdIsConfigurable() {
            lastActive(QUIET_UNIT, 100 * DAY);

            dormantDays(120);
            checks.flagDormantUnits();
            assertThat(openFlagCount("DORMANT", QUIET_UNIT))
                    .as("100 days is inside a 120-day threshold").isZero();

            dormantDays(90);
            checks.flagDormantUnits();
            assertThat(openFlagCount("DORMANT", QUIET_UNIT))
                    .as("100 days is past a 90-day threshold").isEqualTo(1);
        }

        @Test
        @DisplayName("an issuance counts as recorded use even when last_activity_at is stale")
        void issuanceCountsAsUse() {
            dormantDays(60);
            lastActive(QUIET_UNIT, 100 * DAY);
            jdbc.update("""
                    INSERT INTO item_issuances (item_id, quantity, asset_id, source, actor_id, issued_at)
                    SELECT item_id, 1, asset_id, 'SEED', 'usr_01', now() - make_interval(days => 5)
                      FROM units WHERE asset_id = ?
                    """, QUIET_UNIT);

            checks.flagDormantUnits();

            assertThat(openFlagCount("DORMANT", QUIET_UNIT)).isZero();
        }

        @Test
        @DisplayName("a unit_history entry counts as recorded use")
        void historyCountsAsUse() {
            dormantDays(60);
            lastActive(HANDLED_UNIT, 100 * DAY);
            jdbc.update("""
                    INSERT INTO unit_history (asset_id, event, actor_id, actor_name, detail, at)
                    VALUES (?, 'SERIAL_CORRECTED', 'usr_01', 'Property Custodian',
                            'Serial number corrected.', now() - make_interval(days => 3))
                    """, HANDLED_UNIT);

            checks.flagDormantUnits();

            assertThat(openFlagCount("DORMANT", HANDLED_UNIT)).isZero();
        }

        /** SRS v1.0 FR-3.27: a QR scan logged for the unit is recorded use. */
        @Test
        @DisplayName("a reconciliation QR scan counts as recorded use")
        void reconciliationScanCountsAsUse() {
            dormantDays(60);
            lastActive(QUIET_UNIT, 100 * DAY);
            jdbc.update("""
                    INSERT INTO reconciliation_sessions (session_id, room_id, frequency, status, created_by)
                    VALUES ('RS-TEST-DORMANT', 'WIL-LAB-3', 'ONCE', 'IN_PROGRESS', 'usr_01')
                    """);
            jdbc.update("""
                    INSERT INTO reconciliation_scans (session_id, asset_id, scanned_by, at)
                    VALUES ('RS-TEST-DORMANT', ?, 'usr_01', now() - make_interval(days => 2))
                    """, QUIET_UNIT);

            checks.flagDormantUnits();

            assertThat(openFlagCount("DORMANT", QUIET_UNIT)).isZero();
        }

        @Test
        @DisplayName("a unit with no activity at all falls back to created_at, so a fresh seed is quiet")
        void fallsBackToCreatedAt() {
            dormantDays(60);
            // Nothing is touched: every seeded row has a null last_activity_at and a created_at of
            // seed time, so no unit has been idle for 60 days yet.
            int flagged = checks.flagDormantUnits();

            assertThat(flagged).isZero();
            assertThat(openFlagCount("DORMANT", QUIET_UNIT)).isZero();
        }

        @Test
        @DisplayName("no second flag for a unit that already has an open one")
        void doesNotDuplicateAnOpenFlag() {
            dormantDays(60);
            lastActive(ALREADY_FLAGGED, 200 * DAY);
            assertThat(openFlagCount("DORMANT", ALREADY_FLAGGED))
                    .as("the seed's f3").isEqualTo(1);

            checks.flagDormantUnits();
            checks.flagDormantUnits();

            assertThat(openFlagCount("DORMANT", ALREADY_FLAGGED)).isEqualTo(1);
            flush();
            Integer total = jdbc.queryForObject(
                    "SELECT count(*) FROM audit_flags WHERE type = 'DORMANT' AND entity_id = ?",
                    Integer.class, ALREADY_FLAGGED);
            assertThat(total).isEqualTo(1);
        }

        @Test
        @DisplayName("a reviewed flag does not stop a later one: the pattern can recur")
        void aReviewedFlagCanBeRaisedAgain() {
            dormantDays(60);
            lastActive(ALREADY_FLAGGED, 200 * DAY);
            jdbc.update("""
                    UPDATE audit_flags SET reviewed = true, reviewed_by = 'usr_01',
                           reviewed_at = now(), review_note = 'Reallocated to WIL Lab 2.'
                     WHERE id = 'f3'
                    """);

            checks.flagDormantUnits();

            assertThat(openFlagCount("DORMANT", ALREADY_FLAGGED)).isEqualTo(1);
        }

        @Test
        @DisplayName("a RETIRED or CONDEMNED unit is never dormant")
        void ignoresRetiredUnits() {
            dormantDays(60);
            lastActive(RETIRED_UNIT, 400 * DAY);

            checks.flagDormantUnits();

            assertThat(openFlagCount("DORMANT", RETIRED_UNIT)).isZero();
        }

        @Test
        @DisplayName("the job runs as the system actor and audits what it flagged")
        void auditsAsSystem() {
            dormantDays(60);
            lastActive(QUIET_UNIT, 100 * DAY);

            checks.flagDormantUnits();

            flush();
            Integer entries = jdbc.queryForObject("""
                    SELECT count(*) FROM audit_log
                     WHERE action = 'DORMANT_UNIT_FLAGGED' AND entity_id = ? AND actor_id = 'system'
                    """, Integer.class, QUIET_UNIT);
            assertThat(entries).isEqualTo(1);
        }
    }

    @Nested
    @DisplayName("location replacement rate (FR-3.25)")
    class LocationRate {

        @Test
        @DisplayName("a lab well above its peers is flagged")
        void flagsAnOutlierLab() {
            reviewSeededLocationRateFlag();
            completedReplacements(OUTLIER_LAB, 4, 3);
            completedReplacements("WIL-LAB-1", 1, 3);
            completedReplacements("WIL-LAB-2", 1, 3);

            int flagged = checks.flagLocationRateOutliers();

            assertThat(flagged).isEqualTo(1);
            assertThat(openFlagCount("LOCATION_RATE", OUTLIER_LAB)).isEqualTo(1);
            assertThat(openFlagCount("LOCATION_RATE", "WIL-LAB-1")).isZero();
            assertThat(openFlagCount("LOCATION_RATE", "WIL-LAB-2")).isZero();
        }

        @Test
        @DisplayName("a lab below the minimum-replacements floor is not flagged, however quiet its peers")
        void respectsTheMinimumFloor() {
            reviewSeededLocationRateFlag();
            // Two is above 2x a median of zero, but below the floor: one or two replacements in a
            // quiet period is not a pattern.
            completedReplacements(OUTLIER_LAB, 2, 3);

            int flagged = checks.flagLocationRateOutliers();

            assertThat(flagged).isZero();
            assertThat(openFlagCount("LOCATION_RATE", OUTLIER_LAB)).isZero();
        }

        @Test
        @DisplayName("a lab at the floor but not above the multiple is not flagged")
        void respectsTheMultiple() {
            reviewSeededLocationRateFlag();
            completedReplacements(OUTLIER_LAB, 3, 3);
            completedReplacements("WIL-LAB-1", 3, 3);
            completedReplacements("WIL-LAB-2", 2, 3);

            int flagged = checks.flagLocationRateOutliers();

            // Median of WIL-LAB-3's peers is 2.5, and 3 is below 2 x 2.5. WIL-LAB-1 is in the same
            // position against a median of 2.5, and WIL-LAB-2 is under the floor.
            assertThat(flagged).isZero();
            assertThat(openFlagCount("LOCATION_RATE", OUTLIER_LAB)).isZero();
        }

        @Test
        @DisplayName("replacements outside the policy window do not count")
        void onlyCountsTheWindow() {
            reviewSeededLocationRateFlag();
            Integer window = jdbc.queryForObject(
                    "SELECT forecast_window_days FROM policy_settings WHERE id = 1", Integer.class);
            completedReplacements(OUTLIER_LAB, 4, window + 10);
            completedReplacements("WIL-LAB-1", 1, 3);

            int flagged = checks.flagLocationRateOutliers();

            assertThat(flagged).isZero();
            assertThat(openFlagCount("LOCATION_RATE", OUTLIER_LAB)).isZero();
        }

        @Test
        @DisplayName("an unfinished replacement does not count")
        void onlyCountsCompleted() {
            reviewSeededLocationRateFlag();
            completedReplacements(OUTLIER_LAB, 4, 3);
            int updated = jdbc.update("""
                    UPDATE replacements SET status = 'PENDING_SECOND_APPROVAL', completed_at = NULL
                     WHERE replacement_id LIKE 'RRT-WILLAB3-%'
                    """);
            assertThat(updated).as("the four fixture rows were reopened").isEqualTo(4);
            completedReplacements("WIL-LAB-1", 1, 3);

            int flagged = checks.flagLocationRateOutliers();

            assertThat(flagged).isZero();
            assertThat(openFlagCount("LOCATION_RATE", OUTLIER_LAB)).isZero();
        }

        @Test
        @DisplayName("no second flag for a lab that already has an open one")
        void doesNotDuplicateAnOpenFlag() {
            // The seed's f9 is left open on purpose: it is the "already flagged" case.
            assertThat(openFlagCount("LOCATION_RATE", OUTLIER_LAB)).isEqualTo(1);
            completedReplacements(OUTLIER_LAB, 4, 3);
            completedReplacements("WIL-LAB-1", 1, 3);

            int flagged = checks.flagLocationRateOutliers();
            checks.flagLocationRateOutliers();

            assertThat(flagged).isZero();
            assertThat(openFlagCount("LOCATION_RATE", OUTLIER_LAB)).isEqualTo(1);
        }

        @Test
        @DisplayName("the seed alone raises nothing: its one replacement is a DRAFT")
        void seedAloneIsQuiet() {
            reviewSeededLocationRateFlag();

            int flagged = checks.flagLocationRateOutliers();

            assertThat(flagged).isZero();
        }

        @Test
        @DisplayName("the flag is audited as the system actor")
        void auditsAsSystem() {
            reviewSeededLocationRateFlag();
            completedReplacements(OUTLIER_LAB, 4, 3);
            completedReplacements("WIL-LAB-1", 1, 3);

            checks.flagLocationRateOutliers();

            flush();
            Integer entries = jdbc.queryForObject("""
                    SELECT count(*) FROM audit_log
                     WHERE action = 'LOCATION_RATE_FLAGGED' AND entity_id = ?
                       AND actor_id = 'system'
                    """, Integer.class, OUTLIER_LAB);
            assertThat(entries).isEqualTo(1);
        }
    }
}
