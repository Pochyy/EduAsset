package edu.cit.eduasset.recon;

import edu.cit.eduasset.common.enums.ReconciliationFrequency;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * {@code POST /reconciliation-sessions} (API-CONTRACT §7):
 * {@code { "roomId": "WIL-LAB-3", "frequency": "WEEKLY" }}.
 *
 * <p>{@code roomId} is a {@code labs.lab_id}, not the display name the Reconciliation screen shows
 * in its dropdown — "WIL Lab 3" is the name, {@code WIL-LAB-3} is the ID.
 */
public record NewSessionRequest(
        @NotBlank(message = "Required.") String roomId,
        @NotNull(message = "Must be ONCE, WEEKLY or MONTHLY.") ReconciliationFrequency frequency) {
}
