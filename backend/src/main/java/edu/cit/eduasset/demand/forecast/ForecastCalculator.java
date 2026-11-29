package edu.cit.eduasset.demand.forecast;

import edu.cit.eduasset.common.enums.ForecastBasis;
import edu.cit.eduasset.common.enums.ForecastStatus;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import org.springframework.stereotype.Component;

/**
 * The API-CONTRACT §5 / SDD §5.1 forecast computation (FR-1.03, FR-1.04).
 *
 * <pre>
 * w          = issues14 &lt; policy.lowVolumeIssueThreshold
 *                ? policy.lowVolumeWindowDays : policy.forecastWindowDays
 * BR_w       = issues in the last w days / w
 * BR_season  = last-term issues in the same weeks / (leadTimeDays + safetyBufferDays)
 * BR         = max(BR_w, BR_season)
 * dtd        = BR &gt; 0 ? stock / BR : null
 * status     = BR == 0           ? NO_RECENT_USE
 *            : dtd &lt;= triggerDays ? ALERT_PR_DRAFTED : OK
 * </pre>
 *
 * <p>Each burn rate is a rational {@code issues / days}. The winning rate is carried as that pair
 * and divided only once, at the point of display, so no intermediate rounding leaks into a result.
 * This matters for {@code projectedDemand}: dividing first gives
 * {@code 3/14 = 0.214285714286}, and {@code x 28 = 6.000000000008}, which rounds up to 7 instead of
 * the contract's 6. Comparing and scaling the ratios exactly avoids that entirely.
 *
 * <p>Pure: no database, no clock, no Spring state. All time-window counting happens in
 * {@link ForecastService}, which hands the counts over in {@link ForecastInputs}.
 */
@Component
public class ForecastCalculator {

    private static final MathContext MC = new MathContext(12, RoundingMode.HALF_UP);

    ForecastOutcome compute(ForecastInputs in) {
        int triggerDays = in.leadTimeDays() + in.safetyBufferDays();

        // Window length: a low-volume item gets the longer, smoother window.
        boolean lowVolume = in.issuesShortWindow() < in.lowVolumeIssueThreshold();
        int windowDays = lowVolume ? in.lowVolumeWindowDays() : in.forecastWindowDays();
        int windowIssues = lowVolume ? in.issuesLongWindow() : in.issuesShortWindow();

        int seasonalIssues = Math.max(in.seasonalIssues(), 0);
        if (windowIssues < 0) {
            windowIssues = 0;
        }

        // BR_w = windowIssues/windowDays, BR_season = seasonalIssues/triggerDays.
        // Compare exactly by cross-multiplication rather than on divided values.
        boolean seasonalHigher = windowDays > 0 && triggerDays > 0
                && (long) seasonalIssues * windowDays > (long) windowIssues * triggerDays;
        if (triggerDays <= 0) {
            seasonalIssues = 0;
        }

        // The winning rate, kept as an exact ratio.
        int rateIssues = seasonalHigher ? seasonalIssues : windowIssues;
        int rateDays = seasonalHigher ? triggerDays : windowDays;

        boolean noUse = rateIssues <= 0 || rateDays <= 0;

        BigDecimal brWindow = rate(windowIssues, windowDays);
        BigDecimal brSeason = rate(seasonalIssues, triggerDays);
        BigDecimal burnRate = rate(rateIssues, rateDays);

        // dtd = stock / (issues/days) = stock * days / issues
        BigDecimal daysToDepletion = noUse ? null
                : BigDecimal.valueOf((long) in.stock() * rateDays)
                        .divide(BigDecimal.valueOf(rateIssues), 1, RoundingMode.HALF_UP);

        ForecastBasis basis;
        if (noUse) {
            basis = ForecastBasis.NO_RECENT_USE;
        } else if (seasonalHigher) {
            basis = ForecastBasis.LAST_TERM_SEASONAL;
        } else if (lowVolume) {
            basis = ForecastBasis.DAYS_42_LOW_VOLUME;
        } else {
            basis = ForecastBasis.DAYS_14;
        }

        ForecastStatus status;
        if (noUse) {
            status = ForecastStatus.NO_RECENT_USE;
        } else if (daysToDepletion.compareTo(BigDecimal.valueOf(triggerDays)) <= 0) {
            status = ForecastStatus.ALERT_PR_DRAFTED;
        } else {
            status = ForecastStatus.OK;
        }

        // Demand over one lead time + buffer = BR * triggerDays, rounded up to whole units.
        // Computed as an exact ratio: issues * triggerDays / days.
        int projectedDemand = noUse ? 0
                : BigDecimal.valueOf((long) rateIssues * triggerDays)
                        .divide(BigDecimal.valueOf(rateDays), 0, RoundingMode.CEILING)
                        .intValueExact();

        return new ForecastOutcome(
                in.stock(),
                scale2(brWindow),
                scale2(brSeason),
                scale2(burnRate),
                windowDays,
                basis,
                daysToDepletion,
                triggerDays,
                status,
                projectedDemand);
    }

    private static BigDecimal rate(int issues, int days) {
        if (issues <= 0 || days <= 0) {
            return BigDecimal.ZERO;
        }
        return BigDecimal.valueOf(issues).divide(BigDecimal.valueOf(days), MC);
    }

    private static BigDecimal scale2(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }
}
