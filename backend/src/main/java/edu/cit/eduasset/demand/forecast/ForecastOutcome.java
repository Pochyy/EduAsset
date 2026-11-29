package edu.cit.eduasset.demand.forecast;

import edu.cit.eduasset.common.enums.ForecastBasis;
import edu.cit.eduasset.common.enums.ForecastStatus;
import java.math.BigDecimal;

/**
 * Result of the API-CONTRACT §5 forecast computation.
 * Rates are rounded to 2 dp and {@code daysToDepletion} to 1 dp, matching the contract's worked
 * example ({@code brWindow 0.21}, {@code daysToDepletion 9.3}).
 *
 * @param daysToDepletion null when the burn rate is zero (NO_RECENT_USE)
 */
record ForecastOutcome(
        int stock,
        BigDecimal brWindow,
        BigDecimal brSeason,
        BigDecimal burnRate,
        int windowDays,
        ForecastBasis basis,
        BigDecimal daysToDepletion,
        int triggerDays,
        ForecastStatus status,
        int projectedDemand) {
}
