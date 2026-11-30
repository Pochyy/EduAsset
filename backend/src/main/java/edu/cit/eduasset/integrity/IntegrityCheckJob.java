package edu.cit.eduasset.integrity;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Nightly integrity checks (FR-3.25, FR-3.27). Runs at 02:00 campus time, after
 * {@code ForecastRefreshJob} at 01:30 and well outside lab hours, so the custodian's Audit Queue
 * is current when they open it in the morning.
 *
 * <p>Excluded from the test profile, like {@code ForecastRefreshJob}, so integration tests call
 * {@link IntegrityCheckService} directly and control when a check runs.
 *
 * <p>The two checks are called separately and caught separately. They are independent findings
 * about independent data, and a dormancy sweep that succeeded must not be thrown away because the
 * replacement-rate aggregate failed. A failure is logged and the next night retries — the
 * scheduler must survive it, because a dead scheduler silently stops every check.
 */
@Component
@Profile("!test")
class IntegrityCheckJob {

    private static final Logger log = LoggerFactory.getLogger(IntegrityCheckJob.class);

    private final IntegrityCheckService checks;

    IntegrityCheckJob(IntegrityCheckService checks) {
        this.checks = checks;
    }

    @Scheduled(cron = "0 0 2 * * *", zone = "${eduasset.zone:Asia/Manila}")
    void run() {
        try {
            int dormant = checks.flagDormantUnits();
            log.info("Nightly dormancy check raised {} new flag(s).", dormant);
        } catch (Exception ex) {
            log.error("Nightly dormancy check failed", ex);
        }

        try {
            int rates = checks.flagLocationRateOutliers();
            log.info("Nightly location-rate check raised {} new flag(s).", rates);
        } catch (Exception ex) {
            log.error("Nightly location-rate check failed", ex);
        }
    }
}
