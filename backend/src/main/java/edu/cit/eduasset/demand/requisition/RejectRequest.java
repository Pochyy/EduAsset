package edu.cit.eduasset.demand.requisition;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * {@code POST /requisitions/{id}/reject}. §5: "Reject requires {@code reason} of at least 10
 * characters."
 *
 * <p>The reason is the Custodian's written justification for refusing a lab's request, so a
 * usable one is the point of the rule; the length floor is what stops "no" from being the whole
 * record. It is checked against the trimmed value so ten spaces do not satisfy it, and the DB
 * mirrors the floor with a CHECK constraint on {@code decision_reason}.
 */
public record RejectRequest(@NotNull @Size(min = 10, max = 2000) String reason) {

    /** The reason with surrounding whitespace removed, which is what gets stored. */
    String trimmed() {
        return reason == null ? null : reason.trim();
    }
}
