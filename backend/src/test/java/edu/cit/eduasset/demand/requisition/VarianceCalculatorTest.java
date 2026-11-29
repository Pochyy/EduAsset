package edu.cit.eduasset.demand.requisition;

import edu.cit.eduasset.common.enums.VarianceBand;
import java.math.BigDecimal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The pro-rated variance formula of API-CONTRACT §5 / FR-1.10, on its own:
 *
 * <pre>
 * E   = H_base * weeksElapsed / weeksInTerm      // null when H_base == 0
 * C_t = currentTermVolume + quantity
 * V   = (C_t - E) / E * 100                      // null when E is null
 * </pre>
 *
 * <p>The seed variances of docs/REVISION-2-DELTA.md are exercised end to end in
 * {@link RequisitionIntegrationTest}; this class pins the band edges, which the seed does not
 * reach, and the two-decimal rounding the schema stores.
 */
class VarianceCalculatorTest {

    private static final BigDecimal NORMAL_PCT = new BigDecimal("25");
    private static final BigDecimal LOCK_PCT = new BigDecimal("50");

    /** Week 10 of 16, the seed term. */
    private static VarianceOutcome evaluate(String baseline, String priorVolume, int quantity) {
        return VarianceCalculator.evaluate(
                new VarianceInputs(new BigDecimal(baseline), new BigDecimal(priorVolume),
                        quantity, 10, 16),
                NORMAL_PCT, LOCK_PCT);
    }

    @Nested
    @DisplayName("expected volume is pro-rated to the week")
    class ExpectedVolume {

        @Test
        @DisplayName("E = H_base * weeksElapsed / weeksInTerm")
        void prorates() {
            // 16 * 10 / 16 = 10
            assertThat(evaluate("16", "0", 1).expectedVolume())
                    .isEqualByComparingTo(new BigDecimal("10.00"));
            // 2 * 10 / 16 = 1.25
            assertThat(evaluate("2", "0", 1).expectedVolume())
                    .isEqualByComparingTo(new BigDecimal("1.25"));
        }

        @Test
        @DisplayName("stored to two decimals, half up")
        void roundsToTwoDecimals() {
            // 1 * 10 / 16 = 0.625 -> 0.63
            assertThat(evaluate("1", "0", 1).expectedVolume())
                    .isEqualByComparingTo(new BigDecimal("0.63"));
        }

        @Test
        @DisplayName("C_t includes the quantity being requested")
        void currentTermVolumeIncludesRequest() {
            assertThat(evaluate("8", "5", 2).currentTermVolume())
                    .isEqualByComparingTo(new BigDecimal("7"));
        }
    }

    @Nested
    @DisplayName("band boundaries (normal 25%, lock 50%)")
    class Bands {

        /** H_base 320 at week 10 of 16 gives E = 200, so whole C_t values land on exact V. */
        private VarianceOutcome atExpected200(String priorVolume, int quantity) {
            return evaluate("320", priorVolume, quantity);
        }

        @Test
        @DisplayName("V exactly at varianceNormalPct is NORMAL, not ELEVATED")
        void normalInclusiveUpperEdge() {
            // C_t = 250, E = 200 -> V = 25.00
            VarianceOutcome out = atExpected200("150", 100);
            assertThat(out.variancePercent()).isEqualByComparingTo(new BigDecimal("25.00"));
            assertThat(out.band()).isEqualTo(VarianceBand.NORMAL);
        }

        @Test
        @DisplayName("V just above varianceNormalPct is ELEVATED")
        void elevatedLowerEdge() {
            // C_t = 251, E = 200 -> V = 25.50
            VarianceOutcome out = atExpected200("151", 100);
            assertThat(out.variancePercent()).isEqualByComparingTo(new BigDecimal("25.50"));
            assertThat(out.band()).isEqualTo(VarianceBand.ELEVATED);
        }

        @Test
        @DisplayName("V just below varianceLockPct is still ELEVATED")
        void elevatedUpperEdge() {
            // C_t = 299, E = 200 -> V = 49.50
            VarianceOutcome out = atExpected200("199", 100);
            assertThat(out.variancePercent()).isEqualByComparingTo(new BigDecimal("49.50"));
            assertThat(out.band()).isEqualTo(VarianceBand.ELEVATED);
        }

