package edu.cit.eduasset.common;

import edu.cit.eduasset.common.enums.AuditFlagType;
import edu.cit.eduasset.common.enums.FlagSeverity;

/**
 * Creates audit flags (API-CONTRACT §7). Dev A implements this; Dev B calls it, e.g. when
 * a replacement is rejected or a suspicious pattern is detected.
 */
public interface AuditFlagService {

    /**
     * Creates a new, unreviewed audit flag. Idempotent on (type, entityId): if an identical open
     * flag already exists the call is a no-op and returns the existing ID.
     *
     * @param type     the flag category
     * @param severity severity level
     * @param title    short summary (shown in the queue)
     * @param entityId the asset/unit/lot ID this flag is attached to
     * @param meta     brief display meta, e.g. "Detected Nov 19 · KB-0152"
     * @param detail   full description shown when the flag is opened
     * @return the ID of the created or existing flag
     */
    String create(AuditFlagType type, FlagSeverity severity, String title,
                  String entityId, String meta, String detail);

    /**
     * Closes the open flag of this (type, entityId) because the decision that answers it was taken
     * elsewhere, and writes the audit entry for the review.
     *
     * <p>This is how a {@code VARIANCE} flag leaves the audit queue: per docs/HANDOFF.md a variance
     * anomaly is decided in Requisition Review, so approving or rejecting the locked requisition
     * marks its flag reviewed with the decision as the note. The audit queue itself refuses a
     * direct review of one.
     *
     * <p>A no-op when no open flag exists: not every decided row raised a flag, and a decision must
     * not fail because there is nothing to close.
     *
     * @param type     the flag category
     * @param entityId the entity the flag is attached to, e.g. the requisition ID
     * @param actor    the user whose decision closes the flag
     * @param note     the decision, stored as the review note; must be at least 10 characters
     * @return true when a flag was closed
     */
    boolean closeOpenFlag(AuditFlagType type, String entityId, CurrentUser actor, String note);
}
