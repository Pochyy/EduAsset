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
}
