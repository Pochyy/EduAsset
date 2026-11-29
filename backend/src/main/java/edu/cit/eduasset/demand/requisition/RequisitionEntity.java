package edu.cit.eduasset.demand.requisition;

import edu.cit.eduasset.common.enums.RequisitionStatus;
import edu.cit.eduasset.common.enums.VarianceBand;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.OffsetDateTime;

/**
 * A lab's consumable requisition and the variance computed for it (API-CONTRACT §5,
 * {@code requisitions} in V1).
 *
 * <p>The computed columns are written once, at submission, and never recomputed: SDD §5.1 stores
 * the values at decision time so a Custodian deciding a locked request days later reads the
 * figures the lab saw, not figures that have drifted with later consumption or a policy edit.
 */
@Entity
@Table(name = "requisitions")
public class RequisitionEntity {

    @Id
    @Column(name = "requisition_id", nullable = false, updatable = false)
    private String requisitionId;

    @Column(name = "lab_id", nullable = false, updatable = false)
    private String labId;

    @Column(name = "item_id", nullable = false, updatable = false)
    private String itemId;

    @Column(name = "term_id", updatable = false)
    private String termId;

    @Column(name = "quantity", nullable = false, updatable = false)
    private int quantity;

    @Column(name = "unit", nullable = false, updatable = false)
    private String unit;

    @Column(name = "baseline_volume", nullable = false, updatable = false)
    private BigDecimal baselineVolume;

    @Column(name = "expected_volume", updatable = false)
    private BigDecimal expectedVolume;

    @Column(name = "current_term_volume", nullable = false, updatable = false)
    private BigDecimal currentTermVolume;

    @Column(name = "variance_percent", updatable = false)
    private BigDecimal variancePercent;

    @Enumerated(EnumType.STRING)
    @Column(name = "band", nullable = false, updatable = false)
    private VarianceBand band;

    @Column(name = "weeks_elapsed", nullable = false, updatable = false)
    private int weeksElapsed;

    @Column(name = "weeks_in_term", nullable = false, updatable = false)
    private int weeksInTerm;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private RequisitionStatus status;

    @Column(name = "justification", updatable = false)
    private String justification;

    @Column(name = "requested_by", updatable = false)
    private String requestedBy;

    @Column(name = "requested_at", nullable = false, updatable = false)
    private OffsetDateTime requestedAt;

    @Column(name = "decided_by")
    private String decidedBy;

    @Column(name = "decided_at")
    private OffsetDateTime decidedAt;

    @Column(name = "decision_reason")
    private String decisionReason;

    /**
     * Optimistic lock. Two custodians opening the same locked requisition and deciding it at once
     * would otherwise both write a decision; the second write fails and is retried or reported.
     */
    @Version
    @Column(name = "version", nullable = false)
    private int version;

    protected RequisitionEntity() {
        // JPA
    }

    RequisitionEntity(String requisitionId, String labId, String itemId, String termId,
                      int quantity, String unit, BigDecimal baselineVolume, VarianceOutcome variance,
                      int weeksElapsed, int weeksInTerm, RequisitionStatus status,
                      String justification, String requestedBy, OffsetDateTime requestedAt) {
        this.requisitionId = requisitionId;
        this.labId = labId;
        this.itemId = itemId;
        this.termId = termId;
        this.quantity = quantity;
        this.unit = unit;
        this.baselineVolume = baselineVolume;
        this.expectedVolume = variance.expectedVolume();
        this.currentTermVolume = variance.currentTermVolume();
        this.variancePercent = variance.variancePercent();
        this.band = variance.band();
        this.weeksElapsed = weeksElapsed;
        this.weeksInTerm = weeksInTerm;
        this.status = status;
        this.justification = justification;
        this.requestedBy = requestedBy;
        this.requestedAt = requestedAt;
    }

    /** Records the Custodian's decision. Status and reason are the only mutable fields. */
    void decide(RequisitionStatus decision, String actorId, OffsetDateTime at, String reason) {
        this.status = decision;
        this.decidedBy = actorId;
        this.decidedAt = at;
        this.decisionReason = reason;
    }

    public String getRequisitionId() { return requisitionId; }
    public String getLabId() { return labId; }
    public String getItemId() { return itemId; }
    public String getTermId() { return termId; }
    public int getQuantity() { return quantity; }
    public String getUnit() { return unit; }
    public BigDecimal getBaselineVolume() { return baselineVolume; }
    public BigDecimal getExpectedVolume() { return expectedVolume; }
    public BigDecimal getCurrentTermVolume() { return currentTermVolume; }
    public BigDecimal getVariancePercent() { return variancePercent; }
    public VarianceBand getBand() { return band; }
    public int getWeeksElapsed() { return weeksElapsed; }
    public int getWeeksInTerm() { return weeksInTerm; }
    public RequisitionStatus getStatus() { return status; }
    public String getJustification() { return justification; }
    public String getRequestedBy() { return requestedBy; }
    public OffsetDateTime getRequestedAt() { return requestedAt; }
    public String getDecidedBy() { return decidedBy; }
    public OffsetDateTime getDecidedAt() { return decidedAt; }
    public String getDecisionReason() { return decisionReason; }
}
