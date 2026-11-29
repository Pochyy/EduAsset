package edu.cit.eduasset.common;

import edu.cit.eduasset.common.entity.AuditLogEntity;
import edu.cit.eduasset.common.repository.AuditLogRepository;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
class AuditLogServiceImpl implements AuditLogService {

    private final AuditLogRepository repo;

    AuditLogServiceImpl(AuditLogRepository repo) {
        this.repo = repo;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void record(CurrentUser actor, String action, String entityType, String entityId, String detail) {
        repo.save(new AuditLogEntity(
                UUID.randomUUID().toString(),
                OffsetDateTime.now(),
                actor.userId(),
                actor.name(),
                actor.account(),
                action,
                entityType,
                entityId,
                detail));
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void recordSystem(String action, String entityType, String entityId, String detail) {
        repo.save(new AuditLogEntity(
                UUID.randomUUID().toString(),
                OffsetDateTime.now(),
                "system",
                "System",
                "system@eduasset.local",
                action,
                entityType,
                entityId,
                detail));
    }
}
