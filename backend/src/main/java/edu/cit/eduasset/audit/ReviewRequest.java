package edu.cit.eduasset.audit;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * {@code POST /audit-flags/{id}/review}. §7: the note is "required and at least 10 characters".
 *
 * <p>The note is the Custodian's written record of what they found when they looked at a flagged
 * pattern, so a usable one is the point of the rule; the length floor is what stops "ok" from being
 * the whole record. It is checked against the trimmed value so ten spaces do not satisfy it, and
 * {@code audit_flags} mirrors the floor with a CHECK constraint on {@code review_note}.
 */
public record ReviewRequest(@NotNull @Size(min = 10, max = 2000) String note) {

    /** The note with surrounding whitespace removed, which is what gets stored. */
    String trimmed() {
        return note == null ? null : note.trim();
    }
}
