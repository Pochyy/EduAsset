package edu.cit.eduasset.demand.forecast;

/**
 * Everything {@link ForecastCalculator} needs, already gathered from the database.
 * Kept free of JPA types so the calculation is unit-testable on its own.
 *
 * <p>Both window counts are supplied because the window length {@code w} is chosen by the
 * calculator from {@code issuesShortWindow}, so the caller cannot know in advance which it needs.
 *
 * @param stock             on-hand count (IN_STOCK units + lot qty_on_hand)
 * @param issuesShortWindow issues in the last {@code forecastWindowDays} days
 * @param issuesLongWindow  issues in the last {@code lowVolumeWindowDays} days
 * @param seasonalIssues    last-term issues in the same weeks, over a triggerDays-wide window
 * @param leadTimeDays      item lead time (14-21)
 * @param safetyBufferDays  item safety buffer (0-30)
 */
record ForecastInputs(
        int stock,
        int issuesShortWindow,
        int issuesLongWindow,
        int seasonalIssues,
        int leadTimeDays,
        int safetyBufferDays,
        int forecastWindowDays,
        int lowVolumeWindowDays,
        int lowVolumeIssueThreshold) {

    static final class Builder {
        private int stock;
        private int issuesShortWindow;
        private int issuesLongWindow;
        private int seasonalIssues;
        private int leadTimeDays;
        private int safetyBufferDays;
        private int forecastWindowDays;
        private int lowVolumeWindowDays;
        private int lowVolumeIssueThreshold;

        Builder stock(int v) { this.stock = v; return this; }
        Builder issuesShortWindow(int v) { this.issuesShortWindow = v; return this; }
        Builder issuesLongWindow(int v) { this.issuesLongWindow = v; return this; }
        Builder seasonalIssues(int v) { this.seasonalIssues = v; return this; }
        Builder leadTimeDays(int v) { this.leadTimeDays = v; return this; }
        Builder safetyBufferDays(int v) { this.safetyBufferDays = v; return this; }
        Builder forecastWindowDays(int v) { this.forecastWindowDays = v; return this; }
        Builder lowVolumeWindowDays(int v) { this.lowVolumeWindowDays = v; return this; }
        Builder lowVolumeIssueThreshold(int v) { this.lowVolumeIssueThreshold = v; return this; }

        ForecastInputs build() {
            return new ForecastInputs(stock, issuesShortWindow, issuesLongWindow, seasonalIssues,
                    leadTimeDays, safetyBufferDays, forecastWindowDays, lowVolumeWindowDays,
                    lowVolumeIssueThreshold);
        }
    }
}
