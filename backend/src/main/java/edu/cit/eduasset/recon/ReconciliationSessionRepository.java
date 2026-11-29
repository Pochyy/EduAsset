package edu.cit.eduasset.recon;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ReconciliationSessionRepository
        extends JpaRepository<ReconciliationSessionEntity, String> {

    /**
     * Allocates the next {@code RS-###}, continuing whatever numbering is already in the table.
     * The cast skips the prefix and reads the digits, so the sequence survives a seed that starts
     * part-way up. Same approach as {@code TurnoverService}'s {@code TO-###}.
     */
    @Query(value = """
            SELECT max(cast(substring(session_id from 'RS-([0-9]+)$') AS integer))
              FROM reconciliation_sessions
            """, nativeQuery = true)
    Integer highestSequence();

    Page<ReconciliationSessionEntity> findAllByOrderByCreatedAtDescSessionIdDesc(Pageable pageable);
}
