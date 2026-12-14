package edu.cit.eduasset.demand.policy;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.OffsetDateTime;

/** Single-row policy table (API-CONTRACT §5 {@code /settings/policy}); the row always has id 1. */
@Entity
@Table(name = "policy_settings")
public class PolicyEntity {

    static final short SINGLETON_ID = 1;

    @Id
    private Short id;

    @Column(name = "variance_normal_pct", nullable = false)
    private BigDecimal varianceNormalPct;

    @Column(name = "variance_lock_pct", nullable = false)
    private BigDecimal varianceLockPct;

    @Column(name = "forecast_window_days", nullable = false)
    private int forecastWindowDays;

    @Column(name = "low_volume_window_days", nullable = false)
    private int lowVolumeWindowDays;

    @Column(name = "low_volume_issue_threshold", nullable = false)
    private int lowVolumeIssueThreshold;

    @Column(name = "ber_threshold_pct", nullable = false)
    private BigDecimal berThresholdPct;

    @Column(name = "dormant_days", nullable = false)
    private int dormantDays;

    @Column(name = "lot_unit_cost_cutoff", nullable = false)
    private BigDecimal lotUnitCostCutoff;

    @Column(name = "ai_monthly_cap", nullable = false)
    private BigDecimal aiMonthlyCap;

    @Column(name = "updated_by")
    private String updatedBy;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    public BigDecimal getVarianceNormalPct() { return varianceNormalPct; }
    public BigDecimal getVarianceLockPct() { return varianceLockPct; }
    public int getForecastWindowDays() { return forecastWindowDays; }
    public int getLowVolumeWindowDays() { return lowVolumeWindowDays; }
    public int getLowVolumeIssueThreshold() { return lowVolumeIssueThreshold; }
    public BigDecimal getBerThresholdPct() { return berThresholdPct; }
    public int getDormantDays() { return dormantDays; }
    public BigDecimal getLotUnitCostCutoff() { return lotUnitCostCutoff; }
    public BigDecimal getAiMonthlyCap() { return aiMonthlyCap; }

    void apply(PolicyDto d, String actorId, OffsetDateTime at) {
        this.varianceNormalPct = d.varianceNormalPct();
        this.varianceLockPct = d.varianceLockPct();
        this.forecastWindowDays = d.forecastWindowDays();
        this.lowVolumeWindowDays = d.lowVolumeWindowDays();
        this.lowVolumeIssueThreshold = d.lowVolumeIssueThreshold();
        this.berThresholdPct = d.berThresholdPct();
        this.dormantDays = d.dormantDays();
        this.lotUnitCostCutoff = d.lotUnitCostCutoff();
        if (d.aiMonthlyCap() != null) {
            this.aiMonthlyCap = d.aiMonthlyCap();
        }
        this.updatedBy = actorId;
        this.updatedAt = at;
    }

    PolicyDto toDto() {
        return new PolicyDto(varianceNormalPct, varianceLockPct, forecastWindowDays,
                lowVolumeWindowDays, lowVolumeIssueThreshold, berThresholdPct, dormantDays,
                lotUnitCostCutoff, aiMonthlyCap);
    }
}
