package edu.cit.eduasset.units;

import edu.cit.eduasset.common.AuditLogService;
import edu.cit.eduasset.common.CurrentUser;
import edu.cit.eduasset.common.enums.HealthState;
import edu.cit.eduasset.common.enums.InventoryStatus;
import edu.cit.eduasset.common.error.ApiException;
import edu.cit.eduasset.common.error.ErrorCode;
import edu.cit.eduasset.common.time.AppClock;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Enforces the API-CONTRACT section 3 transition tables and keeps {@code units}, {@code unit_history} and
 * {@code audit_log} consistent in the caller's transaction.
 *
 * <p>JdbcTemplate rather than JPA so this does not depend on Dev B's {@code units} entity mapping.
 * Every write takes a row lock first ({@code SELECT ... FOR UPDATE OF u}), so two concurrent
 * turnovers on the same slot serialise instead of racing the one-unit-per-slot unique index.
 *
 * <p>Status, health and slot always move in a single UPDATE. The {@code units} CHECK constraints
 * couple them -- {@code slot_id} may only be set while {@code IN_USE}, and {@code CONDEMNED_BER}
 * only while {@code RETIRED} -- so a two-statement version would break the constraint in between.
 */
@Service
class UnitStatusServiceImpl implements UnitStatusService {

    /**
     * API-CONTRACT section 3 and SRS v1.0 FR-3.08. Entries guarded by {@code items.partial_return}
     * are checked separately. IN_STOCK → RETIRED covers a unit condemned or found defective before
     * it was ever issued (e.g. a defective-on-arrival return to the supplier, FR-2.10).
     */
    private static final Map<InventoryStatus, Set<InventoryStatus>> ALLOWED_STATUS = Map.of(
            InventoryStatus.IN_STOCK, EnumSet.of(InventoryStatus.IN_USE, InventoryStatus.RETIRED),
            InventoryStatus.IN_USE, EnumSet.of(
                    InventoryStatus.RETURNED_EMPTY,
                    InventoryStatus.RETURNED_PARTIAL,
                    InventoryStatus.RETIRED),
            InventoryStatus.RETURNED_PARTIAL, EnumSet.of(InventoryStatus.IN_USE),
            // Not in section 3: see the open questions in docs/BACKEND-PLAN.md.
            InventoryStatus.RETURNED_EMPTY, EnumSet.noneOf(InventoryStatus.class),
            InventoryStatus.RETIRED, EnumSet.noneOf(InventoryStatus.class));

    /** API-CONTRACT section 3 repair chain, widened by section 7 as documented on {@link #changeHealth}. */
    private static final Map<HealthState, Set<HealthState>> ALLOWED_HEALTH = Map.of(
            HealthState.OPERATIONAL, EnumSet.of(
                    HealthState.NEEDS_MAINTENANCE,
                    HealthState.UNDER_REPAIR),
            HealthState.NEEDS_MAINTENANCE, EnumSet.of(HealthState.UNDER_REPAIR),
            HealthState.UNDER_REPAIR, EnumSet.of(HealthState.OPERATIONAL),
            HealthState.CONDEMNED_BER, EnumSet.noneOf(HealthState.class),
            HealthState.NOT_APPLICABLE, EnumSet.noneOf(HealthState.class));

    /** The statuses a unit may hold while leaving a slot (API-CONTRACT section 6). */
    private static final Set<InventoryStatus> OUT_OF_SLOT_TARGETS = EnumSet.of(
            InventoryStatus.RETURNED_EMPTY,
            InventoryStatus.RETURNED_PARTIAL,
            InventoryStatus.RETIRED);

    private static final String LOCK_SQL = """
            SELECT u.asset_id, u.item_id, u.inventory_status, u.health_state, u.slot_id,
                   u.lab_id, u.location, i.partial_return
              FROM units u
              JOIN items i ON i.item_id = u.item_id
             WHERE u.asset_id = ?
               FOR UPDATE OF u
            """;

    private final JdbcTemplate jdbc;
    private final AuditLogService auditLog;
    private final AppClock clock;

    UnitStatusServiceImpl(JdbcTemplate jdbc, AuditLogService auditLog, AppClock clock) {
        this.jdbc = jdbc;
        this.auditLog = auditLog;
        this.clock = clock;
    }

