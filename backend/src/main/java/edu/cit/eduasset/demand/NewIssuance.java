package edu.cit.eduasset.demand;

import edu.cit.eduasset.common.enums.IssuanceSource;

/**
 * One issuance to record through {@link IssuanceService}.
 *
 * <p>Prefer the factories: each pairs a {@link IssuanceSource} with the kind of origin that source
 * implies, so a lot issue cannot arrive carrying an asset ID, and two same-typed nullable IDs can
 * never be passed in the wrong order. The canonical constructor stays available for a flow none of
 * the factories fit.
 *
 * @param itemId   the catalogue item issued; required
 * @param quantity how many were issued; validated by the service
 * @param source   what caused the issuance
 * @param assetId  the unit issued, for unit-tracked flows; null for a lot issue
 * @param lotId    the lot drawn from, for {@link IssuanceSource#LOT_ISSUE}; null otherwise
 */
public record NewIssuance(String itemId, int quantity, IssuanceSource source,
                          String assetId, String lotId) {

    /** A quantity drawn from a consumable lot ({@code POST /lots/{lotId}/issue}). */
    public static NewIssuance lotIssue(String itemId, int quantity, String lotId) {
        return new NewIssuance(itemId, quantity, IssuanceSource.LOT_ISSUE, null, lotId);
    }

    /** A per-unit consumable (not 1-to-1) issued by scanning its QR code (FR-1.02). */
    public static NewIssuance unitIssue(String itemId, String assetId) {
        return new NewIssuance(itemId, 1, IssuanceSource.UNIT_ISSUE, assetId, null);
    }

    /** A unit released through the 1-to-1 turnover flow. */
    public static NewIssuance turnover(String itemId, String assetId) {
        return new NewIssuance(itemId, 1, IssuanceSource.TURNOVER, assetId, null);
    }

    /** One unit issued again after a partial return (FR-2.11). */
    public static NewIssuance reissue(String itemId, String assetId) {
        return new NewIssuance(itemId, 1, IssuanceSource.REISSUE, assetId, null);
    }

    /** One unit issued as a replacement. */
    public static NewIssuance replacement(String itemId, String assetId) {
        return new NewIssuance(itemId, 1, IssuanceSource.REPLACEMENT, assetId, null);
    }
}
