package edu.cit.eduasset.demand.forecast;

import edu.cit.eduasset.common.enums.ForecastBasis;
import edu.cit.eduasset.common.enums.ForecastStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.OffsetDateTime;

/**
 * Latest computed forecast per item, refreshed by recalculate and the nightly job.
 * {@code basis} is stored as the contract's wire token ({@code 14_DAY}, ...), so it is a plain
 * String column converted through {@link ForecastBasis#token()} instead of an enum mapping.
 */
@Entity
@Table(name = "item_forecasts")
class ItemForecastEntity {

    @Id
    @Column(name = "item_id")
    private String itemId;

    @Column(nullable = false)
    private int stock;

    @Column(name = "br_window", nullable = false)
    private BigDecimal brWindow;

    @Column(name = "br_season", nullable = false)
    private BigDecimal brSeason;

    @Column(name = "burn_rate", nullable = false)
    private BigDecimal burnRate;

    @Column(name = "window_days", nullable = false)
    private int windowDays;

    @Column(nullable = false)
    private String basis;

    @Column(name = "days_to_depletion")
    private BigDecimal daysToDepletion;

    @Column(name = "trigger_days", nullable = false)
    private int triggerDays;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ForecastStatus status;

    @Column(name = "projected_demand", nullable = false)
    private int projectedDemand;

    @Column(name = "computed_at", nullable = false)
    private OffsetDateTime computedAt;

    protected ItemForecastEntity() {}

    ItemForecastEntity(String itemId) {
        this.itemId = itemId;
    }

    void apply(ForecastOutcome o, OffsetDateTime at) {
        this.stock = o.stock();
        this.brWindow = o.brWindow();
        this.brSeason = o.brSeason();
        this.burnRate = o.burnRate();
        this.windowDays = o.windowDays();
        this.basis = o.basis().token();
        this.daysToDepletion = o.daysToDepletion();
        this.triggerDays = o.triggerDays();
        this.status = o.status();
        this.projectedDemand = o.projectedDemand();
        this.computedAt = at;
    }

    String getItemId() { return itemId; }
    ForecastStatus getStatus() { return status; }

    ForecastOutcome toOutcome() {
        return new ForecastOutcome(stock, brWindow, brSeason, burnRate, windowDays,
                ForecastBasis.fromToken(basis), daysToDepletion, triggerDays, status, projectedDemand);
    }
}
