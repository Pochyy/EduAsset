package edu.cit.eduasset.demand;

/**
 * Keeps {@code items.forecast_stock} in step with inventory (API-CONTRACT §5, §8).
 * Dev A implements this in the demand module; Dev B calls it from the lot issue and intake flows.
 *
 * <h2>What this means now</h2>
 * The forecast no longer reads {@code items.forecast_stock}.
 * {@link edu.cit.eduasset.demand.forecast.ForecastService} derives on-hand stock at computation
 * time from real inventory — {@code IN_STOCK} rows in {@code units} plus {@code qty_on_hand} across
 * {@code consumable_lots} — because that column is only maintained by the lot flows and would be
 * wrong for every unit-tracked item. Each recompute writes the derived value back, so the column is
 * a <b>denormalised mirror</b> that converges on the truth and cannot drift for long.
 *
 * <p>So {@code adjust()} does not feed the forecast, and calling it is not what makes the forecast
 * correct. Two other things are:
 *
 * <ol>
 *   <li><b>The inventory rows themselves.</b> Change {@code consumable_lots.qty_on_hand} on a lot
 *       issue or receipt, and {@code units.inventory_status} when a unit leaves or re-enters stock.
 *       Stock is read from these, so a flow that updates them has already made the forecast's
 *       {@code stock} right, whether or not it calls this service.</li>
 *   <li><b>An issuance recorded through {@link IssuanceService}.</b> This is the only source of the
 *       burn rate: the 14-day window, the 42-day low-volume window and last term's seasonal window
 *       are all counted from {@code item_issuances} (FR-1.03, API-CONTRACT §5). An issue that moves
 *       stock without recording one leaves the item looking idle, so its {@code daysToDepletion}
 *       rises as stock falls and no alert is ever raised. Nothing else can reconstruct it after the
 *       fact. Call {@code issuanceService.record(NewIssuance.lotIssue(itemId, quantity, lotId),
 *       actor)} — or the {@code turnover}, {@code reissue} or {@code replacement} factory — in the
 *       same transaction as the stock change; it validates the quantity and writes the audit entry
 *       for you.</li>
 * </ol>
 *
 * <p>What {@code adjust()} is still worth calling for: it keeps the mirror column fresh between
 * recomputes, for anything that reads {@code items.forecast_stock} directly rather than going
 * through the forecast endpoints, and its guard rejects an adjustment that would drive stock below
 * zero. Treat it as bookkeeping alongside the real row change — never as a replacement for it.
 * Adjusting the column without changing the underlying row has no effect on the forecast: the next
 * recompute simply overwrites the value from inventory.
 *
 * <h2>When Dev B should call it</h2>
 * In the same transaction as the inventory change, after the row is updated:
 *
 * <ul>
 *   <li><b>{@code POST /lots/{lotId}/issue}</b> (§7) — after reducing {@code qty_on_hand}:
 *       {@code adjust(itemId, -quantity)}, plus
 *       {@link IssuanceService#record(NewIssuance, edu.cit.eduasset.common.CurrentUser)} with
 *       {@link NewIssuance#lotIssue(String, int, String)}.</li>
 *   <li><b>{@code POST /intake/{id}/confirm}</b>, lot branch (§8) — after creating the
 *       {@code consumable_lot}: {@code adjust(itemId, +qtyReceived)}. No issuance row; a receipt is
 *       not an issue, and a new lot item correctly reads {@code NO_RECENT_USE} until it is issued.</li>
 *   <li><b>{@code POST /intake/{id}/confirm}</b>, unit branch (§8) — the units are created
 *       {@code IN_STOCK}, so the forecast already counts them; call
 *       {@code adjust(itemId, +quantity)} only to keep the mirror from lagging until the next
 *       recompute.</li>
 *   <li><b>Turnover release and other unit status changes</b> (§6) — the status change is what
 *       counts; adjust by the net change in {@code IN_STOCK} units if the mirror matters to the
 *       caller. The {@link IssuanceService} call is not optional here:
 *       {@link NewIssuance#turnover(String, String)}, or
 *       {@link NewIssuance#reissue(String, String)} after a partial return.</li>
 * </ul>
 *
 * <p>Do not call it for a correction that the inventory rows do not reflect, and do not call it
 * twice for one movement. A full recompute
 * ({@code POST /reorder-alerts/recalculate}, or the nightly {@code ForecastRefreshJob}) repairs the
 * column either way, so a missed call here costs freshness, while a missed {@link IssuanceService}
 * call costs history that cannot be recovered.
 *
 * <p>Positive delta: stock increased (intake, return). Negative delta: stock decreased (issue).
 * Throws {@link edu.cit.eduasset.common.error.ApiException} when the adjustment would make the
 * column negative.
 */
public interface ForecastStockService {

    /**
     * Adjusts the item's {@code forecast_stock} mirror column by {@code delta}.
     *
     * <p>Must be called in the same transaction as the lot or unit change it accompanies, so a
     * rollback undoes both. This does not change what the forecast computes — see the type
     * javadoc — it keeps the denormalised column in step until the next recompute.
     *
     * @param itemId the item whose stock column to adjust
     * @param delta  positive to add, negative to subtract
     * @throws edu.cit.eduasset.common.error.ApiException if the item does not exist, or the
     *                                                    adjustment would take the column below zero
     */
    void adjust(String itemId, int delta);
}
