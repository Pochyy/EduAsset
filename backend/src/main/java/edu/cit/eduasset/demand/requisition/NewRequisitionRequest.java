package edu.cit.eduasset.demand.requisition;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * {@code POST /requisitions} (API-CONTRACT §5):
 * {@code { "itemId": "A4", "quantity": 4, "labId": "WIL-LAB-3", "justification": null }}.
 *
 * <p>The 1–100 bound is the schema's own CHECK on {@code requisitions.quantity}; it is declared
 * here as well so an out-of-range quantity comes back as the §1 field-error shape rather than a
 * constraint-violation 500.
 *
 * <p>{@code justification} is optional at this level: whether one is required depends on the band
 * the server computes, which is not knowable from the payload, so {@link RequisitionService}
 * enforces that rule.
 */
public record NewRequisitionRequest(
        @NotBlank String itemId,
        @NotNull @Min(1) @Max(100) Integer quantity,
        @NotBlank String labId,
        @Size(max = 2000) String justification) {

    /** The justification with surrounding whitespace removed, or null when effectively absent. */
    String normalizedJustification() {
        if (justification == null || justification.isBlank()) {
            return null;
        }
        return justification.trim();
    }
}
