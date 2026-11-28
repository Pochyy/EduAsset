package edu.cit.eduasset.common.time;

import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * One clock for the whole backend so timestamps carry the campus offset (+08:00, API-CONTRACT §1)
 * and tests can fix "now" by injecting a specific Clock.
 */
@Component
public class AppClock {

    private final Clock clock;

    @Autowired
    public AppClock(@Value("${eduasset.zone:Asia/Manila}") String zone) {
        this(Clock.system(ZoneId.of(zone)));
    }

    /** Test constructor: inject a fixed or test Clock. */
    public AppClock(Clock clock) {
        this.clock = clock;
    }

    public OffsetDateTime now() {
        return OffsetDateTime.now(clock);
    }

    public LocalDate today() {
        return LocalDate.now(clock);
    }

    public ZoneId zone() {
        return clock.getZone();
    }
}
