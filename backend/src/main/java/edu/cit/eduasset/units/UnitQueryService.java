package edu.cit.eduasset.units;

/**
 * Read-only queries about units needed by Dev A's modules. Dev B implements this alongside
 * UnitStatusService; Dev A calls it from turnover and reconciliation.
 */
public interface UnitQueryService {

    /** Returns true when the given assetId exists in the units table. */
    boolean exists(String assetId);

    /** Returns the asset ID of the unit currently IN_USE in the given slot, or null if empty. */
    String activeUnitInSlot(String slotId);

    /** Returns the item ID for a unit. Throws NOT_FOUND if the unit does not exist. */
    String itemIdOf(String assetId);
}
