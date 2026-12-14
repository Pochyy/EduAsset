package edu.cit.eduasset.demand.forecast;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * A short-lived cache of the computed forecast rows, for NFR-P1 (≤ 2 s for 95% of requests).
 *
 * <p>Before, every {@code GET /reorder-alerts} and {@code GET /items/{id}/forecast} recomputed every
 * item and wrote a row per item to the database: about two round trips per item to Supabase, ~3 s
 * in QA. Reads now compute in memory without writing, and share the result for
 * {@code eduasset.forecast.cache-seconds} (default 60).
 *
 * <p>Anything that changes a forecast input calls {@link #invalidate()}: an issuance, a stock
 * adjustment, an item's forecast settings, the policy, a recalculation. The cache is dropped at
 * once and again when that transaction completes (commit or rollback), so a read that raced the
 * change cannot keep a stale or rolled-back result. Set {@code cache-seconds} to 0 to switch it off
 * (the integration tests do, because they also change rows directly with SQL).
 */
@Component
public class ForecastCache {

    private record Entry(List<ForecastDto> rows, long computedAt, long generation) {
    }

    private final long ttlNanos;
    private final AtomicLong generation = new AtomicLong();
    private volatile Entry entry;

    public ForecastCache(@Value("${eduasset.forecast.cache-seconds:60}") long cacheSeconds) {
        this.ttlNanos = Math.max(0, cacheSeconds) * 1_000_000_000L;
    }

    /** The cached rows if still fresh, otherwise {@code compute}'s result (cached for next time). */
    public List<ForecastDto> get(Supplier<List<ForecastDto>> compute) {
        if (ttlNanos == 0) {
            return compute.get();
        }
        long gen = generation.get();
        Entry current = entry;
        long now = System.nanoTime();
        if (current != null && current.generation() == gen && now - current.computedAt() < ttlNanos) {
            return current.rows();
        }
        List<ForecastDto> rows = List.copyOf(compute.get());
        if (generation.get() == gen) {
            entry = new Entry(rows, now, gen);
        }
        return rows;
    }

    /** Drops the cache now and when the current transaction (if any) completes. */
    public void invalidate() {
        drop();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    drop();
                }
            });
        }
    }

    private void drop() {
        generation.incrementAndGet();
        entry = null;
    }
}
