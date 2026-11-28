package edu.cit.eduasset.common.repository;

import edu.cit.eduasset.common.entity.AuditFlagEntity;
import edu.cit.eduasset.common.enums.AuditFlagType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AuditFlagRepository extends JpaRepository<AuditFlagEntity, String> {
    Optional<AuditFlagEntity> findByTypeAndEntityIdAndReviewedFalse(AuditFlagType type, String entityId);
}
