package edu.cit.eduasset.units;

import edu.cit.eduasset.common.enums.HealthState;
import edu.cit.eduasset.common.enums.InventoryStatus;
import edu.cit.eduasset.common.enums.ItemCategory;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * One Master Ledger row (API-CONTRACT section 7 {@code GET /units}). Field names follow
 * {@code docs/SEED-DATA.json} so the frontend's fixtures and the API agree.
 *
 * @param requireOneToOne      {@code items.require_one_to_one}: an item-level flag, so every unit
 *                             of the same item reports the same value
 * @param qrPayload            {@code /items/{assetId}}; never encodes status (FR-3.03)
 * @param cumulativeRepairCost total repair spend so far, in PHP, the input to the BER check
 * @param replacementValue     the item's replacement value (its unit cost when none is set), in
 *                             PHP: what BER divides by (FR-3.14)
 */
public record UnitDto(
        String assetId,
        String itemId,
        String itemName,
        ItemCategory category,
        String location,
        String labId,
        InventoryStatus inventoryStatus,
        HealthState healthState,
        String deliveryRecordId,
        LocalDate deliveryDate,
        String serialNumber,
        boolean issuedEver,
        String linkedMachineId,
        String slotId,
        boolean pendingDisbursement,
        boolean requireOneToOne,
        String qrPayload,
        BigDecimal cumulativeRepairCost,
        BigDecimal replacementValue) {
}
