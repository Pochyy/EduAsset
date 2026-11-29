package edu.cit.eduasset.demand.requisition;

import edu.cit.eduasset.common.enums.VarianceBand;
import java.math.BigDecimal;

/**
 * The computed values stored on the requisition row (SDD §5.1: "computed values stored at decision
 * time"), so a decision made later is read against the figures the lab actually saw.
 *
 * @param expectedVolume    E, or null when there is no usable baseline
 * @param currentTermVolume C_t, including the quantity requested
 * @param variancePercent   V as a percentage to two decimals, or null when E is null
 * @param band              the band E and V fall in
 */
public record VarianceOutcome(BigDecimal expectedVolume, BigDecimal currentTermVolume,
                              BigDecimal variancePercent, VarianceBand band) {

    /** True when the band needs a justification from the lab before it can be processed. */
    public boolean requiresJustification() {
        return band == VarianceBand.ELEVATED;
    }
}
