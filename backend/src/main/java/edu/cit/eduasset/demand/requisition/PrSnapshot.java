package edu.cit.eduasset.demand.requisition;

import edu.cit.eduasset.common.enums.ForecastBasis;
import edu.cit.eduasset.common.enums.ForecastStatus;
import java.math.BigDecimal;

/**
 * One item's freshly computed forecast, handed from the forecast module to the requisition module.
 *
 * <p>This exists so {@code ForecastOutcome} can stay package-private to
 * {@code demand.forecast}: the requisition module needs the numbers, not the calculator's internals.
 *
 * @param daysToDepletion null when the burn rate is zero (NO_RECENT_USE)
 */
public record PrSnapshot(
        String itemId,
        String itemName,
        String unit,
        int stock,
        BigDecimal brWindow,
        BigDecimal brSeason,
        BigDecimal burnRate,
        ForecastBasis basis,
        BigDecimal daysToDepletion,
        int triggerDays,
        ForecastStatus status,
        int projectedDemand) {

    /** True when this forecast is the §5 trigger condition for drafting a PR. */
    public boolean isAlerting() {
        return status == ForecastStatus.ALERT_PR_DRAFTED;
    }
}
