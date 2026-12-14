package edu.cit.eduasset.lots;

/**
 * SDD {@code POST /issuances} (FR-1.02, FR-3.28): records consumption when a consumable is issued.
 * Exactly one of:
 * <ul>
 *   <li>{@code lotId} + {@code quantity}: a quantity drawn from a lot (1 to what is on hand);</li>
 *   <li>{@code assetId}: a per-unit consumable that is not 1-to-1, issued by scanning its QR code.</li>
 * </ul>
 * {@code labId} is where the stock goes: a lab user's own lab (taken from the account), or named by
 * the custodian.
 */
public record IssuanceRequest(String lotId, Integer quantity, String assetId, String labId) {
}
