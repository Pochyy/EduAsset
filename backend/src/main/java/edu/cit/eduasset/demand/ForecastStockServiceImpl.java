package edu.cit.eduasset.demand;

import edu.cit.eduasset.common.error.ApiException;
import edu.cit.eduasset.common.error.ErrorCode;
import edu.cit.eduasset.common.time.AppClock;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Maintains the {@code items.forecast_stock} mirror column (API-CONTRACT §5, §8). Runs in the
 * caller's transaction, so a rollback also undoes the adjustment.
 *
 * <p>See {@link ForecastStockService} for what the column is for and when to call this: the
 * forecast derives stock from {@code units} and {@code consumable_lots} and overwrites this column
 * on every recompute, so an adjustment here is bookkeeping alongside the real inventory change,
 * not the thing that makes the forecast correct.
 */
@Service
class ForecastStockServiceImpl implements ForecastStockService {

    private final ItemRepository items;
    private final AppClock clock;

    private final edu.cit.eduasset.demand.forecast.ForecastCache forecastCache;

    ForecastStockServiceImpl(ItemRepository items, AppClock clock,
                             edu.cit.eduasset.demand.forecast.ForecastCache forecastCache) {
        this.forecastCache = forecastCache;
        this.items = items;
        this.clock = clock;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void adjust(String itemId, int delta) {
        ItemEntity item = items.findById(itemId)
                .orElseThrow(() -> ApiException.notFound("Item", itemId));

        int updated = item.getForecastStock() + delta;
        if (updated < 0) {
            throw ApiException.conflict(ErrorCode.CONFLICT,
                    "Forecast stock for " + itemId + " cannot go below zero (have "
                            + item.getForecastStock() + ", requested " + delta + ").");
        }

        item.setForecastStock(updated);
        item.setUpdatedAt(clock.now());
        items.save(item);
        forecastCache.invalidate();
    }
}
