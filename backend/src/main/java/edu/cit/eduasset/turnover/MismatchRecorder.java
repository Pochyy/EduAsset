package edu.cit.eduasset.turnover;

import edu.cit.eduasset.common.AuditLogService;
import edu.cit.eduasset.common.CurrentUser;
import edu.cit.eduasset.common.enums.ReturnCondition;
import edu.cit.eduasset.common.time.AppClock;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes the record of a mismatched scan in a transaction of its own, so it survives the
 * {@code 409 SPENT_UNIT_MISMATCH} that follows it.
 *
 * <p><b>Why this exists.</b> FR-2.06 wants two things from a mismatch that normally cannot
 * coexist: the request must fail (issuance stays locked, nothing moves) <i>and</i> the attempt must
 * be on record. Throwing {@code ApiException} from inside {@link TurnoverService}'s transaction
 * would roll the scan row and the audit entry back with it, and the only trace of a lab presenting
 * the wrong cartridge would be a 409 in a log file nobody reads. {@code REQUIRES_NEW} suspends the
 * caller's transaction, commits this evidence on its own connection, and hands control back; the
 * caller then throws, and rolls back a transaction that has nothing left in it.
 *
 * <p><b>Order matters.</b> Call this <i>before</i> throwing, and never from a path that has
 * already written something the throw is meant to undo — this commit cannot see the caller's
 * uncommitted rows, and the caller's rollback cannot undo this commit.
 *
 * <p>Nothing here raises an audit <i>flag</i>. A mismatch is logged, not queued: FR-2.06 asks for
 * the audit log, and FR-2.10 puts only turnover exceptions in the custodian's queue.
 * {@code AuditFlagType.MISMATCH} exists but is deliberately unused — see docs/BACKEND-PLAN.md.
 */
@Component
class MismatchRecorder {

    private final TurnoverScanRepository scans;
    private final AuditLogService audit;
    private final AppClock clock;

    MismatchRecorder(TurnoverScanRepository scans, AuditLogService audit, AppClock clock) {
        this.scans = scans;
        this.audit = audit;
        this.clock = clock;
    }

    /**
     * Commits the scan row and the {@code MISMATCH} audit entry for a scan that did not match.
     *
     * @param turnover  the turnover scanned against; must already be committed, or the scan row's
     *                  foreign key will fail
     * @param scannedId whatever the lab actually presented — may belong to no unit at all
     * @param condition the return condition they claimed, kept for context
     * @param actor     the lab user who scanned
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    void record(TurnoverEntity turnover, String scannedId, ReturnCondition condition,
                CurrentUser actor) {
        scans.save(TurnoverScanEntity.mismatched(
                turnover.getTurnoverId(), scannedId, condition, actor.userId(), clock.now()));
        audit.record(actor, "MISMATCH", "TURNOVER", turnover.getTurnoverId(),
                "Scanned %s against slot %s on %s, which holds %s. Issuance stays locked."
                        .formatted(scannedId, turnover.getSlotId(), turnover.getMachineId(),
                                turnover.getOldAssetId() == null ? "nothing"
                                        : turnover.getOldAssetId()));
    }
}
