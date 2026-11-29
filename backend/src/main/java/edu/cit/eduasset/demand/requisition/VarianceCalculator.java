package edu.cit.eduasset.demand.requisition;

import edu.cit.eduasset.common.enums.VarianceBand;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/**
 * The pro-rated consumption variance of API-CONTRACT §5 / FR-1.10:
 *
 * <pre>
 * E   = H_base * weeksElapsed / weeksInTerm      // null when H_base == 0 or no past term
 * C_t = currentTermVolume + quantity
 * V   = (C_t - E) / E * 100
 * </pre>
 *
 * <p>Pure and stateless: no clock, no repository, no policy entity — the two band thresholds come
 * in as arguments. Pro-rating is the whole point of FR-1.10: a lab that has used its entire annual
 * allowance by week 10 of 16 is over budget even though it has not exceeded the yearly figure, so
 * the comparison is against the share of the baseline the term has reached, not the baseline.
 */
public final class VarianceCalculator {

    /** Enough working precision that rounding happens once, at the end. */
    private static final MathContext MC = new MathContext(16, RoundingMode.HALF_UP);

    /** The schema stores {@code numeric(12,2)} / {@code numeric(10,2)}. */
    private static final int SCALE = 2;

    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private VarianceCalculator() {
    }

    /**
     * @param normalPct {@code policy.varianceNormalPct} — V up to and including this is NORMAL
     * @param lockPct   {@code policy.varianceLockPct} — V at or above this is ABNORMAL
     */
    public static VarianceOutcome evaluate(VarianceInputs in, BigDecimal normalPct, BigDecimal lockPct) {
        BigDecimal currentTermVolume = prior(in).add(BigDecimal.valueOf(in.quantity()));

        BigDecimal expected = expectedVolume(in);
        if (expected == null) {
            // FR-1.15: no usable baseline means no V at all, not a variance of zero. The request
            // goes to the Custodian in collect-baseline mode.
            return new VarianceOutcome(null, currentTermVolume, null, VarianceBand.NO_BASELINE);
        }

        // V is computed from the stored, rounded E so that the percentage a reviewer sees always
        // reconciles with the expected volume shown beside it.
        BigDecimal variance = currentTermVolume.subtract(expected)
                .divide(expected, MC)
                .multiply(HUNDRED, MC)
                .setScale(SCALE, RoundingMode.HALF_UP);

        return new VarianceOutcome(expected, currentTermVolume, variance,
                band(variance, normalPct, lockPct));
    }

    /**
     * {@code E = H_base * weeksElapsed / weeksInTerm}, or null when there is nothing to pro-rate.
     *
     * <p>Null for a missing baseline row as well as a zero one: an item this lab has never drawn is
     * the no-baseline case, not a lab expected to consume nothing. Week 0 is null for the same
     * reason — dividing by an expected volume of zero would make every request infinitely abnormal
     * in the first week of a term.
     */
    private static BigDecimal expectedVolume(VarianceInputs in) {
        BigDecimal baseline = in.baselineVolume();
        if (baseline == null || baseline.signum() <= 0
                || in.weeksInTerm() <= 0 || in.weeksElapsed() <= 0) {
            return null;
        }
        return baseline.multiply(BigDecimal.valueOf(in.weeksElapsed()), MC)
                .divide(BigDecimal.valueOf(in.weeksInTerm()), MC)
                .setScale(SCALE, RoundingMode.HALF_UP);
    }

    /**
     * The §5 band table. Both edges are deliberate: V exactly at {@code varianceNormalPct} is
     * NORMAL ("V <= varianceNormalPct"), and V exactly at {@code varianceLockPct} is ABNORMAL
     * ("V >= varianceLockPct"), so neither threshold leaves a gap. A negative V — a lab consuming
     * less than its share — is NORMAL.
     */
    private static VarianceBand band(BigDecimal variance, BigDecimal normalPct, BigDecimal lockPct) {
        if (variance.compareTo(normalPct) <= 0) {
            return VarianceBand.NORMAL;
        }
        if (variance.compareTo(lockPct) >= 0) {
            return VarianceBand.ABNORMAL;
        }
        return VarianceBand.ELEVATED;
    }

    private static BigDecimal prior(VarianceInputs in) {
        return in.priorTermVolume() == null ? BigDecimal.ZERO : in.priorTermVolume();
    }
}
