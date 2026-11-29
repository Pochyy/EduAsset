package edu.cit.eduasset.demand.requisition;

import java.math.BigDecimal;

/**
 * Everything {@link VarianceCalculator} needs for one requisition (API-CONTRACT §5, FR-1.10).
 *
 * @param baselineVolume  H_base: this lab's consumption of this item over the whole of the last
 *                        comparable term. Null or zero means no usable history.
 * @param priorTermVolume consumption already recorded in this term, excluding this request
 * @param quantity        the quantity being requested now; it counts towards C_t
 * @param weeksElapsed    weeks completed in the current term
 * @param weeksInTerm     length of the term in weeks
 */
public record VarianceInputs(BigDecimal baselineVolume, BigDecimal priorTermVolume, int quantity,
                             int weeksElapsed, int weeksInTerm) {
}
