package edu.cit.eduasset.units;

import edu.cit.eduasset.common.CurrentUser;
import edu.cit.eduasset.common.enums.InventoryStatus;

/**
 * Enforces the allowed {@link InventoryStatus} transitions (API-CONTRACT §3, §9). Dev B owns this;
 * Dev A's turnover and reconciliation code calls it.
 *
 * <p>Throws {@code 409 INVALID_STATUS_TRANSITION} when the transition is not in the allowed list.
 * Writes a unit_history entry in the same transaction.
 */
public interface UnitStatusService {

    /**
     * Validates and applies the transition {@code current → next} for the given unit.
     *
     * @param assetId the unit to transition
     * @param next    the desired new status
     * @param actor   the user performing the action (for the audit entry)
     * @param detail  optional context written to unit_history
     */
    void transition(String assetId, InventoryStatus next, CurrentUser actor, String detail);
}
