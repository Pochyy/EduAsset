package edu.cit.eduasset.maintenance;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

/** Request and response shapes for repairs, BER and condemnation (FR-3.13 to FR-3.17, FR-3.29). */
public final class RepairDtos {

    private RepairDtos() {
    }

    /**
     * {@code POST /units/{assetId}/repairs}: a technician's quote, or a "not repairable" verdict.
     * A quote is required when the unit is repairable (FR-3.14); without one the recommendation is
     * made from the repair history alone.
     */
    public record RepairQuoteRequest(
            @DecimalMin(value = "0", message = "Cannot be negative.") BigDecimal quoteAmount,
            @NotNull(message = "Required.") Boolean repairable,
            @Size(max = 240, message = "At most 240 characters.") String description) {
    }

    /**
     * The outcome of a quote: {@code REPAIR_APPROVED} (repairable and BER below the threshold: the
     * unit is UNDER_REPAIR) or {@code RECOMMENDED} (a condemnation recommendation for the
     * custodian; nothing is condemned yet, FR-3.16).
     */
    public record RepairResult(
            String assetId,
            String outcome,
            BigDecimal berPct,
            BigDecimal thresholdPct,
            BigDecimal quoteAmount,
            BigDecimal cumulativeRepairCost,
            BigDecimal replacementValue,
            String quoteId,
            String repairId,
            String condemnationId,
            String formNo,
            String healthState) {
    }

    /** {@code PUT /condemnations/{id}/decision} (FR-3.29). */
    public record DecisionRequest(
            @NotNull(message = "Must be APPROVE or OVERRIDE.") String decision,
            @Size(max = 2000, message = "At most 2000 characters.") String reason) {
    }

    public record CondemnationDto(
            String id,
            String assetId,
            String itemName,
            String formNo,
            BigDecimal berPct,
            String status,
            String quoteId,
            BigDecimal quoteAmount,
            OffsetDateTime createdAt,
            String decidedBy,
            String decisionReason,
            OffsetDateTime decidedAt) {
    }

    /** One line of the maintenance expense ledger (FR-3.13, FR-3.17). */
    public record RepairEntry(
            String repairId,
            String whenLabel,
            String description,
            BigDecimal cost,
            String decision,
            OffsetDateTime createdAt) {
    }

    /** {@code GET /repairs}: one line of any unit's maintenance expense ledger, oldest first. */
    public record RepairLogEntry(
            String repairId,
            String assetId,
            String whenLabel,
            String description,
            BigDecimal cost,
            String decision,
            OffsetDateTime createdAt) {
    }

    /** {@code GET /units/{assetId}/repairs}: the unit's ledger and its condemnation records. */
    public record RepairHistory(
            String assetId,
            String itemName,
            BigDecimal replacementValue,
            BigDecimal cumulativeRepairCost,
            BigDecimal thresholdPct,
            String healthState,
            List<RepairEntry> repairs,
            List<CondemnationDto> condemnations) {
    }
}