    // -----------------------------------------------------------------------
    // Inventory status
    // -----------------------------------------------------------------------

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void transition(String assetId, InventoryStatus next, CurrentUser actor, String detail) {
        UnitSnapshot unit = lock(assetId);
        requireNotTerminal(unit, next == null ? "null" : next.name());
        requireStatusEdge(unit, next);

        if (unit.slotId() != null) {
            throw ApiException.conflict(ErrorCode.CONFLICT,
                    unit.assetId() + " occupies slot " + unit.slotId()
                            + "; use transitionOutOfSlot so the slot is cleared in the same update.");
        }
        if (next == InventoryStatus.IN_USE) {
            requireIssuableHealth(unit);
        }

        jdbc.update("""
                UPDATE units
                   SET inventory_status = ?,
                       issued_ever = issued_ever OR ? ,
                       last_activity_at = ?,
                       updated_at = ?,
                       version = version + 1
                 WHERE asset_id = ?
                """,
                next.name(), next == InventoryStatus.IN_USE, clock.now(), clock.now(), assetId);

        String message = unit.inventoryStatus() + " -> " + next;
        writeHistory(assetId, "STATUS_CHANGED", actor, message, detail);
        auditLog.record(actor, "UNIT_STATUS_CHANGED", "UNIT", assetId, join(message, detail));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void transitionIntoSlot(String assetId, String slotId, CurrentUser actor, String detail) {
        if (slotId == null) {
            throw ApiException.badRequest(ErrorCode.BAD_REQUEST, "slotId is required.");
        }
        UnitSnapshot unit = lock(assetId);
        requireNotTerminal(unit, InventoryStatus.IN_USE.name());
        requireStatusEdge(unit, InventoryStatus.IN_USE);
        requireIssuableHealth(unit);

        Boolean slotExists = jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM machine_slots WHERE slot_id = ?)", Boolean.class, slotId);
        if (!Boolean.TRUE.equals(slotExists)) {
            throw ApiException.notFound("Machine slot", slotId);
        }

        List<String> occupant = jdbc.queryForList(
                "SELECT asset_id FROM units WHERE slot_id = ? AND inventory_status = 'IN_USE' FOR UPDATE",
                String.class, slotId);
        if (!occupant.isEmpty()) {
            throw ApiException.conflict(ErrorCode.CONFLICT,
                    "Slot " + slotId + " is already occupied by " + occupant.get(0) + ".");
        }

        // The unit moves to the slot's machine, so it takes that machine's lab and location: lab
        // users can then see it (GET /units is lab-scoped) and it leaves "Property storeroom".
        jdbc.update("""
                UPDATE units u
                   SET inventory_status = 'IN_USE',
                       slot_id = ?,
                       lab_id = m.lab_id,
                       location = m.location,
                       issued_ever = true,
                       pending_disbursement = false,
                       last_activity_at = ?,
                       updated_at = ?,
                       version = u.version + 1
                  FROM machine_slots s
                  JOIN units m ON m.asset_id = s.machine_id
                 WHERE s.slot_id = ?
                   AND u.asset_id = ?
                """, slotId, clock.now(), clock.now(), slotId, assetId);

        String message = unit.inventoryStatus() + " -> IN_USE in slot " + slotId;
        writeHistory(assetId, "ISSUED_TO_SLOT", actor, message, detail);
        auditLog.record(actor, "UNIT_ISSUED", "UNIT", assetId, join(message, detail));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void transitionOutOfSlot(String assetId, InventoryStatus next, CurrentUser actor,
                                    String detail) {
        UnitSnapshot unit = lock(assetId);
        requireNotTerminal(unit, next == null ? "null" : next.name());

        if (next == null || !OUT_OF_SLOT_TARGETS.contains(next)) {
            throw invalidStatus(unit, next == null ? "null" : next.name(),
                    "a unit leaving a slot must become RETURNED_EMPTY, RETURNED_PARTIAL or RETIRED");
        }
        if (unit.inventoryStatus() != InventoryStatus.IN_USE) {
            throw invalidStatus(unit, next.name(), "only an IN_USE unit occupies a slot");
        }
        requireStatusEdge(unit, next);

        String previousSlot = unit.slotId();
        jdbc.update("""
                UPDATE units
                   SET inventory_status = ?,
                       slot_id = NULL,
                       last_activity_at = ?,
                       updated_at = ?,
                       version = version + 1
                 WHERE asset_id = ?
                """, next.name(), clock.now(), clock.now(), assetId);

        String message = "IN_USE -> " + next
                + (previousSlot == null ? "" : ", slot " + previousSlot + " cleared");
        writeHistory(assetId, "RETURNED", actor, message, detail);
        auditLog.record(actor, "UNIT_RETURNED", "UNIT", assetId, join(message, detail));
    }

    // -----------------------------------------------------------------------
    // Health
    // -----------------------------------------------------------------------

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void changeHealth(String assetId, HealthState next, CurrentUser actor, String detail) {
        UnitSnapshot unit = lock(assetId);
        String target = next == null ? "null" : next.name();
        requireNotTerminal(unit, target);

        if (next == HealthState.CONDEMNED_BER) {
            throw invalidStatus(unit, target,
                    "condemnation must go through condemn() so inventory_status and the slot move "
                            + "in the same update");
        }
        if (next == null || next == HealthState.NOT_APPLICABLE) {
            throw invalidStatus(unit, target, "not a health state a unit can be moved into");
        }
        if (unit.healthState() == HealthState.NOT_APPLICABLE) {
            throw invalidStatus(unit, target,
                    unit.assetId() + " is a consumable and carries no health state");
        }
        if (!ALLOWED_HEALTH.getOrDefault(unit.healthState(), Set.of()).contains(next)) {
            throw invalidStatus(unit, target, unit.healthState() == next
                    ? unit.assetId() + " is already " + next
                    : "not an allowed health transition");
        }

        jdbc.update("""
                UPDATE units
                   SET health_state = ?,
                       last_activity_at = ?,
                       updated_at = ?,
                       version = version + 1
                 WHERE asset_id = ?
                """, next.name(), clock.now(), clock.now(), assetId);

        String message = unit.healthState() + " -> " + next;
        writeHistory(assetId, "HEALTH_CHANGED", actor, message, detail);
        auditLog.record(actor, "UNIT_HEALTH_CHANGED", "UNIT", assetId, join(message, detail));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void condemn(String assetId, CurrentUser actor, String detail) {
        UnitSnapshot unit = lock(assetId);
        requireNotTerminal(unit, HealthState.CONDEMNED_BER.name());

        if (unit.healthState() == HealthState.NOT_APPLICABLE) {
            throw invalidStatus(unit, HealthState.CONDEMNED_BER.name(),
                    unit.assetId() + " is a consumable and cannot be condemned");
        }

        String previousSlot = unit.slotId();
        // health_state, inventory_status and slot_id in one UPDATE: the CONDEMNED_BER/RETIRED CHECK
        // and the slot CHECK are both violated by any intermediate state.
        jdbc.update("""
                UPDATE units
                   SET health_state = 'CONDEMNED_BER',
                       inventory_status = 'RETIRED',
                       slot_id = NULL,
                       pending_disbursement = false,
                       last_activity_at = ?,
                       updated_at = ?,
                       version = version + 1
                 WHERE asset_id = ?
                """, clock.now(), clock.now(), assetId);

        String message = unit.healthState() + "/" + unit.inventoryStatus()
                + " -> CONDEMNED_BER/RETIRED"
                + (previousSlot == null ? "" : ", slot " + previousSlot + " cleared");
        writeHistory(assetId, "CONDEMNED", actor, message, detail);
        auditLog.record(actor, "UNIT_CONDEMNED", "UNIT", assetId, join(message, detail));
    }

    // -----------------------------------------------------------------------
    // Helpers
    // -----------------------------------------------------------------------

    private UnitSnapshot lock(String assetId) {
        if (assetId == null) {
            throw ApiException.notFound("Unit", "null");
        }
        List<UnitSnapshot> rows = jdbc.query(LOCK_SQL, UnitQueryServiceImpl.SNAPSHOT_MAPPER, assetId);
        if (rows.isEmpty()) {
            throw ApiException.notFound("Unit", assetId);
        }
        return rows.get(0);
    }

    /** A retired or condemned unit is terminal: nothing may change it (API-CONTRACT section 3, section 7). */
    private void requireNotTerminal(UnitSnapshot unit, String target) {
        if (unit.healthState() == HealthState.CONDEMNED_BER) {
            throw invalidStatus(unit, target,
                    unit.assetId() + " is condemned (CONDEMNED_BER) and can never change again");
        }
        if (unit.inventoryStatus() == InventoryStatus.RETIRED) {
            throw invalidStatus(unit, target, unit.assetId() + " is RETIRED, which is terminal");
        }
    }

    private void requireStatusEdge(UnitSnapshot unit, InventoryStatus next) {
        if (next == null) {
            throw invalidStatus(unit, "null", "no target status given");
        }
        if (!ALLOWED_STATUS.getOrDefault(unit.inventoryStatus(), Set.of()).contains(next)) {
            throw invalidStatus(unit, next.name(), unit.inventoryStatus() == next
                    ? unit.assetId() + " is already " + next
                    : "not an allowed status transition");
        }
        boolean partial = next == InventoryStatus.RETURNED_PARTIAL
                || unit.inventoryStatus() == InventoryStatus.RETURNED_PARTIAL;
        if (partial && !unit.partialReturnAllowed()) {
            throw invalidStatus(unit, next.name(),
                    "item " + unit.itemId() + " is not a partial-return item (FR-2.11)");
        }
    }

    /** A unit may only be issued while it is sound; repair states keep it off the floor. */
    private void requireIssuableHealth(UnitSnapshot unit) {
        if (unit.healthState() == HealthState.NEEDS_MAINTENANCE
                || unit.healthState() == HealthState.UNDER_REPAIR) {
            throw invalidStatus(unit, InventoryStatus.IN_USE.name(),
                    unit.assetId() + " is " + unit.healthState() + " and cannot be issued");
        }
    }

    private ApiException invalidStatus(UnitSnapshot unit, String target, String why) {
        return ApiException.conflict(ErrorCode.INVALID_STATUS_TRANSITION,
                unit.assetId() + " (" + unit.inventoryStatus() + "/" + unit.healthState()
                        + ") cannot move to " + target + ": " + why + ".");
    }

    private void writeHistory(String assetId, String event, CurrentUser actor, String message,
                              String detail) {
        jdbc.update("""
                INSERT INTO unit_history (asset_id, event, actor_id, actor_name, detail, at)
                VALUES (?, ?, ?, ?, ?, ?)
                """, assetId, event, actor.userId(), actor.name(), join(message, detail), clock.now());
    }

    private static String join(String message, String detail) {
        return detail == null || detail.isBlank() ? message : message + " -- " + detail;
    }
}
