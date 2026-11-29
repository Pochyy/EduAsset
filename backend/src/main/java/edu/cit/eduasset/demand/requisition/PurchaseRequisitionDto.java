package edu.cit.eduasset.demand.requisition;

import com.fasterxml.jackson.annotation.JsonInclude;
import edu.cit.eduasset.common.enums.ForecastBasis;
import edu.cit.eduasset.common.enums.PurchaseRequisitionStatus;
import java.math.BigDecimal;
import java.time.OffsetDateTime;

/**
 * API-CONTRACT §5 {@code GET /items/{itemId}/purchase-requisition}: "the pre-generated PR:
 * prNumber, item, requesting unit, current stock, brWindow, brSeason, burnRate, basis, days to
 * depletion, trigger, projected demand, requested quantity, status".
 *
 * <p>{@code daysToDepletion} is serialised as an explicit null rather than omitted, as in
 * {@code ForecastDto} — the field is documented as nullable.
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record PurchaseRequisitionDto(
        String prNumber,
        String itemId,
        String itemName,
        String unit,
        String requestingUnit,
        int currentStock,
        BigDecimal brWindow,
        BigDecimal brSeason,
        BigDecimal burnRate,
        ForecastBasis basis,
        BigDecimal daysToDepletion,
        int triggerDays,
        int projectedDemand,
        int requestedQuantity,
        PurchaseRequisitionStatus status,
        OffsetDateTime createdAt) {
}
