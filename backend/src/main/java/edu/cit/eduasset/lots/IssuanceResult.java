package edu.cit.eduasset.lots;

/**
 * What {@code POST /issuances} recorded. {@code lot} is the lot after the issue (lot branch);
 * {@code assetId} the unit put into use (unit branch).
 */
public record IssuanceResult(
        String itemId,
        int quantity,
        String labId,
        String source,
        LotDto lot,
        String assetId) {
}
