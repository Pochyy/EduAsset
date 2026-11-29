package edu.cit.eduasset.demand.requisition;

import edu.cit.eduasset.common.enums.RequisitionStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RequisitionRepository extends JpaRepository<RequisitionEntity, String> {

    /**
     * One query for all four combinations of the two optional filters, so the page's total and its
     * rows always come from the same predicate. A null parameter means "no filter on this".
     */
    @Query("""
            SELECT r FROM RequisitionEntity r
            WHERE (:labId IS NULL OR r.labId = :labId)
              AND (:status IS NULL OR r.status = :status)
            """)
    Page<RequisitionEntity> findPage(@Param("labId") String labId,
                                     @Param("status") RequisitionStatus status,
                                     Pageable pageable);

    /**
     * The FR-1.16 term report in one pass: the requisitions of a term that needed a Custodian
     * decision, counted by the status they now hold. Flagged = the bands that lock
     * ({@code ABNORMAL}, {@code NO_BASELINE}); the three decision counts therefore sum to it.
     */
    @Query("""
            SELECT new edu.cit.eduasset.demand.requisition.TermReportDto(
              count(r),
              coalesce(sum(CASE WHEN r.status = edu.cit.eduasset.common.enums.RequisitionStatus.APPROVED THEN 1L ELSE 0L END), 0L),
              coalesce(sum(CASE WHEN r.status = edu.cit.eduasset.common.enums.RequisitionStatus.REJECTED THEN 1L ELSE 0L END), 0L),
              coalesce(sum(CASE WHEN r.status = edu.cit.eduasset.common.enums.RequisitionStatus.LOCKED THEN 1L ELSE 0L END), 0L))
            FROM RequisitionEntity r
            WHERE r.termId = :termId
              AND r.band IN (edu.cit.eduasset.common.enums.VarianceBand.ABNORMAL,
                             edu.cit.eduasset.common.enums.VarianceBand.NO_BASELINE)
            """)
    TermReportDto termReport(@Param("termId") String termId);

    /**
     * The highest {@code RQ-} sequence already allocated, decided rows included, so a number is
     * never reused. Returns null when none exists yet.
     */
    @Query(value = """
            SELECT max(CAST(substring(requisition_id, 4) AS integer))
            FROM requisitions
            WHERE requisition_id ~ '^RQ-[0-9]+$'
            """, nativeQuery = true)
    Integer highestSequence();
}
