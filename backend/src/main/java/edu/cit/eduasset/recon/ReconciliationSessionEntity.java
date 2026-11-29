package edu.cit.eduasset.recon;

import edu.cit.eduasset.common.enums.ReconciliationFrequency;
import edu.cit.eduasset.common.enums.ReconciliationStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;

/**
 * One periodic reconciliation of one room (API-CONTRACT §7, FR-3.26,
 * {@code reconciliation_sessions} in V1).
 *
 * <p>The row carries both halves of the feature. Before the walk it is a <b>schedule</b>: a room,
 * a frequency and the {@code nextScanAt} the Reconciliation screen shows. After the walk it is the
 * <b>record</b> of what was found: who finished it, when, and the three counts.
 *
 * <p>The counts are stored even though they can be recomputed from {@code reconciliation_scans},
 * because they cannot be recomputed <em>later</em>: a unit moved next week would change the answer
 * to what was true last Wednesday. The scans are the evidence, these three numbers are the finding.
 *
 * <p>Nothing here mutates a unit. A missing unit is a finding, not a status change — the system
 * never decides on its own that an asset is gone, it raises a flag and a human decides.
 */
@Entity
@Table(name = "reconciliation_sessions")
public class ReconciliationSessionEntity {

    @Id
    @Column(name = "session_id", nullable = false, updatable = false)
    private String sessionId;

    @Column(name = "room_id", nullable = false, updatable = false)
    private String roomId;

    @Enumerated(EnumType.STRING)
    @Column(name = "frequency", nullable = false, updatable = false)
    private ReconciliationFrequency frequency;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private ReconciliationStatus status;

    @Column(name = "next_scan_at", updatable = false)
    private OffsetDateTime nextScanAt;

    @Column(name = "created_by", nullable = false, updatable = false)
    private String createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "finished_by")
    private String finishedBy;

    @Column(name = "finished_at")
    private OffsetDateTime finishedAt;

    @Column(name = "matched_count")
    private Integer matchedCount;

    @Column(name = "missing_count")
    private Integer missingCount;

    @Column(name = "unexpected_count")
    private Integer unexpectedCount;

    protected ReconciliationSessionEntity() {
    }

    ReconciliationSessionEntity(String sessionId, String roomId, ReconciliationFrequency frequency,
                                OffsetDateTime nextScanAt, String createdBy, OffsetDateTime at) {
        this.sessionId = sessionId;
        this.roomId = roomId;
        this.frequency = frequency;
        this.status = ReconciliationStatus.SCHEDULED;
        this.nextScanAt = nextScanAt;
        this.createdBy = createdBy;
        this.createdAt = at;
    }

    /**
     * The first scan starts the walk. Idempotent, because every scan calls it and only the first
     * one has anything to do.
     */
    void markInProgress() {
        if (status == ReconciliationStatus.SCHEDULED) {
            status = ReconciliationStatus.IN_PROGRESS;
        }
    }

    /** Terminal. {@link #isFinished()} is checked by the caller before this is reached. */
    void finish(String actorId, OffsetDateTime at, int matched, int missing, int unexpected) {
        this.status = ReconciliationStatus.FINISHED;
        this.finishedBy = actorId;
        this.finishedAt = at;
        this.matchedCount = matched;
        this.missingCount = missing;
        this.unexpectedCount = unexpected;
    }

    boolean isFinished() {
        return status == ReconciliationStatus.FINISHED;
    }

    public String getSessionId() { return sessionId; }
    public String getRoomId() { return roomId; }
    public ReconciliationFrequency getFrequency() { return frequency; }
    public ReconciliationStatus getStatus() { return status; }
    public OffsetDateTime getNextScanAt() { return nextScanAt; }
    public String getCreatedBy() { return createdBy; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public String getFinishedBy() { return finishedBy; }
    public OffsetDateTime getFinishedAt() { return finishedAt; }
    public Integer getMatchedCount() { return matchedCount; }
    public Integer getMissingCount() { return missingCount; }
    public Integer getUnexpectedCount() { return unexpectedCount; }
}
