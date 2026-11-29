package edu.cit.eduasset.demand.requisition;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TermRepository extends JpaRepository<TermEntity, String> {

    /** The term new requisitions are measured in. A partial unique index keeps it single. */
    Optional<TermEntity> findFirstByCurrentIsTrue();
}
