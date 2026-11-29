package edu.cit.eduasset.demand;

import edu.cit.eduasset.common.enums.ItemCategory;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;

@Entity
@Table(name = "items")
public class ItemEntity {

    @Id
    @Column(name = "item_id")
    private String itemId;

    @Column(nullable = false)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ItemCategory category;

    @Column(nullable = false)
    private String unit;

    @Column(name = "lead_time_days", nullable = false)
    private int leadTimeDays;

    @Column(name = "safety_buffer_days", nullable = false)
    private int safetyBufferDays;

    @Column(name = "require_one_to_one", nullable = false)
    private boolean requireOneToOne;

    @Column(name = "forecast_stock", nullable = false)
    private int forecastStock;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    public String getItemId() { return itemId; }
    public String getName() { return name; }
    public ItemCategory getCategory() { return category; }
    public String getUnit() { return unit; }
    public int getLeadTimeDays() { return leadTimeDays; }
    public int getSafetyBufferDays() { return safetyBufferDays; }
    public boolean isRequireOneToOne() { return requireOneToOne; }
    public int getForecastStock() { return forecastStock; }

    public void setLeadTimeDays(int v) { this.leadTimeDays = v; }
    public void setSafetyBufferDays(int v) { this.safetyBufferDays = v; }
    public void setForecastStock(int v) { this.forecastStock = v; }
    public void setUpdatedAt(OffsetDateTime v) { this.updatedAt = v; }
}
