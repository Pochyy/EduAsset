package edu.cit.eduasset.turnover;

import jakarta.validation.constraints.NotBlank;

/**
 * {@code POST /turnovers}: swap the unit currently {@code IN_USE} in {@code slotId} for
 * {@code newAssetId}. An empty slot is refused with {@code 409 EMPTY_SLOT} and routed to
 * {@code POST /turnovers/exceptions}.
 */
public record NewTurnoverRequest(
        @NotBlank(message = "Required.") String slotId,
        @NotBlank(message = "Required.") String newAssetId) {
}
