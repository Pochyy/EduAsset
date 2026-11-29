package edu.cit.eduasset.demand;

import edu.cit.eduasset.common.CurrentUser;

/**
 * Writes the {@code item_issuances} rows the forecast's burn rate is counted from
 * (FR-1.03, API-CONTRACT §5). Dev A implements this in the demand module; Dev B calls it from
 * every flow that issues stock.
 *
 * <p>This is the one history the forecast cannot derive from anything else.
 * {@link edu.cit.eduasset.demand.forecast.ForecastService} reads on-hand stock straight from
 * {@code units} and {@code consumable_lots}, so a stock change needs no help from the demand
 * module — but the 14-day window, the 42-day low-volume window and last term's seasonal window are
 * all counted from these rows. An issue that moves stock without recording one leaves the item
 * looking idle: its {@code daysToDepletion} rises as stock falls, no alert is ever raised, and
 * nothing can reconstruct the history afterwards.
 *
 * <p>So: call this in the same transaction as every stock-reducing movement — lot issue, turnover
 * release, re-issue after a partial return, replacement issue. Do not call it for a receipt or
 * intake; those raise stock and are not issues, and a newly received item correctly reads
 * {@code NO_RECENT_USE} until it is first issued.
 *
 * <p>See {@link ForecastStockService} for the separate, optional business of keeping the
 * {@code items.forecast_stock} mirror column fresh.
 */
public interface IssuanceService {

    /**
     * Records one issuance and writes the matching audit entry.
     *
     * <p>Runs in the caller's transaction ({@code Propagation.REQUIRED}), so a rollback removes the
     * issuance and its audit entry along with the stock change. Call it after the lot or unit row
     * has been updated, so a rejected movement never leaves history behind.
     *
     * <p>The issuing lab is taken from {@code actor.labId()} and stored on the row; it is null for
     * central users, who have no lab.
     *
     * @param issuance what was issued — build it with a {@link NewIssuance} factory
     * @param actor    the authenticated user performing the issue; recorded as the row's actor and
     *                 as the audit entry's actor
     * @throws edu.cit.eduasset.common.error.ApiException 404 when the item does not exist; 400 when
     *                                                    the quantity is out of range, the source is
     *                                                    not an application source, or the origin
     *                                                    IDs do not match the source
     */
    void record(NewIssuance issuance, CurrentUser actor);
}
