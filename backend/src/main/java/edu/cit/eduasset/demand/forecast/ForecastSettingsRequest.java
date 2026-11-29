package edu.cit.eduasset.demand.forecast;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * API-CONTRACT §5 {@code PUT /items/{itemId}/forecast-settings}.
 * Lead time 14-21 and safety buffer 0-30, both integers (§9 validation rules).
 * Window lengths are policy values and are changed through {@code /settings/policy}, not here.
 */
public record ForecastSettingsRequest(
        @NotNull @Min(14) @Max(21) Integer leadTimeDays,
        @NotNull @Min(0) @Max(30) Integer safetyBufferDays) {
}
