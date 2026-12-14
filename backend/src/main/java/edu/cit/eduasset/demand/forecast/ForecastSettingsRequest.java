package edu.cit.eduasset.demand.forecast;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * API-CONTRACT §5 {@code PUT /items/{itemId}/forecast-settings}.
 *
 * <p>Lead time is per item (FR-1.05). 14-21 days is the CIT purchasing default, not a limit: SRS
 * and SDD v1.0 let the measured median replace it, so any whole number of days from 1 to 365 is
 * accepted. Safety buffer 0-30. Window lengths are policy values and are changed through
 * {@code /settings/policy}, not here.
 */
public record ForecastSettingsRequest(
        @NotNull @Min(1) @Max(365) Integer leadTimeDays,
        @NotNull @Min(0) @Max(30) Integer safetyBufferDays) {
}
