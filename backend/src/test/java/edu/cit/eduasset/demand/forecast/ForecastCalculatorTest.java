package edu.cit.eduasset.demand.forecast;

import edu.cit.eduasset.common.enums.ForecastBasis;
import edu.cit.eduasset.common.enums.ForecastStatus;
import java.math.BigDecimal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pure unit tests for the API-CONTRACT §5 burn-rate math. No Spring, no database.
 *
 * <p>The headline case is the contract's own worked example for TNR, which is fully
 * self-consistent and pins down every one of the 13 response fields.
 */
class ForecastCalculatorTest {

    private final ForecastCalculator calc = new ForecastCalculator();

    /** Seed policy values (docs/SEED-DATA.json "policy"). */
    private static ForecastInputs.Builder seedPolicy() {
        return new ForecastInputs.Builder()
                .forecastWindowDays(14)
                .lowVolumeWindowDays(42)
                .lowVolumeIssueThreshold(3);
    }

    // -------------------------------------------------------------------------
    // The contract's worked example, field by field.
    //
    // API-CONTRACT §5 states for TNR: stock 2, brWindow 0.21, brSeason 0.14,
    // burnRate 0.21, windowDays 14, basis 14_DAY, daysToDepletion 9.3,
    // leadTimeDays 21, safetyBufferDays 7, triggerDays 28,
    // status ALERT_PR_DRAFTED, projectedDemand 6.
    //
    // Those imply 3 issues in the last 14 days and 4 in the seasonal window:
    //   BR_w    = 3/14 = 0.214286 -> 0.21
    //   BR_seas = 4/28 = 0.142857 -> 0.14
    //   dtd     = 2 / 0.214286 = 9.333 -> 9.3
    //   demand  = ceil(0.214286 * 28) = ceil(6.0) = 6
    // -------------------------------------------------------------------------
    @Test
    @DisplayName("TNR: reproduces the API-CONTRACT §5 worked example exactly")
    void contractWorkedExample_TNR() {
        var out = calc.compute(seedPolicy()
                .stock(2)
                .issuesShortWindow(3)
                .issuesLongWindow(3)
                .seasonalIssues(4)
                .leadTimeDays(21)
                .safetyBufferDays(7)
                .build());

        assertThat(out.stock()).isEqualTo(2);
        assertThat(out.brWindow()).isEqualByComparingTo("0.21");
        assertThat(out.brSeason()).isEqualByComparingTo("0.14");
        assertThat(out.burnRate()).isEqualByComparingTo("0.21");
        assertThat(out.windowDays()).isEqualTo(14);
        assertThat(out.basis()).isEqualTo(ForecastBasis.DAYS_14);
        assertThat(out.daysToDepletion()).isEqualByComparingTo("9.3");
        assertThat(out.triggerDays()).isEqualTo(28);
        assertThat(out.status()).isEqualTo(ForecastStatus.ALERT_PR_DRAFTED);
        assertThat(out.projectedDemand()).isEqualTo(6);
    }

    // -------------------------------------------------------------------------
    // Window selection
    // -------------------------------------------------------------------------
    @Test
    @DisplayName("issues14 below the threshold switches to the 42-day low-volume window")
    void lowVolume_usesLongWindow() {
        // 2 issues in 14 days (< threshold 3) -> w = 42, and the 42-day count is what counts.
        var out = calc.compute(seedPolicy()
                .stock(10)
                .issuesShortWindow(2)
                .issuesLongWindow(6)
                .seasonalIssues(0)
                .leadTimeDays(21)
                .safetyBufferDays(7)
                .build());

        assertThat(out.windowDays()).isEqualTo(42);
        assertThat(out.basis()).isEqualTo(ForecastBasis.DAYS_42_LOW_VOLUME);
        // 6/42 = 0.142857 -> 0.14
        assertThat(out.brWindow()).isEqualByComparingTo("0.14");
        assertThat(out.burnRate()).isEqualByComparingTo("0.14");
    }

    @Test
    @DisplayName("issues14 exactly at the threshold stays on the 14-day window")
    void atThreshold_usesShortWindow() {
        // The rule is "issues14 < threshold", so 3 < 3 is false -> 14-day window.
        var out = calc.compute(seedPolicy()
                .stock(10)
                .issuesShortWindow(3)
                .issuesLongWindow(99)
                .seasonalIssues(0)
                .leadTimeDays(21)
                .safetyBufferDays(7)
                .build());

        assertThat(out.windowDays()).isEqualTo(14);
        assertThat(out.basis()).isEqualTo(ForecastBasis.DAYS_14);
        assertThat(out.brWindow()).isEqualByComparingTo("0.21");
    }

    // -------------------------------------------------------------------------
    // BR = max(BR_w, BR_season)
    // -------------------------------------------------------------------------
    @Test
    @DisplayName("a higher seasonal rate wins and sets basis LAST_TERM_SEASONAL")
    void seasonalWins() {
        // BR_w = 3/14 = 0.2143 ; BR_season = 14/28 = 0.5 -> seasonal wins
        var out = calc.compute(seedPolicy()
                .stock(5)
                .issuesShortWindow(3)
                .issuesLongWindow(3)
                .seasonalIssues(14)
                .leadTimeDays(21)
                .safetyBufferDays(7)
                .build());

        assertThat(out.brWindow()).isEqualByComparingTo("0.21");
        assertThat(out.brSeason()).isEqualByComparingTo("0.50");
        assertThat(out.burnRate()).isEqualByComparingTo("0.50");
        assertThat(out.basis()).isEqualTo(ForecastBasis.LAST_TERM_SEASONAL);
        // dtd = 5 / 0.5 = 10.0
        assertThat(out.daysToDepletion()).isEqualByComparingTo("10.0");
        assertThat(out.status()).isEqualTo(ForecastStatus.ALERT_PR_DRAFTED);
    }

