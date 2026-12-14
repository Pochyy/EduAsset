package edu.cit.eduasset.units;

import edu.cit.eduasset.common.AuthenticatedUser;
import edu.cit.eduasset.common.CurrentUser;
import edu.cit.eduasset.common.enums.HealthState;
import edu.cit.eduasset.common.enums.InventoryStatus;
import edu.cit.eduasset.common.enums.Role;
import edu.cit.eduasset.common.error.ApiException;
import edu.cit.eduasset.common.error.ErrorCode;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.util.List;
import java.util.Map;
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
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link UnitStatusService} against the real V1 schema and the dev seed: every allowed transition,
 * every rejected one, slot assignment and clearing, the health chain, condemnation, and the
 * {@code unit_history} + {@code audit_log} rows written beside each change.
 *
 * <p>The transition tables come from API-CONTRACT section 3; the health edges section 3 does not spell out are
 * the ones section 7 implies and that are documented on {@link UnitStatusService#changeHealth}.
 *
 * <p>Each test rolls back: {@code audit_log} and {@code unit_history} are append-only (DB triggers
 * forbid UPDATE and DELETE), so they cannot be cleaned between tests.
 */
@SpringBootTest
@ActiveProfiles({"test", "dev"})
@Transactional
class UnitStatusServiceTest {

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

    @Autowired UnitStatusService status;
    @Autowired UnitQueryService units;
    @Autowired JdbcTemplate jdbc;
    @Autowired jakarta.persistence.EntityManager em;

    private static final CurrentUser CUSTODIAN = new AuthenticatedUser(
            "usr_01", "Marisol Cruz", "custodian@cit.edu", Role.CENTRAL_CUSTODIAN, null);
    private static final CurrentUser LAB_USER = new AuthenticatedUser(
            "usr_02", "Liza Tan", "lab.assistant@cit.edu", Role.LAB_ASSISTANT, "WIL-LAB-3");

    // --- Seed fixtures (docs/SEED-DATA.json) --------------------------------
    /** IN_STOCK / OPERATIONAL durable, no slot. */
    private static final String STOCK_KEYBOARD = "KB-0150";
    /** IN_STOCK / NOT_APPLICABLE toner for the free slot PRN01-BLK. Item TNR is not partial. */
    private static final String STOCK_TONER = "TNR-WIL-2026-002";
    /** RETURNED_EMPTY toner, out of its slot. */
    private static final String SPENT_TONER = "TNR-WIL-2026-001";
    /** IN_USE / NOT_APPLICABLE PLA spool in slot 3DP1-SPL1. Item PLA is the partial-return item. */
    private static final String SPOOL_IN_SLOT = "FIL-WIL-2026-014";
    /** IN_STOCK PLA spool. */
    private static final String STOCK_SPOOL = "FIL-WIL-2026-015";
    /** IN_USE / NOT_APPLICABLE drum in slot PRN02-DRM. Item DRM is not partial. */
    private static final String DRUM_IN_SLOT = "DRM-WIL-2026-004";
    /** RETIRED / CONDEMNED_BER keyboard. */
    private static final String CONDEMNED_KEYBOARD = "KB-0007";
    /** IN_USE / OPERATIONAL printer, no slot of its own (it owns slots). */
    private static final String HEALTHY_PRINTER = "WIL-PRN-01";
    /** IN_USE / NEEDS_MAINTENANCE printer. */
    private static final String FLAGGED_PRINTER = "WIL-PRN-02";
    /** IN_USE / UNDER_REPAIR 3D printer. */
    private static final String REPAIRING_PRINTER = "WIL-3DP-002";
    /** IN_USE / OPERATIONAL shredder, a spare durable for health tests. */
    private static final String SHREDDER = "SHR-0003";

    private static final String FREE_SLOT = "PRN01-BLK";
    private static final String SPOOL_SLOT = "3DP1-SPL1";
    private static final String EMPTY_SPOOL_SLOT = "3DP1-SPL2";

    // -----------------------------------------------------------------------
    // Helpers
    // -----------------------------------------------------------------------

    /**
     * Pushes pending JPA writes out. The audit log is written through a JPA repository while these
     * assertions read with raw JDBC, which cannot see the session's unflushed inserts. The unit and
     * history writes are JDBC and need no flush.
     */
    private void flush() {
        em.flush();
    }

    private Map<String, Object> unitRow(String assetId) {
        return jdbc.queryForMap(
                "SELECT inventory_status, health_state, slot_id, version, issued_ever,"
                        + " last_activity_at FROM units WHERE asset_id = ?", assetId);
    }

    private List<Map<String, Object>> history(String assetId) {
        return jdbc.queryForList(
                "SELECT event, actor_id, actor_name, detail FROM unit_history"
                        + " WHERE asset_id = ? ORDER BY id", assetId);
    }

    private List<Map<String, Object>> auditEntries(String assetId) {
        flush();
        return jdbc.queryForList(
                "SELECT action, actor_id, entity_type, entity_id, detail FROM audit_log"
                        + " WHERE entity_type = 'UNIT' AND entity_id = ? ORDER BY at", assetId);
    }

    private int historyCount(String assetId) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM unit_history WHERE asset_id = ?", Integer.class, assetId);
    }

    private int auditCount(String assetId) {
        flush();
        return jdbc.queryForObject(
                "SELECT count(*) FROM audit_log WHERE entity_type = 'UNIT' AND entity_id = ?",
                Integer.class, assetId);
    }

    /** Asserts the call was refused as a 409 INVALID_STATUS_TRANSITION and wrote nothing. */
    private void assertRejected(String assetId, Runnable call) {
        int historyBefore = historyCount(assetId);
        int auditBefore = auditCount(assetId);
        Map<String, Object> before = unitRow(assetId);

        assertThatThrownBy(call::run)
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.status().value()).isEqualTo(409);
                    assertThat(api.code()).isEqualTo(ErrorCode.INVALID_STATUS_TRANSITION);
                });

        assertThat(unitRow(assetId)).isEqualTo(before);
        assertThat(historyCount(assetId)).isEqualTo(historyBefore);
        assertThat(auditCount(assetId)).isEqualTo(auditBefore);
    }

    // -----------------------------------------------------------------------
    // Allowed inventory transitions
    // -----------------------------------------------------------------------

    @Nested
    @DisplayName("allowed inventory transitions (API-CONTRACT section 3)")
    class AllowedStatus {

        @Test
        @DisplayName("IN_STOCK -> IN_USE on a slot-free unit")
        void inStockToInUse() {
            status.transition(STOCK_KEYBOARD, InventoryStatus.IN_USE, CUSTODIAN, "Issued to WS 7");

            Map<String, Object> row = unitRow(STOCK_KEYBOARD);
            assertThat(row.get("inventory_status")).isEqualTo("IN_USE");
            assertThat(row.get("slot_id")).isNull();
            assertThat(row.get("issued_ever")).isEqualTo(true);
        }

        /** SRS v1.0 FR-3.08: a unit condemned or found defective before it was ever issued. */
        @Test
        @DisplayName("IN_STOCK -> RETIRED for a unit never issued (SRS v1.0 FR-3.08)")
        void inStockToRetired() {
            status.transition(STOCK_KEYBOARD, InventoryStatus.RETIRED, CUSTODIAN,
                    "Defective on arrival");

            Map<String, Object> row = unitRow(STOCK_KEYBOARD);
            assertThat(row.get("inventory_status")).isEqualTo("RETIRED");
            assertThat(row.get("issued_ever")).isEqualTo(false);
            assertThat(history(STOCK_KEYBOARD)).anySatisfy(entry ->
                    assertThat(String.valueOf(entry.get("detail"))).contains("Defective on arrival"));
        }

        @Test
        @DisplayName("IN_USE -> RETURNED_EMPTY, clearing the slot")
        void inUseToReturnedEmpty() {
            status.transitionOutOfSlot(DRUM_IN_SLOT, InventoryStatus.RETURNED_EMPTY, LAB_USER,
                    "Turnover TO-004 scan: EMPTY");

            Map<String, Object> row = unitRow(DRUM_IN_SLOT);
            assertThat(row.get("inventory_status")).isEqualTo("RETURNED_EMPTY");
            assertThat(row.get("slot_id")).isNull();
        }

        @Test
        @DisplayName("IN_USE -> RETIRED, clearing the slot")
        void inUseToRetired() {
            status.transitionOutOfSlot(DRUM_IN_SLOT, InventoryStatus.RETIRED, CUSTODIAN,
                    "Damaged in service");

            Map<String, Object> row = unitRow(DRUM_IN_SLOT);
            assertThat(row.get("inventory_status")).isEqualTo("RETIRED");
            assertThat(row.get("slot_id")).isNull();
        }

        @Test
        @DisplayName("IN_USE -> RETURNED_PARTIAL for a partial-return spool (FR-2.11)")
        void inUseToReturnedPartialForSpool() {
            status.transitionOutOfSlot(SPOOL_IN_SLOT, InventoryStatus.RETURNED_PARTIAL, LAB_USER,
                    "Turnover TO-002 scan: PARTIAL");

            Map<String, Object> row = unitRow(SPOOL_IN_SLOT);
            assertThat(row.get("inventory_status")).isEqualTo("RETURNED_PARTIAL");
            assertThat(row.get("slot_id")).isNull();
        }

        @Test
        @DisplayName("RETURNED_PARTIAL -> IN_USE re-issues the spool into an empty slot")
        void returnedPartialBackToInUse() {
            status.transitionOutOfSlot(SPOOL_IN_SLOT, InventoryStatus.RETURNED_PARTIAL, LAB_USER,
                    "Partial return");
            status.transitionIntoSlot(SPOOL_IN_SLOT, EMPTY_SPOOL_SLOT, LAB_USER, "Re-issued");

            Map<String, Object> row = unitRow(SPOOL_IN_SLOT);
            assertThat(row.get("inventory_status")).isEqualTo("IN_USE");
            assertThat(row.get("slot_id")).isEqualTo(EMPTY_SPOOL_SLOT);
        }

        @Test
        @DisplayName("every allowed transition bumps version and last_activity_at")
        void bumpsVersionAndActivity() {
            Map<String, Object> before = unitRow(STOCK_KEYBOARD);
            status.transition(STOCK_KEYBOARD, InventoryStatus.IN_USE, CUSTODIAN, "Issued");
            Map<String, Object> after = unitRow(STOCK_KEYBOARD);

            assertThat((Integer) after.get("version")).isEqualTo((Integer) before.get("version") + 1);
            assertThat(after.get("last_activity_at")).isNotNull();
        }
    }

    // -----------------------------------------------------------------------
    // Rejected inventory transitions
    // -----------------------------------------------------------------------

    @Nested
    @DisplayName("rejected inventory transitions return 409 INVALID_STATUS_TRANSITION")
    class RejectedStatus {

        @Test
        @DisplayName("RETIRED is terminal: nothing leaves it")
        void retiredIsTerminal() {
            status.transitionOutOfSlot(DRUM_IN_SLOT, InventoryStatus.RETIRED, CUSTODIAN, "Retired");
            assertRejected(DRUM_IN_SLOT,
                    () -> status.transition(DRUM_IN_SLOT, InventoryStatus.IN_USE, CUSTODIAN, "Reissue"));
        }

        @Test
        @DisplayName("RETURNED_EMPTY -> IN_USE is refused")
        void returnedEmptyCannotBeIssued() {
            assertRejected(SPENT_TONER,
                    () -> status.transition(SPENT_TONER, InventoryStatus.IN_USE, LAB_USER, "Reuse"));
        }

        @Test
        @DisplayName("RETURNED_EMPTY -> RETIRED is refused: not in section 3 (open question)")
        void returnedEmptyCannotBeRetired() {
            assertRejected(SPENT_TONER,
                    () -> status.transition(SPENT_TONER, InventoryStatus.RETIRED, CUSTODIAN, "Scrap"));
        }

        @Test
        @DisplayName("IN_STOCK -> RETURNED_EMPTY is refused: a unit must be issued first")
        void inStockCannotBeReturned() {
            assertRejected(STOCK_KEYBOARD,
                    () -> status.transition(STOCK_KEYBOARD, InventoryStatus.RETURNED_EMPTY, LAB_USER,
                            "Returned"));
        }

        @Test
        @DisplayName("a transition to the status the unit already holds is refused")
        void noOpIsRefused() {
            assertRejected(STOCK_KEYBOARD,
                    () -> status.transition(STOCK_KEYBOARD, InventoryStatus.IN_STOCK, CUSTODIAN, "Again"));
        }

        @Test
        @DisplayName("RETURNED_PARTIAL is refused for an item that is not a partial-return item")
        void partialRefusedForNonSpool() {
            assertRejected(DRUM_IN_SLOT,
                    () -> status.transitionOutOfSlot(DRUM_IN_SLOT, InventoryStatus.RETURNED_PARTIAL,
                            LAB_USER, "Half full"));
        }

        @Test
        @DisplayName("a condemned unit cannot be transitioned at all")
        void condemnedUnitIsFrozen() {
            assertRejected(CONDEMNED_KEYBOARD,
                    () -> status.transition(CONDEMNED_KEYBOARD, InventoryStatus.IN_USE, CUSTODIAN,
                            "Reissue"));
        }

        @Test
        @DisplayName("transitionOutOfSlot refuses a unit that is not IN_USE")
        void outOfSlotRequiresInUse() {
            assertRejected(STOCK_TONER,
                    () -> status.transitionOutOfSlot(STOCK_TONER, InventoryStatus.RETURNED_EMPTY,
                            LAB_USER, "Scan"));
        }

        @Test
        @DisplayName("transitionOutOfSlot refuses a target that is not a return or retire status")
        void outOfSlotRefusesInUseTarget() {
            assertRejected(DRUM_IN_SLOT,
                    () -> status.transitionOutOfSlot(DRUM_IN_SLOT, InventoryStatus.IN_USE, LAB_USER,
                            "Scan"));
        }

        @Test
        @DisplayName("a unit under repair cannot be issued")
        void underRepairCannotBeIssued() {
            // KB-0150 is IN_STOCK; flag it UNDER_REPAIR first, then try to issue it.
            status.changeHealth(STOCK_KEYBOARD, HealthState.UNDER_REPAIR, CUSTODIAN, "Quote approved");
            assertRejected(STOCK_KEYBOARD,
                    () -> status.transitionIntoSlot(STOCK_KEYBOARD, FREE_SLOT, CUSTODIAN, "Issue"));
        }

        @Test
        @DisplayName("an unknown unit is a 404, not a 409")
        void unknownUnitIsNotFound() {
            assertThatThrownBy(() -> status.transition("KB-9999", InventoryStatus.IN_USE, CUSTODIAN, "x"))
                    .isInstanceOf(ApiException.class)
                    .satisfies(ex -> assertThat(((ApiException) ex).status().value()).isEqualTo(404));
        }
    }

    // -----------------------------------------------------------------------
    // Slots
    // -----------------------------------------------------------------------

    @Nested
    @DisplayName("slot assignment and clearing")
    class Slots {

        @Test
        @DisplayName("transitionIntoSlot sets IN_USE and the slot in one update")
        void assignsSlot() {
            status.transitionIntoSlot(STOCK_TONER, FREE_SLOT, CUSTODIAN, "Turnover TO-001 released");

            Map<String, Object> row = unitRow(STOCK_TONER);
            assertThat(row.get("inventory_status")).isEqualTo("IN_USE");
            assertThat(row.get("slot_id")).isEqualTo(FREE_SLOT);
            assertThat(units.activeUnitInSlot(FREE_SLOT)).isEqualTo(STOCK_TONER);
        }

        @Test
        @DisplayName("transitionOutOfSlot clears the slot and frees it for the next unit")
        void clearsSlot() {
            assertThat(units.activeUnitInSlot(SPOOL_SLOT)).isEqualTo(SPOOL_IN_SLOT);

            status.transitionOutOfSlot(SPOOL_IN_SLOT, InventoryStatus.RETURNED_EMPTY, LAB_USER, "Spent");

            assertThat(unitRow(SPOOL_IN_SLOT).get("slot_id")).isNull();
            assertThat(units.activeUnitInSlot(SPOOL_SLOT)).isNull();
            assertThatCode(() -> status.transitionIntoSlot(STOCK_SPOOL, SPOOL_SLOT, LAB_USER, "New spool"))
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("an occupied slot is a 409 CONFLICT, not a transition error")
        void occupiedSlotConflicts() {
            assertThatThrownBy(() -> status.transitionIntoSlot(STOCK_SPOOL, SPOOL_SLOT, LAB_USER, "New"))
                    .isInstanceOf(ApiException.class)
                    .satisfies(ex -> {
                        ApiException api = (ApiException) ex;
                        assertThat(api.status().value()).isEqualTo(409);
                        assertThat(api.code()).isEqualTo(ErrorCode.CONFLICT);
                        assertThat(api.getMessage()).contains(SPOOL_IN_SLOT);
                    });
            assertThat(unitRow(STOCK_SPOOL).get("inventory_status")).isEqualTo("IN_STOCK");
        }

        @Test
        @DisplayName("an unknown slot is a 404")
        void unknownSlotIsNotFound() {
            assertThatThrownBy(() -> status.transitionIntoSlot(STOCK_TONER, "NOPE-01", CUSTODIAN, "x"))
                    .isInstanceOf(ApiException.class)
                    .satisfies(ex -> assertThat(((ApiException) ex).status().value()).isEqualTo(404));
        }

        @Test
        @DisplayName("plain transition refuses a unit that still occupies a slot")
        void plainTransitionRefusesSlottedUnit() {
            assertThatThrownBy(() -> status.transition(SPOOL_IN_SLOT, InventoryStatus.RETURNED_EMPTY,
                    LAB_USER, "Spent"))
                    .isInstanceOf(ApiException.class)
                    .satisfies(ex -> {
                        ApiException api = (ApiException) ex;
                        assertThat(api.status().value()).isEqualTo(409);
                        assertThat(api.code()).isEqualTo(ErrorCode.CONFLICT);
                    });
        }
    }

    // -----------------------------------------------------------------------
    // Health
    // -----------------------------------------------------------------------

    @Nested
    @DisplayName("health transitions (API-CONTRACT section 3 repair chain, section 7 endpoints)")
    class Health {

        @Test
        @DisplayName("OPERATIONAL -> NEEDS_MAINTENANCE for a recurring incident (FR-3.11)")
        void operationalToNeedsMaintenance() {
            status.changeHealth(SHREDDER, HealthState.NEEDS_MAINTENANCE, LAB_USER,
                    "Third jam this month");

            assertThat(unitRow(SHREDDER).get("health_state")).isEqualTo("NEEDS_MAINTENANCE");
        }

        @Test
        @DisplayName("NEEDS_MAINTENANCE -> UNDER_REPAIR when a repair is approved")
        void needsMaintenanceToUnderRepair() {
            status.changeHealth(FLAGGED_PRINTER, HealthState.UNDER_REPAIR, CUSTODIAN,
                    "Quote PHP 5,000 approved");

            assertThat(unitRow(FLAGGED_PRINTER).get("health_state")).isEqualTo("UNDER_REPAIR");
        }

        @Test
        @DisplayName("UNDER_REPAIR -> OPERATIONAL on return to service")
        void underRepairToOperational() {
            status.changeHealth(REPAIRING_PRINTER, HealthState.OPERATIONAL, CUSTODIAN,
                    "Returned to service");

            assertThat(unitRow(REPAIRING_PRINTER).get("health_state")).isEqualTo("OPERATIONAL");
        }

        @Test
        @DisplayName("OPERATIONAL -> UNDER_REPAIR for a repair approved straight from a quote")
        void operationalToUnderRepair() {
            status.changeHealth(HEALTHY_PRINTER, HealthState.UNDER_REPAIR, CUSTODIAN,
                    "Quote PHP 2,400 approved without a prior incident");

            assertThat(unitRow(HEALTHY_PRINTER).get("health_state")).isEqualTo("UNDER_REPAIR");
        }

        @Test
        @DisplayName("the full chain runs OPERATIONAL -> NEEDS_MAINTENANCE -> UNDER_REPAIR -> OPERATIONAL")
        void fullChain() {
            status.changeHealth(SHREDDER, HealthState.NEEDS_MAINTENANCE, LAB_USER, "Recurring jam");
            status.changeHealth(SHREDDER, HealthState.UNDER_REPAIR, CUSTODIAN, "Repair approved");
            status.changeHealth(SHREDDER, HealthState.OPERATIONAL, CUSTODIAN, "Return to service");

            assertThat(unitRow(SHREDDER).get("health_state")).isEqualTo("OPERATIONAL");
            // The unit never left its slot or changed inventory status along the way.
            assertThat(unitRow(SHREDDER).get("inventory_status")).isEqualTo("IN_USE");
            assertThat(history(SHREDDER)).extracting(h -> h.get("event"))
                    .containsExactly("HEALTH_CHANGED", "HEALTH_CHANGED", "HEALTH_CHANGED");
        }

        @Test
        @DisplayName("a health change leaves inventory status and slot untouched")
        void doesNotTouchSlot() {
            status.changeHealth(HEALTHY_PRINTER, HealthState.NEEDS_MAINTENANCE, LAB_USER, "Jam");

            Map<String, Object> row = unitRow(HEALTHY_PRINTER);
            assertThat(row.get("inventory_status")).isEqualTo("IN_USE");
            assertThat(row.get("slot_id")).isNull();
        }

        @Test
        @DisplayName("NEEDS_MAINTENANCE -> OPERATIONAL is refused: repair must close it out")
        void needsMaintenanceCannotSelfHeal() {
            assertRejected(FLAGGED_PRINTER,
                    () -> status.changeHealth(FLAGGED_PRINTER, HealthState.OPERATIONAL, LAB_USER,
                            "Looks fine now"));
        }

        @Test
        @DisplayName("UNDER_REPAIR -> NEEDS_MAINTENANCE is refused")
        void underRepairCannotGoBack() {
            assertRejected(REPAIRING_PRINTER,
                    () -> status.changeHealth(REPAIRING_PRINTER, HealthState.NEEDS_MAINTENANCE,
                            CUSTODIAN, "Back to the queue"));
        }

        @Test
        @DisplayName("a repeated recurring incident on a NEEDS_MAINTENANCE unit is refused as a no-op")
        void noOpHealthIsRefused() {
            assertRejected(FLAGGED_PRINTER,
                    () -> status.changeHealth(FLAGGED_PRINTER, HealthState.NEEDS_MAINTENANCE, LAB_USER,
                            "Another jam"));
        }

        @Test
        @DisplayName("CONDEMNED_BER cannot be reached through changeHealth")
        void condemnedNotReachableThroughChangeHealth() {
            assertRejected(REPAIRING_PRINTER,
                    () -> status.changeHealth(REPAIRING_PRINTER, HealthState.CONDEMNED_BER, CUSTODIAN,
                            "BER"));
        }

        @Test
        @DisplayName("NOT_APPLICABLE cannot be set, and a consumable has no health to change")
        void consumablesHaveNoHealth() {
            assertRejected(SHREDDER,
                    () -> status.changeHealth(SHREDDER, HealthState.NOT_APPLICABLE, CUSTODIAN, "n/a"));
            assertRejected(DRUM_IN_SLOT,
                    () -> status.changeHealth(DRUM_IN_SLOT, HealthState.NEEDS_MAINTENANCE, LAB_USER,
                            "Jam"));
        }

        @Test
        @DisplayName("a condemned unit's health cannot change")
        void condemnedHealthIsFrozen() {
            assertRejected(CONDEMNED_KEYBOARD,
                    () -> status.changeHealth(CONDEMNED_KEYBOARD, HealthState.OPERATIONAL, CUSTODIAN,
                            "Repaired after all"));
        }
    }

    // -----------------------------------------------------------------------
    // Condemnation
    // -----------------------------------------------------------------------

    @Nested
    @DisplayName("condemn sets CONDEMNED_BER + RETIRED and clears the slot in one update")
    class Condemn {

        @Test
        @DisplayName("an UNDER_REPAIR unit is condemned (API-CONTRACT section 3 repair chain)")
        void condemnUnderRepairUnit() {
            status.condemn(REPAIRING_PRINTER, CUSTODIAN, "Condemnation CN-0007 approved, BER 112%");

            Map<String, Object> row = unitRow(REPAIRING_PRINTER);
            assertThat(row.get("health_state")).isEqualTo("CONDEMNED_BER");
            assertThat(row.get("inventory_status")).isEqualTo("RETIRED");
            assertThat(row.get("slot_id")).isNull();
        }

        @Test
        @DisplayName("an IN_USE / OPERATIONAL unit is condemned straight from service")
        void condemnInUseUnit() {
            // section 7 raises a recommendation without first setting UNDER_REPAIR, so a healthy IN_USE
            // unit can be condemned the moment the custodian approves.
            status.condemn(HEALTHY_PRINTER, CUSTODIAN, "Condemnation CN-0008 approved, BER 140%");

            Map<String, Object> row = unitRow(HEALTHY_PRINTER);
            assertThat(row.get("health_state")).isEqualTo("CONDEMNED_BER");
            assertThat(row.get("inventory_status")).isEqualTo("RETIRED");
        }

        @Test
        @DisplayName("an IN_USE / NEEDS_MAINTENANCE unit is condemned")
        void condemnFlaggedUnit() {
            status.condemn(FLAGGED_PRINTER, CUSTODIAN, "Condemnation CN-0011 approved, BER 105%");

            Map<String, Object> row = unitRow(FLAGGED_PRINTER);
            assertThat(row.get("health_state")).isEqualTo("CONDEMNED_BER");
            assertThat(row.get("inventory_status")).isEqualTo("RETIRED");
        }

        @Test
        @DisplayName("condemning a unit that occupies a slot frees the slot in the same update")
        void condemnFreesOccupiedSlot() {
            // A durable issued into a slot: the one case where condemnation has a slot to clear,
            // since the CONDEMNED_BER/RETIRED CHECK and the slot CHECK would both reject any
            // intermediate state.
            status.transitionIntoSlot(STOCK_KEYBOARD, FREE_SLOT, CUSTODIAN, "Issued into slot");
            assertThat(units.activeUnitInSlot(FREE_SLOT)).isEqualTo(STOCK_KEYBOARD);

            status.condemn(STOCK_KEYBOARD, CUSTODIAN, "Condemnation CN-0009 approved");

            Map<String, Object> row = unitRow(STOCK_KEYBOARD);
            assertThat(row.get("slot_id")).isNull();
            assertThat(row.get("inventory_status")).isEqualTo("RETIRED");
            assertThat(row.get("health_state")).isEqualTo("CONDEMNED_BER");
            assertThat(units.activeUnitInSlot(FREE_SLOT)).isNull();
        }

        @Test
        @DisplayName("nothing can change a condemned unit afterwards")
        void condemnedUnitIsFrozenForever() {
            status.condemn(REPAIRING_PRINTER, CUSTODIAN, "Condemnation CN-0007 approved");

            assertRejected(REPAIRING_PRINTER,
                    () -> status.transition(REPAIRING_PRINTER, InventoryStatus.IN_USE, CUSTODIAN, "x"));
            assertRejected(REPAIRING_PRINTER,
                    () -> status.transitionIntoSlot(REPAIRING_PRINTER, FREE_SLOT, CUSTODIAN, "x"));
            assertRejected(REPAIRING_PRINTER,
                    () -> status.transitionOutOfSlot(REPAIRING_PRINTER, InventoryStatus.RETURNED_EMPTY,
                            CUSTODIAN, "x"));
            assertRejected(REPAIRING_PRINTER,
                    () -> status.changeHealth(REPAIRING_PRINTER, HealthState.OPERATIONAL, CUSTODIAN, "x"));
            assertRejected(REPAIRING_PRINTER,
                    () -> status.condemn(REPAIRING_PRINTER, CUSTODIAN, "again"));
        }

        @Test
        @DisplayName("an already-condemned seed unit is refused")
        void alreadyCondemnedIsRefused() {
            assertRejected(CONDEMNED_KEYBOARD, () -> status.condemn(CONDEMNED_KEYBOARD, CUSTODIAN, "x"));
        }

        @Test
        @DisplayName("a consumable cannot be condemned")
        void consumableCannotBeCondemned() {
            assertRejected(DRUM_IN_SLOT, () -> status.condemn(DRUM_IN_SLOT, CUSTODIAN, "BER"));
        }
    }

    // -----------------------------------------------------------------------
    // History and audit
    // -----------------------------------------------------------------------

    @Nested
    @DisplayName("unit_history and audit_log rows")
    class HistoryAndAudit {

        @Test
        @DisplayName("a status change writes one history row and one audit entry with the actor")
        void statusChangeWritesBoth() {
            status.transition(STOCK_KEYBOARD, InventoryStatus.IN_USE, CUSTODIAN, "Issued to WS 7");

            assertThat(history(STOCK_KEYBOARD)).singleElement().satisfies(h -> {
                assertThat(h.get("event")).isEqualTo("STATUS_CHANGED");
                assertThat(h.get("actor_id")).isEqualTo("usr_01");
                assertThat(h.get("actor_name")).isEqualTo("Marisol Cruz");
                assertThat((String) h.get("detail"))
                        .contains("IN_STOCK -> IN_USE")
                        .contains("Issued to WS 7");
            });
            assertThat(auditEntries(STOCK_KEYBOARD)).singleElement().satisfies(a -> {
                assertThat(a.get("action")).isEqualTo("UNIT_STATUS_CHANGED");
                assertThat(a.get("actor_id")).isEqualTo("usr_01");
                assertThat(a.get("entity_type")).isEqualTo("UNIT");
                assertThat((String) a.get("detail")).contains("IN_STOCK -> IN_USE");
            });
        }

        @Test
        @DisplayName("slot assignment records the slot in both rows")
        void slotAssignmentIsRecorded() {
            status.transitionIntoSlot(STOCK_TONER, FREE_SLOT, CUSTODIAN, "Turnover TO-001 released");

            assertThat(history(STOCK_TONER)).singleElement().satisfies(h -> {
                assertThat(h.get("event")).isEqualTo("ISSUED_TO_SLOT");
                assertThat((String) h.get("detail")).contains(FREE_SLOT).contains("Turnover TO-001");
            });
            assertThat(auditEntries(STOCK_TONER)).singleElement()
                    .satisfies(a -> assertThat(a.get("action")).isEqualTo("UNIT_ISSUED"));
        }

        @Test
        @DisplayName("slot clearing records which slot was freed")
        void slotClearingIsRecorded() {
            status.transitionOutOfSlot(SPOOL_IN_SLOT, InventoryStatus.RETURNED_PARTIAL, LAB_USER,
                    "Turnover TO-002 scan: PARTIAL");

            assertThat(history(SPOOL_IN_SLOT)).singleElement().satisfies(h -> {
                assertThat(h.get("event")).isEqualTo("RETURNED");
                assertThat((String) h.get("detail"))
                        .contains("IN_USE -> RETURNED_PARTIAL")
                        .contains(SPOOL_SLOT + " cleared");
            });
            assertThat(auditEntries(SPOOL_IN_SLOT)).singleElement()
                    .satisfies(a -> assertThat(a.get("action")).isEqualTo("UNIT_RETURNED"));
        }

        @Test
        @DisplayName("a health change writes HEALTH_CHANGED / UNIT_HEALTH_CHANGED")
        void healthChangeWritesBoth() {
            status.changeHealth(SHREDDER, HealthState.NEEDS_MAINTENANCE, LAB_USER, "Third jam");

            assertThat(history(SHREDDER)).singleElement().satisfies(h -> {
                assertThat(h.get("event")).isEqualTo("HEALTH_CHANGED");
                assertThat(h.get("actor_id")).isEqualTo("usr_02");
                assertThat((String) h.get("detail"))
                        .contains("OPERATIONAL -> NEEDS_MAINTENANCE")
                        .contains("Third jam");
            });
            assertThat(auditEntries(SHREDDER)).singleElement()
                    .satisfies(a -> assertThat(a.get("action")).isEqualTo("UNIT_HEALTH_CHANGED"));
        }

        @Test
        @DisplayName("condemnation writes CONDEMNED / UNIT_CONDEMNED with the BER detail")
        void condemnWritesBoth() {
            status.condemn(REPAIRING_PRINTER, CUSTODIAN, "Condemnation CN-0007 approved, BER 112%");

            assertThat(history(REPAIRING_PRINTER)).singleElement().satisfies(h -> {
                assertThat(h.get("event")).isEqualTo("CONDEMNED");
                assertThat((String) h.get("detail"))
                        .contains("CONDEMNED_BER/RETIRED")
                        .contains("BER 112%");
            });
            // The dev seed already holds a committed CONDEMNATION_RECOMMENDED entry for this unit,
            // so assert on the entry this call appended rather than on the whole log.
            assertThat(auditEntries(REPAIRING_PRINTER)).last()
                    .satisfies(a -> assertThat(a.get("action")).isEqualTo("UNIT_CONDEMNED"));
        }

        @Test
        @DisplayName("each change in a chain appends its own pair of rows")
        void chainAppendsOnePairPerChange() {
            status.changeHealth(SHREDDER, HealthState.NEEDS_MAINTENANCE, LAB_USER, "Jam");
            status.changeHealth(SHREDDER, HealthState.UNDER_REPAIR, CUSTODIAN, "Approved");
            status.condemn(SHREDDER, CUSTODIAN, "CN-0010 approved");

            assertThat(history(SHREDDER)).extracting(h -> h.get("event"))
                    .containsExactly("HEALTH_CHANGED", "HEALTH_CHANGED", "CONDEMNED");
            assertThat(auditEntries(SHREDDER)).extracting(a -> a.get("action"))
                    .containsExactly("UNIT_HEALTH_CHANGED", "UNIT_HEALTH_CHANGED", "UNIT_CONDEMNED");
        }

        @Test
        @DisplayName("a rejected transition writes neither a history row nor an audit entry")
        void rejectionWritesNothing() {
            int historyBefore = historyCount(SPENT_TONER);
            int auditBefore = auditCount(SPENT_TONER);

            assertThatThrownBy(() -> status.transition(SPENT_TONER, InventoryStatus.IN_USE, LAB_USER, "x"))
                    .isInstanceOf(ApiException.class);

            assertThat(historyCount(SPENT_TONER)).isEqualTo(historyBefore);
            assertThat(auditCount(SPENT_TONER)).isEqualTo(auditBefore);
        }

        @Test
        @DisplayName("a null detail still writes both rows, carrying just the transition")
        void nullDetailIsFine() {
            status.transition(STOCK_KEYBOARD, InventoryStatus.IN_USE, CUSTODIAN, null);

            assertThat(history(STOCK_KEYBOARD)).singleElement()
                    .satisfies(h -> assertThat((String) h.get("detail")).isEqualTo("IN_STOCK -> IN_USE"));
            assertThat(auditEntries(STOCK_KEYBOARD)).hasSize(1);
        }
    }
}
