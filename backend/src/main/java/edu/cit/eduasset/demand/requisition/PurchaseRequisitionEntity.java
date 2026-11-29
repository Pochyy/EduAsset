package edu.cit.eduasset.demand.requisition;

import edu.cit.eduasset.common.enums.ForecastBasis;
import edu.cit.eduasset.common.enums.PurchaseRequisitionStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.OffsetDateTime;

/**
 * A drafted Purchase Requisition: the frozen forecast snapshot that justified the order
 * (API-CONTRACT §5, table {@code purchase_requisitions} in V1).
 *
 * <p>The numbers are copied in at draft time and never recomputed. A PR is a procurement document
 * that goes through the CIT purchasing route, so it has to keep showing the burn rate it was
 * raised on even after the forecast has moved on.
 *
 * <p>{@code basis} is stored as the contract's wire token, matching {@code item_forecasts}.
 */
@Entity
@Table(name = "purchase_requisitions")
class PurchaseRequisitionEntity {

    @Id
    @Column(name = "pr_number")
    private String prNumber;

    @Column(name = "item_id", nullable = false)
    private String itemId;

    @Column(name = "requesting_unit", nullable = false)
    private String requestingUnit;

    @Column(name = "current_stock", nullable = false)
    private int currentStock;

    @Column(name = "br_window", nullable = false)
    private BigDecimal brWindow;

    @Column(name = "br_season", nullable = false)
    private BigDecimal brSeason;

    @Column(name = "burn_rate", nullable = false)
    private BigDecimal burnRate;

    @Column(nullable = false)
    private String basis;

    @Column(name = "days_to_depletion")
    private BigDecimal daysToDepletion;

    @Column(name = "trigger_days", nullable = false)
    private int triggerDays;

    @Column(name = "projected_demand", nullable = false)
    private int projectedDemand;

    @Column(name = "requested_quantity", nullable = false)
    private int requestedQuantity;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PurchaseRequisitionStatus status;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    protected PurchaseRequisitionEntity() {}

    PurchaseRequisitionEntity(String prNumber, PrSnapshot snapshot, String requestingUnit,
                              int requestedQuantity, OffsetDateTime createdAt) {
        this.prNumber = prNumber;
        this.itemId = snapshot.itemId();
        this.requestingUnit = requestingUnit;
        this.currentStock = snapshot.stock();
        this.brWindow = snapshot.brWindow();
        this.brSeason = snapshot.brSeason();
        this.burnRate = snapshot.burnRate();
        this.basis = snapshot.basis().token();
        this.daysToDepletion = snapshot.daysToDepletion();
        this.triggerDays = snapshot.triggerDays();
        this.projectedDemand = snapshot.projectedDemand();
        this.requestedQuantity = requestedQuantity;
        this.status = PurchaseRequisitionStatus.DRAFTED;
        this.createdAt = createdAt;
    }

    String getPrNumber() { return prNumber; }
    String getItemId() { return itemId; }
    String getRequestingUnit() { return requestingUnit; }
    int getCurrentStock() { return currentStock; }
    BigDecimal getBrWindow() { return brWindow; }
    BigDecimal getBrSeason() { return brSeason; }
    BigDecimal getBurnRate() { return burnRate; }
    ForecastBasis getBasis() { return ForecastBasis.fromToken(basis); }
    BigDecimal getDaysToDepletion() { return daysToDepletion; }
    int getTriggerDays() { return triggerDays; }
    int getProjectedDemand() { return projectedDemand; }
    int getRequestedQuantity() { return requestedQuantity; }
    PurchaseRequisitionStatus getStatus() { return status; }
    OffsetDateTime getCreatedAt() { return createdAt; }

    void supersede() {
        this.status = PurchaseRequisitionStatus.SUPERSEDED;
    }

    void markPrinted() {
        if (this.status == PurchaseRequisitionStatus.DRAFTED) {
            this.status = PurchaseRequisitionStatus.PRINTED;
        }
    }
}
