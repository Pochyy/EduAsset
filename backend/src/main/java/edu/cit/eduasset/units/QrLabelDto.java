package edu.cit.eduasset.units;

/**
 * {@code POST /units/{assetId}/reprint-qr}: what one printed label shows (API-CONTRACT section 7).
 * The frontend draws the QR code from {@code qrPayload} and prints the label itself; the server
 * records that a reprint happened.
 *
 * <p>Status is never on the label, and never in the QR payload (FR-3.03): the database decides
 * status when the code is scanned.
 *
 * @param qrPayload    {@code /items/{assetId}}, what the QR code encodes
 * @param serialNumber the manufacturer serial, or null when none is recorded
 */
public record QrLabelDto(
        String assetId,
        String qrPayload,
        String itemName,
        String serialNumber,
        String location) {
}
