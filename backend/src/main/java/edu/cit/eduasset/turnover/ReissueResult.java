package edu.cit.eduasset.turnover;

import edu.cit.eduasset.common.enums.InventoryStatus;

/**
 * The re-issued unit's new position. No turnover is created and no unit record is: a partial spool
 * going back into service is the same unit returning to {@code IN_USE} (FR-2.11).
 */
public record ReissueResult(String assetId, String itemId, InventoryStatus inventoryStatus,
                            String slotId) {
}
