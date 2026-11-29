package edu.cit.eduasset.units;

import edu.cit.eduasset.common.enums.HealthState;
import edu.cit.eduasset.common.enums.InventoryStatus;

/**
 * One read of a unit's current position: what it is, where it is, what state it is in and whether
 * it may be returned partially. Returned by {@link UnitQueryService#snapshot}.
 *
 * <p>Dev B: prefer this over several single-field calls. {@code POST /turnovers/{id}/scan},
 * {@code POST /incidents} and {@code POST /replacements/{id}/verify-new} each need status, slot and
 * health together, and one snapshot keeps them consistent with each other.
 *
 * @param assetId              the unit's asset ID
 * @param itemId               the item it is an instance of
 * @param inventoryStatus      current inventory status
 * @param healthState          current health state; {@code NOT_APPLICABLE} for consumables
 * @param slotId               the machine slot it occupies, or null -- never non-null unless the
 *                             unit is {@code IN_USE}
 * @param labId                the lab it belongs to, or null while it is in central storage
 * @param location             free-text location shown in the ledger
 * @param partialReturnAllowed {@code items.partial_return} for this unit's item: true only for
 *                             filament spools and anything else allowed to come back
 *                             {@code RETURNED_PARTIAL} (FR-2.11)
 */
public record UnitSnapshot(
        String assetId,
        String itemId,
        InventoryStatus inventoryStatus,
        HealthState healthState,
        String slotId,
        String labId,
        String location,
        boolean partialReturnAllowed) {

    /** True when nothing can change this unit any more: it is condemned or retired. */
    public boolean isTerminal() {
        return healthState == HealthState.CONDEMNED_BER || inventoryStatus == InventoryStatus.RETIRED;
    }
}
