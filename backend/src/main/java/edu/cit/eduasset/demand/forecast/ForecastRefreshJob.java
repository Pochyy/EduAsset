package edu.cit.eduasset.demand.forecast;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Nightly forecast refresh. Runs at 01:30 campus time, outside lab hours, so the morning
 * dashboards open on fresh burn rates without anyone pressing Recalculate.
 *
 * <p>Excluded from the test profile so integration tests control when a recompute happens.
 */
@Component
@Profile("!test")
class ForecastRefreshJob {

    private static final Logger log = LoggerFactory.getLogger(ForecastRefreshJob.class);

    private final ForecastService service;

    ForecastRefreshJob(ForecastService service) {
        this.service = service;
    }

    @Scheduled(cron = "0 30 1 * * *", zone = "${eduasset.zone:Asia/Manila}")
    void refresh() {
        try {
            int n = service.recalculateAsSystem().size();
            log.info("Nightly forecast refresh completed for {} items.", n);
        } catch (Exception ex) {
            // A failed refresh must not kill the scheduler; the next run retries.
            log.error("Nightly forecast refresh failed", ex);
        }
    }
}
