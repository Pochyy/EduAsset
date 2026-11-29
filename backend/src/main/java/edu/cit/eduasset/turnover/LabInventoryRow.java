package edu.cit.eduasset.turnover;

import edu.cit.eduasset.common.enums.InventoryStatus;

/**
 * One row of {@code GET /labs/{labId}/inventory} (API-CONTRACT §6).
 *
 * <p>Two kinds of row share this shape. A <b>slot row</b> always has {@code machineId},
 * {@code slotId} and {@code slotName}, and carries the occupying unit or nulls when the slot is
 * empty. A <b>partial-return row</b> is a spool that has left its slot and is waiting to be
 * re-issued (FR-2.11): it has the unit fields and {@code inventoryStatus = RETURNED_PARTIAL}, but
 * no machine or slot.
 *
 * <p>Nulls are sent explicitly rather than omitted, because §6 specifies "the active {@code
 * unitId} or {@code null}" and a client distinguishing an empty slot from a full one should not
 * have to test for an absent key.
 */
public record LabInventoryRow(
        String machineId,
        String slotId,
        String slotName,
        String compatibleItemId,
        String unitId,
        String itemId,
        String itemName,
        InventoryStatus inventoryStatus,
        String location) {
}
