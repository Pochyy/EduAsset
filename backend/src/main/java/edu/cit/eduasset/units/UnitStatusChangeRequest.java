package edu.cit.eduasset.units;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * {@code PUT /units/{assetId}/status} (FR-3.08, FR-3.09): a custodian's direct change to a unit's
 * inventory status and/or health state from the Master Ledger. At least one of the two is required;
 * both are enum tokens. The reason is kept in the unit history and the audit log.
 */
public record UnitStatusChangeRequest(
        String inventoryStatus,
        String healthState,
        @NotBlank(message = "Required.")
        @Size(min = 10, max = 500, message = "Must be 10 to 500 characters.") String reason) {
}
