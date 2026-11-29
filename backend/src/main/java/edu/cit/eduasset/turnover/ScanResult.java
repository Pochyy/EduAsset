package edu.cit.eduasset.turnover;

import edu.cit.eduasset.common.enums.InventoryStatus;

/**
 * The body of a successful scan (API-CONTRACT §6):
 * {@code { "match": true, "oldStatus": "RETURNED_PARTIAL" }}.
 *
 * <p>A mismatch never comes back through here — it is a {@code 409 SPENT_UNIT_MISMATCH} whose
 * error body carries {@code "match": false} via {@code ApiException.extra}.
 */
public record ScanResult(boolean match, InventoryStatus oldStatus) {

    static ScanResult matched(InventoryStatus oldStatus) {
        return new ScanResult(true, oldStatus);
    }
}
