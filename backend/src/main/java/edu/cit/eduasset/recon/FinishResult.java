package edu.cit.eduasset.recon;

import java.util.List;

/**
 * The result of a finished walk (API-CONTRACT §7
 * {@code POST /reconciliation-sessions/{id}/finish}): "Compares scans with the room's expected
 * units; returns {@code matched}, {@code missing}, {@code unexpected}, and creates one
 * {@code RECONCILIATION} audit flag per discrepancy."
 *
 * <p>The three lists are asset IDs, each sorted, and they partition the walk: {@code matched} and
 * {@code missing} together are the expected units, {@code unexpected} is everything scanned that
 * was not expected.
 *
 * <p>{@code flagsCreated} can be lower than {@code missing + unexpected} without anything being
 * wrong. Flags are idempotent per unit while they are open, so a unit that was already flagged as
 * missing last week is not flagged again this week — the count is new flags, not discrepancies.
 *
 * @param sessionId     the session finished
 * @param roomId        the lab walked
 * @param expectedCount {@code matched.size() + missing.size()}, kept explicit for the screen
 * @param matched       expected units that were scanned
 * @param missing       expected units that were not scanned
 * @param unexpected    scanned IDs the room was not expected to hold, known units or not
 * @param flagsCreated  how many new audit flags this finish raised
 */
public record FinishResult(
        String sessionId,
        String roomId,
        int expectedCount,
        List<String> matched,
        List<String> missing,
        List<String> unexpected,
        int flagsCreated) {
}
