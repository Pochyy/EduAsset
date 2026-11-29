package edu.cit.eduasset.recon;

import com.fasterxml.jackson.annotation.JsonInclude;
import edu.cit.eduasset.common.enums.ReconciliationFrequency;
import edu.cit.eduasset.common.enums.ReconciliationStatus;
import java.time.OffsetDateTime;

/**
 * A reconciliation session as the Reconciliation screen reads it (API-CONTRACT §7).
 *
 * <p>{@code nextScanAt} is null for a {@code ONCE} session and is omitted from the JSON rather
 * than sent as {@code null}: "no next scan" and "a next scan I have not told you about" are
 * different things to a client rendering a "Next scan:" line.
 *
 * <p>{@code expectedCount} is computed live from the room, not stored, so a {@code SCHEDULED}
 * session's dropdown entry ("WIL Lab 3 (8 units expected)") is current at the moment someone opens
 * the screen. The three result counts are the opposite: stored on the row, because they are the
 * finding of one particular walk and must not drift afterwards.
 *
 * @param sessionId       {@code RS-###}
 * @param roomId          the {@code labs.lab_id} walked
 * @param roomName        that lab's display name, e.g. "WIL Lab 3"
 * @param frequency       schedule cadence
 * @param status          SCHEDULED, IN_PROGRESS or FINISHED
 * @param nextScanAt      when the next walk is due, or null for ONCE
 * @param expectedCount   how many units the room is expected to hold right now
 * @param scanCount       how many scans this session has recorded so far
 * @param matched         matched units, or null until the session is finished
 * @param missing         missing units, or null until the session is finished
 * @param unexpected      unexpected units, or null until the session is finished
 * @param createdBy       the custodian who scheduled it
 * @param createdAt       when it was scheduled
 * @param finishedBy      the custodian who finished it, or null
 * @param finishedAt      when it was finished, or null
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ReconciliationSessionDto(
        String sessionId,
        String roomId,
        String roomName,
        ReconciliationFrequency frequency,
        ReconciliationStatus status,
        OffsetDateTime nextScanAt,
        int expectedCount,
        int scanCount,
        Integer matched,
        Integer missing,
        Integer unexpected,
        String createdBy,
        OffsetDateTime createdAt,
        String finishedBy,
        OffsetDateTime finishedAt) {

    static ReconciliationSessionDto of(ReconciliationSessionEntity s, String roomName,
                                       int expectedCount, int scanCount) {
        return new ReconciliationSessionDto(
                s.getSessionId(), s.getRoomId(), roomName, s.getFrequency(), s.getStatus(),
                s.getNextScanAt(), expectedCount, scanCount,
                s.getMatchedCount(), s.getMissingCount(), s.getUnexpectedCount(),
                s.getCreatedBy(), s.getCreatedAt(), s.getFinishedBy(), s.getFinishedAt());
    }
}
