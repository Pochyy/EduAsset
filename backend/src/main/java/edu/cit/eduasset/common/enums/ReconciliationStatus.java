package edu.cit.eduasset.common.enums;

/**
 * Where a reconciliation session has got to (API-CONTRACT §7, {@code reconciliation_sessions} in
 * V1).
 *
 * <p>{@code SCHEDULED} is a session nobody has started walking yet — the Reconciliation screen's
 * "Next scan" line. The first scan moves it to {@code IN_PROGRESS}, and finishing moves it to
 * {@code FINISHED}, which is terminal: the scan set is the evidence of one walk through one room
 * at one time, so a finished session accepts no more scans.
 */
public enum ReconciliationStatus {
    SCHEDULED,
    IN_PROGRESS,
    FINISHED
}