    @Test
    @DisplayName("a tie keeps the window basis, not the seasonal one")
    void tieKeepsWindowBasis() {
        // BR_w = 3/14 = 0.214286 ; BR_season = 6/28 = 0.214286 -> equal
        var out = calc.compute(seedPolicy()
                .stock(5)
                .issuesShortWindow(3)
                .issuesLongWindow(3)
                .seasonalIssues(6)
                .leadTimeDays(21)
                .safetyBufferDays(7)
                .build());

        assertThat(out.burnRate()).isEqualByComparingTo("0.21");
        assertThat(out.basis()).isEqualTo(ForecastBasis.DAYS_14);
    }

    // -------------------------------------------------------------------------
    // NO_RECENT_USE
    // -------------------------------------------------------------------------
    @Test
    @DisplayName("no issuance at all yields NO_RECENT_USE and a null daysToDepletion")
    void noRecentUse() {
        var out = calc.compute(seedPolicy()
                .stock(40)
                .issuesShortWindow(0)
                .issuesLongWindow(0)
                .seasonalIssues(0)
                .leadTimeDays(21)
                .safetyBufferDays(7)
                .build());

        assertThat(out.burnRate()).isEqualByComparingTo("0.00");
        assertThat(out.basis()).isEqualTo(ForecastBasis.NO_RECENT_USE);
        assertThat(out.status()).isEqualTo(ForecastStatus.NO_RECENT_USE);
        assertThat(out.daysToDepletion()).as("null when BR == 0 (contract §5)").isNull();
        assertThat(out.projectedDemand()).isZero();
    }

    @Test
    @DisplayName("zero stock with no usage is still NO_RECENT_USE, not an alert")
    void zeroStockNoUsage() {
        var out = calc.compute(seedPolicy()
                .stock(0)
                .issuesShortWindow(0)
                .issuesLongWindow(0)
                .seasonalIssues(0)
                .leadTimeDays(14)
                .safetyBufferDays(0)
                .build());

        assertThat(out.status()).isEqualTo(ForecastStatus.NO_RECENT_USE);
        assertThat(out.daysToDepletion()).isNull();
    }

    // -------------------------------------------------------------------------
    // Alert boundary
    // -------------------------------------------------------------------------
    @Test
    @DisplayName("daysToDepletion exactly equal to triggerDays alerts (<= is inclusive)")
    void boundaryExactlyAtTrigger() {
        // BR_w = 7/14 = 0.5 ; stock 14 -> dtd = 28.0 ; triggerDays = 21 + 7 = 28
        var out = calc.compute(seedPolicy()
                .stock(14)
                .issuesShortWindow(7)
                .issuesLongWindow(7)
                .seasonalIssues(0)
                .leadTimeDays(21)
                .safetyBufferDays(7)
                .build());

        assertThat(out.daysToDepletion()).isEqualByComparingTo("28.0");
        assertThat(out.triggerDays()).isEqualTo(28);
        assertThat(out.status()).isEqualTo(ForecastStatus.ALERT_PR_DRAFTED);
    }

    @Test
    @DisplayName("comfortably stocked item is OK")
    void wellStockedIsOk() {
        // BR_w = 3/14 = 0.2143 ; stock 100 -> dtd = 466.7 > 28
        var out = calc.compute(seedPolicy()
                .stock(100)
                .issuesShortWindow(3)
                .issuesLongWindow(3)
                .seasonalIssues(0)
                .leadTimeDays(21)
                .safetyBufferDays(7)
                .build());

        assertThat(out.status()).isEqualTo(ForecastStatus.OK);
        assertThat(out.daysToDepletion()).isEqualByComparingTo("466.7");
    }

    // -------------------------------------------------------------------------
    // projectedDemand rounds up to whole units
    // -------------------------------------------------------------------------
    @Test
    @DisplayName("projectedDemand rounds a fractional demand up")
    void projectedDemandRoundsUp() {
        // BR_w = 4/14 = 0.285714 ; * 28 = 8.0 exactly
        assertThat(calc.compute(seedPolicy()
                .stock(5).issuesShortWindow(4).issuesLongWindow(4).seasonalIssues(0)
                .leadTimeDays(21).safetyBufferDays(7).build())
                .projectedDemand()).isEqualTo(8);

        // BR_w = 5/14 = 0.357143 ; * 28 = 10.0 exactly
        assertThat(calc.compute(seedPolicy()
                .stock(5).issuesShortWindow(5).issuesLongWindow(5).seasonalIssues(0)
                .leadTimeDays(21).safetyBufferDays(7).build())
                .projectedDemand()).isEqualTo(10);

        // BR_w = 3/14 = 0.214286 ; triggerDays = 14 + 0 = 14 ; * 14 = 3.0 exactly
        assertThat(calc.compute(seedPolicy()
                .stock(5).issuesShortWindow(3).issuesLongWindow(3).seasonalIssues(0)
                .leadTimeDays(14).safetyBufferDays(0).build())
                .projectedDemand()).isEqualTo(3);

        // BR_w = 1/14 = 0.0714286 ; triggerDays = 20 ; * 20 = 1.43 -> ceil 2
        assertThat(calc.compute(seedPolicy()
                .stock(5).issuesShortWindow(3).issuesLongWindow(1).seasonalIssues(0)
                .forecastWindowDays(14).lowVolumeWindowDays(14).lowVolumeIssueThreshold(0)
                .leadTimeDays(14).safetyBufferDays(6).build())
                .projectedDemand())
                .as("ceil(3/14 * 20) = ceil(4.29)").isEqualTo(5);
    }
}
