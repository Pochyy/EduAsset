package edu.cit.eduasset.common.enums;

/**
 * What caused an {@code item_issuances} row. These tokens are the full vocabulary of the
 * {@code item_issuances.source} CHECK constraint in V1, so the names are the stored values.
 *
 * <p>Note the token is {@code TURNOVER}, not {@code TURNOVER_RELEASE}: the column was defined with
 * the shorter name, and the issuance is written when the turnover is released either way.
 */
public enum IssuanceSource {

    /** A unit issued through the 1-to-1 turnover flow, on release (API-CONTRACT §6). */
    TURNOVER,

    /** A quantity drawn from a consumable lot (API-CONTRACT §7, {@code POST /lots/{lotId}/issue}). */
    LOT_ISSUE,

    /**
     * A per-unit consumable that is not 1-to-1, issued by scanning its QR code
     * ({@code POST /issuances}, SRS v1.0 FR-1.02).
     */
    UNIT_ISSUE,

    /** A unit issued again after a partial return, e.g. a filament spool (FR-2.11). */
    REISSUE,

    /** A unit issued as the replacement for a condemned or defective one (API-CONTRACT §7). */
    REPLACEMENT,

    /**
     * Demo history written by the dev seed loader, never by an application flow.
     * {@code IssuanceService} rejects it; only
     * {@link edu.cit.eduasset.config.seed.DemandHistorySeedLoader} writes rows with this source.
     */
    SEED;

    /** True when an application flow may record this source. */
    public boolean isApplicationSource() {
        return this != SEED;
    }
}
