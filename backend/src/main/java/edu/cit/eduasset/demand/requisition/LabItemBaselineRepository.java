package edu.cit.eduasset.demand.requisition;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LabItemBaselineRepository
        extends JpaRepository<LabItemBaselineEntity, LabItemBaselineEntity.Key> {

    Optional<LabItemBaselineEntity> findByLabIdAndItemIdAndTermId(String labId, String itemId,
                                                                  String termId);
}
