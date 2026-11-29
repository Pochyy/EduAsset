package edu.cit.eduasset.turnover;

import edu.cit.eduasset.common.enums.ReturnCondition;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * {@code POST /turnovers/{turnoverId}/scan}: the spent unit the lab has in hand, and the state it
 * is coming back in.
 *
 * <p>{@code PARTIAL} is accepted only for an item flagged {@code partial_return} (FR-2.11);
 * anything else is a field error on {@code returnCondition}, not a 409, so the lab is told which
 * input was wrong.
 */
public record ScanRequest(
        @NotBlank(message = "Required.") String assetId,
        @NotNull(message = "Must be EMPTY or PARTIAL.") ReturnCondition returnCondition) {
}
