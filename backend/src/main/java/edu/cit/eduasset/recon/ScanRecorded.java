package edu.cit.eduasset.recon;

/**
 * The answer to one scan during a walk (API-CONTRACT §7
 * {@code POST /reconciliation-sessions/{id}/scans}).
 *
 * <p>{@code knownUnit} and {@code expected} are separate on purpose, because they fail separately
 * and the person holding the scanner should be told which happened:
 *
 * <ul>
 *   <li>known and expected — the ordinary case, the progress bar moves.
 *   <li>known but not expected — a real unit registered to somewhere else. The Reconciliation
 *       screen's "Unexpected in this room" warning. {@code KB-0099} in a WIL-LAB-3 walk.
 *   <li>not known — an ID matching no unit at all: a label from outside the system, or a typo.
 *       Recorded, not rejected.
 * </ul>
 *
 * @param sessionId   the session the scan was recorded against
 * @param assetId     the ID as scanned
 * @param knownUnit   true when the ID matches a row in {@code units}
 * @param expected    true when the unit is one this room should contain
 * @param scanCount   how many scans this session now holds
 * @param expectedCount how many units the room is expected to hold, for the progress bar
 */
public record ScanRecorded(
        String sessionId,
        String assetId,
        boolean knownUnit,
        boolean expected,
        int scanCount,
        int expectedCount) {
}
