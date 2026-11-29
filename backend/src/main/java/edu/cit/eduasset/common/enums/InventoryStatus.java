package edu.cit.eduasset.common.enums;

/** API-CONTRACT §3. Allowed transitions live in UnitStatusService. */
public enum InventoryStatus {
    IN_STOCK,
    IN_USE,
    RETURNED_EMPTY,
    RETURNED_PARTIAL,
    RETIRED
}
