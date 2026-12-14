package edu.cit.eduasset.lots;

import java.time.LocalDate;

/** A consumable lot (API-CONTRACT section 7 {@code GET /lots}; FR-3.28). */
public record LotDto(
        String lotId,
        String itemId,
        String itemName,
        String unit,
        String deliveryRecordId,
        int qtyReceived,
        int qtyOnHand,
        String location,
        LocalDate receivedAt) {
}
