package edu.cit.eduasset.turnover;

import jakarta.validation.constraints.NotBlank;

/** {@code POST /units/{assetId}/reissue}: the empty, compatible slot to put the spool back into. */
public record ReissueRequest(@NotBlank(message = "Required.") String slotId) {
}
