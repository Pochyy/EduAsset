package edu.cit.eduasset.turnover;

import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface TurnoverRepository extends JpaRepository<TurnoverEntity, String> {

    /**
     * A page of turnovers, newest first, optionally narrowed to one status and to one lab.
     *
     * <p>Native because the lab is not on the row: {@code turnovers} carries only a {@code
     * location} string, so the authoritative lab is the one on the machine's {@code units} row,
     * which this module reads but never maps as an entity (that is Dev A's table). The casts are
     * needed because Postgres cannot infer the type of a bare parameter in {@code ? IS NULL}.
     *
     * @param status a {@code TurnoverStatus} token, or null for every status
     * @param labId  the lab to restrict to, or null to span every lab (central users)
     */
    @Query(value = """
            SELECT t.* FROM turnovers t
             WHERE (CAST(:status AS text) IS NULL OR t.status = CAST(:status AS text))
               AND (CAST(:labId AS text) IS NULL
                    OR t.machine_id IN (SELECT u.asset_id FROM units u
                                         WHERE u.lab_id = CAST(:labId AS text)))
             ORDER BY t.requested_at DESC, t.turnover_id DESC
            """,
            countQuery = """
            SELECT count(*) FROM turnovers t
             WHERE (CAST(:status AS text) IS NULL OR t.status = CAST(:status AS text))
               AND (CAST(:labId AS text) IS NULL
                    OR t.machine_id IN (SELECT u.asset_id FROM units u
                                         WHERE u.lab_id = CAST(:labId AS text)))
            """,
            nativeQuery = true)
    Page<TurnoverEntity> search(@Param("status") String status, @Param("labId") String labId,
                                Pageable pageable);

    /**
     * The open turnover on a slot, if any. {@code ux_turnovers_open_slot} allows only one, so a
     * second request against the same slot is a conflict rather than a queue.
     */
    @Query("SELECT t FROM TurnoverEntity t WHERE t.slotId = :slotId AND t.status <> 'RELEASED'")
    Optional<TurnoverEntity> findOpenBySlot(@Param("slotId") String slotId);

    /**
     * The highest {@code TO-###} sequence issued so far, released rows included, so a number is
     * never reused.
     */
    @Query(value = "SELECT max(CAST(substring(turnover_id FROM 4) AS integer)) FROM turnovers"
            + " WHERE turnover_id ~ '^TO-[0-9]+$'", nativeQuery = true)
    Integer highestSequence();
}
