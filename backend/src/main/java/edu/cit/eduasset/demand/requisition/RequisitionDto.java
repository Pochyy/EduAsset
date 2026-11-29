package edu.cit.eduasset.demand.requisition;

import com.fasterxml.jackson.annotation.JsonInclude;
import edu.cit.eduasset.common.enums.RequisitionStatus;
import edu.cit.eduasset.common.enums.VarianceBand;
import java.math.BigDecimal;
import java.time.OffsetDateTime;

/**
 * The requisition as §5 describes the response: "the requisition with {@code baselineVolume},
 * {@code expectedVolume}, {@code currentTermVolume}, {@code variancePercent} (nullable),
 * {@code band}, {@code weeksElapsed}, {@code weeksInTerm} and {@code status}".
 *
 * <p>{@code expectedVolume} and {@code variancePercent} are serialised even when null: a client
 * rendering "—" for a no-baseline request needs to see the field present and empty, not absent.
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record RequisitionDto(
        String requisitionId,
        String labId,
        String itemId,
        String itemName,
        int quantity,
        String unit,
        BigDecimal baselineVolume,
        BigDecimal expectedVolume,
        BigDecimal currentTermVolume,
        BigDecimal variancePercent,
        VarianceBand band,
        int weeksElapsed,
        int weeksInTerm,
        RequisitionStatus status,
        String justification,
        String requestedBy,
        OffsetDateTime requestedAt,
        String decidedBy,
        OffsetDateTime decidedAt,
        String decisionReason) {

    static RequisitionDto from(RequisitionEntity r, String itemName) {
        return new RequisitionDto(r.getRequisitionId(), r.getLabId(), r.getItemId(), itemName,
                r.getQuantity(), r.getUnit(), r.getBaselineVolume(), r.getExpectedVolume(),
                r.getCurrentTermVolume(), r.getVariancePercent(), r.getBand(), r.getWeeksElapsed(),
                r.getWeeksInTerm(), r.getStatus(), r.getJustification(), r.getRequestedBy(),
                r.getRequestedAt(), r.getDecidedBy(), r.getDecidedAt(), r.getDecisionReason());
    }
}
