package edu.cit.eduasset.common;

/**
 * Append-only audit log writer (API-CONTRACT §9). Dev A implements this in the demand module;
 * every other module calls it in the same transaction as the change.
 * The table must never be updated or deleted: enforce with the DB trigger in V1 and the
 * INSERT/SELECT-only database role in docs/db-roles.sql.
 */
public interface AuditLogService {

    /**
     * Records one audit entry. Must be called inside the same transaction as the mutation so a
     * rollback also removes the log entry.
     *
     * @param actor      the CurrentUser performing the action (use "system" for scheduled jobs)
     * @param action     a short, stable verb such as "TURNOVER_SCANNED" or "REQUISITION_REJECTED"
     * @param entityType uppercase class name, e.g. "UNIT", "REQUISITION"
     * @param entityId   the string ID of the affected entity
     * @param detail     free-text context shown in the audit log UI
     */
    void record(CurrentUser actor, String action, String entityType, String entityId, String detail);

    /**
     * Convenience overload for scheduled jobs that do not have an authenticated user.
     */
    void recordSystem(String action, String entityType, String entityId, String detail);
}
