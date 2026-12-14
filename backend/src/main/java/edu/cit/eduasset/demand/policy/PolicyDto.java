package edu.cit.eduasset.demand.policy;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;

/**
 * API-CONTRACT §5 {@code /settings/policy} payload.
 *
 * <p>Per-field bounds are declared here; the cross-field rule
 * {@code 0 <= varianceNormalPct < varianceLockPct <= 100} is checked in
 * {@link PolicyService} so it can return the §1 error shape with a field error.
 */
public record PolicyDto(
        @NotNull @DecimalMin("0") @DecimalMax("100") BigDecimal varianceNormalPct,
        @NotNull @DecimalMin("0") @DecimalMax("100") BigDecimal varianceLockPct,
        @NotNull @Min(1) @Max(180) Integer forecastWindowDays,
        @NotNull @Min(1) @Max(180) Integer lowVolumeWindowDays,
        @NotNull @Min(1) @Max(20) Integer lowVolumeIssueThreshold,
        @NotNull @DecimalMin("1") @DecimalMax("100") BigDecimal berThresholdPct,
        @NotNull @Min(1) @Max(365) Integer dormantDays,
        @NotNull @DecimalMin(value = "0", inclusive = false) BigDecimal lotUnitCostCutoff,
        /*
         * Monthly AI usage cap in pesos (SRS v1.0 FR-4.09, SDD policy settings). Optional on PUT:
         * left out (null), the current cap is kept, so older clients do not reset it.
         */
        @DecimalMin("0") BigDecimal aiMonthlyCap) {
}
