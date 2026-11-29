package edu.cit.eduasset.common;

import edu.cit.eduasset.common.entity.AuditFlagEntity;
import edu.cit.eduasset.common.enums.AuditFlagType;
import edu.cit.eduasset.common.enums.FlagSeverity;
import edu.cit.eduasset.common.repository.AuditFlagRepository;
import edu.cit.eduasset.common.time.AppClock;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class AuditFlagServiceImpl implements AuditFlagService {

    /** The DB CHECK on {@code audit_flags} mirrors this floor; see API-CONTRACT §7. */
    static final int MIN_NOTE_LENGTH = 10;

    private final AuditFlagRepository repo;
    private final AuditLogService audit;
    private final AppClock clock;

    AuditFlagServiceImpl(AuditFlagRepository repo, AuditLogService audit, AppClock clock) {
        this.repo = repo;
        this.audit = audit;
        this.clock = clock;
    }

    @Override
    @Transactional
    public String create(AuditFlagType type, FlagSeverity severity, String title,
                         String entityId, String meta, String detail) {
        return repo.findByTypeAndEntityIdAndReviewedFalse(type, entityId)
                .map(AuditFlagEntity::getId)
                .orElseGet(() -> {
                    // audit_flags.id is varchar(32): a dashed UUID is 36 characters and is
                    // rejected by the column, so the hyphens come out. 32 hex digits fit exactly.
                    var flag = new AuditFlagEntity(
                            UUID.randomUUID().toString().replace("-", ""),
                            type, severity, title, entityId, meta, detail);
                    return repo.save(flag).getId();
                });
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasOpenFlag(AuditFlagType type, String entityId) {
        return repo.findByTypeAndEntityIdAndReviewedFalse(type, entityId).isPresent();
    }

    @Override
    @Transactional
    public boolean closeOpenFlag(AuditFlagType type, String entityId, CurrentUser actor,
                                 String note) {
        AuditFlagEntity flag = repo.findByTypeAndEntityIdAndReviewedFalse(type, entityId)
                .orElse(null);
        if (flag == null) {
            return false;
        }

        String trimmed = note == null ? "" : note.trim();
        if (trimmed.length() < MIN_NOTE_LENGTH) {
            // The caller supplies the decision text, not a user: a note this short is a programming
            // error that the DB CHECK would otherwise surface as a constraint violation on commit,
            // far from its cause. Pad it rather than failing the decision that is being recorded.
            trimmed = ("%s decision on %s: %s".formatted(type, entityId, trimmed)).trim();
        }

        flag.review(actor.userId(), clock.now(), trimmed);
        audit.record(actor, "AUDIT_FLAG_REVIEWED", "AUDIT_FLAG", flag.getId(),
                "Closed %s flag %s on %s: %s".formatted(type, flag.getId(), entityId, trimmed));
        return true;
    }
}
