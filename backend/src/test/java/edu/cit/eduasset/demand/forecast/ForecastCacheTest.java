package edu.cit.eduasset.demand.forecast;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The NFR-P1 forecast read cache: reuse, invalidation, and switching it off. */
class ForecastCacheTest {

    private final AtomicInteger computations = new AtomicInteger();

    private List<ForecastDto> compute() {
        computations.incrementAndGet();
        return List.of();
    }

    @Test
    @DisplayName("reads within the window share one computation")
    void reuses() {
        ForecastCache cache = new ForecastCache(60);
        cache.get(this::compute);
        cache.get(this::compute);
        cache.get(this::compute);
        assertThat(computations.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("a change to a forecast input forces the next read to recompute")
    void invalidates() {
        ForecastCache cache = new ForecastCache(60);
        cache.get(this::compute);
        cache.invalidate();
        cache.get(this::compute);
        assertThat(computations.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("cache-seconds 0 turns it off: every read computes")
    void off() {
        ForecastCache cache = new ForecastCache(0);
        cache.get(this::compute);
        cache.get(this::compute);
        assertThat(computations.get()).isEqualTo(2);
    }
}
