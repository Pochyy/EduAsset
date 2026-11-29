package edu.cit.eduasset.common.repository;

import edu.cit.eduasset.common.entity.AuditFlagEntity;
import edu.cit.eduasset.common.enums.AuditFlagType;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AuditFlagRepository extends JpaRepository<AuditFlagEntity, String> {

    Optional<AuditFlagEntity> findByTypeAndEntityIdAndReviewedFalse(AuditFlagType type, String entityId);

    /**
     * The audit queue page (API-CONTRACT §7). One query for all four combinations of the two
     * optional filters, so a tab's rows and its count always come from the same predicate. A null
     * parameter means "no filter on this".
     */
    @Query("""
            SELECT f FROM AuditFlagEntity f
            WHERE (:type IS NULL OR f.type = :type)
              AND (:reviewed IS NULL OR f.reviewed = :reviewed)
            """)
    Page<AuditFlagEntity> findPage(@Param("type") AuditFlagType type,
                                   @Param("reviewed") Boolean reviewed,
                                   Pageable pageable);
}