        @Test
        @DisplayName("V exactly at varianceLockPct is ABNORMAL")
        void abnormalInclusiveLowerEdge() {
            // C_t = 300, E = 200 -> V = 50.00
            VarianceOutcome out = atExpected200("200", 100);
            assertThat(out.variancePercent()).isEqualByComparingTo(new BigDecimal("50.00"));
            assertThat(out.band()).isEqualTo(VarianceBand.ABNORMAL);
        }

        @Test
        @DisplayName("negative V is NORMAL (under-consumption is not an anomaly)")
        void negativeVarianceIsNormal() {
            // C_t = 1, E = 1.25 -> V = -20.00
            VarianceOutcome out = evaluate("2", "0", 1);
            assertThat(out.variancePercent()).isEqualByComparingTo(new BigDecimal("-20.00"));
            assertThat(out.band()).isEqualTo(VarianceBand.NORMAL);
        }

        @Test
        @DisplayName("V is stored to two decimals, half up")
        void varianceRoundsToTwoDecimals() {
            // E = 10 * 1 / 3 = 3.33, C_t = 7 -> V = 110.21
            VarianceOutcome out = VarianceCalculator.evaluate(
                    new VarianceInputs(new BigDecimal("10"), new BigDecimal("5"), 2, 1, 3),
                    NORMAL_PCT, LOCK_PCT);
            assertThat(out.expectedVolume()).isEqualByComparingTo(new BigDecimal("3.33"));
            assertThat(out.variancePercent()).isEqualByComparingTo(new BigDecimal("110.21"));
        }
    }

    @Nested
    @DisplayName("no baseline")
    class NoBaseline {

        @Test
        @DisplayName("H_base == 0 yields NO_BASELINE with null E and null V")
        void zeroBaseline() {
            VarianceOutcome out = evaluate("0", "0", 6);
            assertThat(out.band()).isEqualTo(VarianceBand.NO_BASELINE);
            assertThat(out.expectedVolume()).isNull();
            assertThat(out.variancePercent()).isNull();
            assertThat(out.currentTermVolume()).isEqualByComparingTo(new BigDecimal("6"));
        }

        @Test
        @DisplayName("a missing baseline row is no baseline, not a zero expected volume")
        void nullBaseline() {
            VarianceOutcome out = VarianceCalculator.evaluate(
                    new VarianceInputs(null, BigDecimal.ZERO, 4, 10, 16), NORMAL_PCT, LOCK_PCT);
            assertThat(out.band()).isEqualTo(VarianceBand.NO_BASELINE);
            assertThat(out.variancePercent()).isNull();
        }

        @Test
        @DisplayName("week 0 of a term has no elapsed baseline either")
        void zeroWeeksElapsed() {
            VarianceOutcome out = VarianceCalculator.evaluate(
                    new VarianceInputs(new BigDecimal("8"), BigDecimal.ZERO, 1, 0, 16),
                    NORMAL_PCT, LOCK_PCT);
            assertThat(out.band()).isEqualTo(VarianceBand.NO_BASELINE);
            assertThat(out.variancePercent()).isNull();
        }
    }

    @Nested
    @DisplayName("policy bands are configurable")
    class ConfigurablePolicy {

        private final VarianceInputs fortyPercent =
                new VarianceInputs(new BigDecimal("8"), new BigDecimal("5"), 2, 10, 16);

        @Test
        @DisplayName("a widened normal band moves a formerly elevated V to NORMAL")
        void widerNormalBand() {
            assertThat(VarianceCalculator.evaluate(fortyPercent, NORMAL_PCT, LOCK_PCT).band())
                    .isEqualTo(VarianceBand.ELEVATED);
            assertThat(VarianceCalculator.evaluate(fortyPercent, new BigDecimal("45"), LOCK_PCT).band())
                    .isEqualTo(VarianceBand.NORMAL);
        }

        @Test
        @DisplayName("a lowered lock band moves a formerly elevated V to ABNORMAL")
        void lowerLockBand() {
            assertThat(VarianceCalculator.evaluate(fortyPercent, NORMAL_PCT, new BigDecimal("30")).band())
                    .isEqualTo(VarianceBand.ABNORMAL);
        }
    }
}
