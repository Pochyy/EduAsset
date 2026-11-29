package edu.cit.eduasset.demand.requisition;

import edu.cit.eduasset.common.enums.PurchaseRequisitionStatus;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface PurchaseRequisitionRepository extends JpaRepository<PurchaseRequisitionEntity, String> {

    /**
     * The one open (DRAFTED or PRINTED) PR for an item, if any. The partial unique index
     * {@code ux_pr_open_item} guarantees there is at most one, so this cannot be ambiguous.
     */
    Optional<PurchaseRequisitionEntity> findByItemIdAndStatusNot(
            String itemId, PurchaseRequisitionStatus status);

    List<PurchaseRequisitionEntity> findByItemIdOrderByCreatedAtDesc(String itemId);

    /** Every open requisition, for filling {@code purchaseRequisitionId} on the forecast rows. */
    List<PurchaseRequisitionEntity> findByStatusNot(PurchaseRequisitionStatus status);

    /**
     * The highest sequence number already used in the given {@code PR-<year>-} prefix, or null when
     * the year is unused. Counts superseded rows too, so a number is never reused.
     */
    @Query(value = """
            SELECT max(cast(substring(pr_number from '[0-9]+$') as integer))
              FROM purchase_requisitions
             WHERE pr_number LIKE :prefix || '%'
            """, nativeQuery = true)
    Integer highestSequence(@Param("prefix") String prefix);
}
