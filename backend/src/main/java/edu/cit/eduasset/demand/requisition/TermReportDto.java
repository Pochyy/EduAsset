package edu.cit.eduasset.demand.requisition;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;

/**
 * The per-term variance report of FR-1.16 / API-CONTRACT §5:
 * {@code { "flagged": 3, "confirmed": 0, "rejected": 1, "pending": 2 }}.
 *
 * <p>{@code flagged} counts the term's requisitions whose band locked them for review
 * ({@code ABNORMAL} or {@code NO_BASELINE}); the other three split those by the status they now
 * hold, so {@code confirmed + rejected + pending == flagged}. A processed request — normal, or
 * elevated with a justification — never reached the Custodian and is not counted.
 */
@JsonPropertyOrder({"flagged", "confirmed", "rejected", "pending"})
public record TermReportDto(long flagged, long confirmed, long rejected, long pending) {
}
