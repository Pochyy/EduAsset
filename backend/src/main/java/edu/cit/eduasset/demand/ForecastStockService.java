package edu.cit.eduasset.demand;

/**
 * Adjusts the forecast stock counter for an item (API-CONTRACT §5, §8).
 * Dev A implements this in the demand module. Dev B calls it on lot issue and lot intake.
 *
 * <p>Positive delta: stock increased (new intake, return). Negative delta: stock decreased (issue).
 * Throws {@link edu.cit.eduasset.common.error.ApiException} when the adjustment would make stock negative.
 */
public interface ForecastStockService {

    /**
     * Atomically adjusts the forecast stock and updates the item's {@code forecast_stock} column.
     * Must be called in the same transaction as the lot/unit change.
     *
     * @param itemId the item whose stock counter to adjust
     * @param delta  positive to add, negative to subtract
     */
    void adjust(String itemId, int delta);
}
