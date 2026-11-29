package edu.cit.eduasset.demand.forecast;

import com.fasterxml.jackson.annotation.JsonInclude;
import edu.cit.eduasset.common.enums.ForecastBasis;
import edu.cit.eduasset.common.enums.ForecastStatus;
import java.math.BigDecimal;

/**
 * API-CONTRACT §5 forecast row, as returned by {@code GET /items/{itemId}/forecast} and
 * {@code GET /reorder-alerts}.
 *
 * <p>{@code daysToDepletion} is null when the status is {@code NO_RECENT_USE}; it is serialised as
 * an explicit null rather than omitted, because the contract documents the field as nullable.
 * {@code purchaseRequisitionId} is present whenever the item has an open purchase requisition,
 * which is the case for every alerting item; it is omitted otherwise.
 */
public record ForecastDto(
        String itemId,
        String name,
        int stock,
        BigDecimal brWindow,
        BigDecimal brSeason,
        BigDecimal burnRate,
        int windowDays,
        ForecastBasis basis,
        BigDecimal daysToDepletion,
        int leadTimeDays,
        int safetyBufferDays,
        int triggerDays,
        ForecastStatus status,
        int projectedDemand,
        @JsonInclude(JsonInclude.Include.NON_NULL) String purchaseRequisitionId) {
}
