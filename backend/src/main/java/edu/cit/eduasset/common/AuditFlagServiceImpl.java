package edu.cit.eduasset.common;

import edu.cit.eduasset.common.entity.AuditFlagEntity;
import edu.cit.eduasset.common.enums.AuditFlagType;
import edu.cit.eduasset.common.enums.FlagSeverity;
import edu.cit.eduasset.common.repository.AuditFlagRepository;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class AuditFlagServiceImpl implements AuditFlagService {

    private final AuditFlagRepository repo;

    AuditFlagServiceImpl(AuditFlagRepository repo) {
        this.repo = repo;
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
}
