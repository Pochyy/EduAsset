package edu.cit.eduasset.demand.requisition;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/** The academic term the pro-rated variance is measured within ({@code terms}, V1 / FR-1.10). */
@Entity
@Table(name = "terms")
public class TermEntity {

    @Id
    @Column(name = "term_id", nullable = false, updatable = false)
    private String termId;

    @Column(name = "label", nullable = false)
    private String label;

    @Column(name = "starts_on", nullable = false)
    private LocalDate startsOn;

    @Column(name = "weeks_in_term", nullable = false)
    private int weeksInTerm;

    @Column(name = "weeks_elapsed_override")
    private Integer weeksElapsedOverride;

    @Column(name = "is_current", nullable = false)
    private boolean current;

    protected TermEntity() {
        // JPA
    }

    public String getTermId() { return termId; }
    public String getLabel() { return label; }
    public int getWeeksInTerm() { return weeksInTerm; }
    public LocalDate getStartsOn() { return startsOn; }
    public boolean isCurrent() { return current; }

    /**
     * Whole weeks completed since the term began, capped at the term's length — week 17 of a
     * 16-week term would otherwise pro-rate past the full baseline and read as under-consumption.
     *
     * <p>{@code weeks_elapsed_override} wins when set: the seed and the demo need a term fixed at
     * week 10 of 16 regardless of today's date, which is what the figures in
     * docs/REVISION-2-DELTA.md are computed against.
     */
    public int weeksElapsed(LocalDate today) {
        if (weeksElapsedOverride != null) {
            return Math.min(weeksElapsedOverride, weeksInTerm);
        }
        long weeks = ChronoUnit.WEEKS.between(startsOn, today);
        if (weeks < 0) {
            return 0;
        }
        return (int) Math.min(weeks, weeksInTerm);
    }
}
