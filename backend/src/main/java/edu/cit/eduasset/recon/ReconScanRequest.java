package edu.cit.eduasset.recon;

import jakarta.validation.constraints.NotBlank;

/**
 * {@code POST /reconciliation-sessions/{id}/scans} (API-CONTRACT §7):
 * {@code { "assetId": "WS-0301" }}.
 *
 * <p>Only presence is validated. An ID that matches no unit is a legitimate scan — it is recorded
 * and reported as unexpected — so there is no existence check and no format constraint here.
 */
public record ReconScanRequest(@NotBlank(message = "Required.") String assetId) {
}
