package edu.cit.eduasset.intake;

import java.time.LocalDate;
import java.util.List;

/**
 * The saved intake (SDD {@code POST /intake}: "asset IDs and QR sheet link"). Exactly one of
 * {@code units} / {@code lot} is filled: per-unit items get asset IDs and QR payloads, to print with
 * {@code POST /qr-sheets}; a lot-tracked item gets one lot and no QR codes (FR-3.28, FR-4.08).
 *
 * @param recordedAs {@code UNITS} or {@code LOT}
 */
public record IntakeResult(
        String intakeId,
        String deliveryRecordId,
        String itemId,
        String itemName,
        String category,
        String recordedAs,
        List<UnitLabel> units,
        Lot lot) {

    public record UnitLabel(String assetId, String qrPayload, String serialNumber) {
    }

    public record Lot(String lotId, String itemId, String deliveryRecordId, int qtyReceived,
                      int qtyOnHand, String location, LocalDate receivedAt) {
    }
}
