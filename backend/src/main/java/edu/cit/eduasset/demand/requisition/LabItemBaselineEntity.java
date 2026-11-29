package edu.cit.eduasset.demand.requisition;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Objects;

/**
 * One lab's consumption baseline for one item in one term ({@code lab_item_baselines}, V2) — the
 * source of H_base and of the consumption-to-date the variance is measured against.
 *
 * <p>The requisition flow only reads this row. {@code currentTermVolume} is advanced by actual
 * consumption (turnover release, lot issue), so raising a request that is then locked or rejected
 * never moves a lab's baseline.
 */
@Entity
@Table(name = "lab_item_baselines")
@IdClass(LabItemBaselineEntity.Key.class)
public class LabItemBaselineEntity {

    @Id
    @Column(name = "lab_id", nullable = false, updatable = false)
    private String labId;

    @Id
    @Column(name = "item_id", nullable = false, updatable = false)
    private String itemId;

    @Id
    @Column(name = "term_id", nullable = false, updatable = false)
    private String termId;

    @Column(name = "baseline_volume", nullable = false)
    private BigDecimal baselineVolume;

    @Column(name = "current_term_volume", nullable = false)
    private BigDecimal currentTermVolume;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected LabItemBaselineEntity() {
        // JPA
    }

    public String getLabId() { return labId; }
    public String getItemId() { return itemId; }
    public String getTermId() { return termId; }
    public BigDecimal getBaselineVolume() { return baselineVolume; }
    public BigDecimal getCurrentTermVolume() { return currentTermVolume; }
    public OffsetDateTime getUpdatedAt() { return updatedAt; }

    /** Composite key: a lab's baseline for an item is per term. */
    public static class Key implements Serializable {

        private String labId;
        private String itemId;
        private String termId;

        public Key() {
        }

        public Key(String labId, String itemId, String termId) {
            this.labId = labId;
            this.itemId = itemId;
            this.termId = termId;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Key other)) return false;
            return Objects.equals(labId, other.labId)
                    && Objects.equals(itemId, other.itemId)
                    && Objects.equals(termId, other.termId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(labId, itemId, termId);
        }
    }
}
