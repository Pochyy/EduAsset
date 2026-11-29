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
 *
 * <h2>Which lab the row is attributed to</h2>
 *
 * <p>{@code item_issuances.lab_id} is meant to be <b>the lab the stock went to</b>, which is not
 * always the lab of the person who clicked the button. Pass it explicitly whenever you know it, and
 * fall back to the actor only when the actor <i>is</i> the destination:
 *
 * <ul>
 *   <li><b>Turnover release and partial-return re-issue</b> — pass the lab resolved from the
 *       machine the slot sits on ({@code UnitQueryService.snapshot(machineId).labId()}). A turnover
 *       can only be released by a {@code CENTRAL_CUSTODIAN}, who has no lab at all, so the
 *       two-argument overload would silently store null and the lab would be lost from the
 *       history.</li>
 *   <li><b>Lot issue</b> — pass the lab the lot is being issued <i>to</i>, from the disbursement
 *       being fulfilled, not {@code actor.labId()}. A central custodian issuing reams to a lab is
 *       the normal case, and it has the same null-lab problem.</li>
 *   <li><b>Replacement issue</b> — pass the lab of the unit being replaced.</li>
 *   <li><b>A lab user issuing within their own lab</b> — the two-argument overload is right, and
 *       reads better than repeating {@code actor.labId()} at the call site.</li>
 * </ul>
 */
public interface IssuanceService {

    /**
     * Records one issuance against an explicitly named lab, and writes the matching audit entry.
     *
     * <p>Runs in the caller's transaction ({@code Propagation.REQUIRED}), so a rollback removes the
     * issuance and its audit entry along with the stock change. Call it after the lot or unit row
     * has been updated, so a rejected movement never leaves history behind.
     *
     * <p>Prefer this overload. See the class Javadoc for which lab each flow should pass; a
     * {@code labId} that names no lab is rejected before the row is written, because a wrong lab is
     * worse than none and the foreign key would otherwise surface as a 500.
     *
     * @param issuance what was issued — build it with a {@link NewIssuance} factory
     * @param labId    the lab the stock went to, or null when it genuinely went to no lab. An
     *                 explicit null is honoured as null and is <i>not</i> filled in from the actor
     * @param actor    the authenticated user performing the issue; recorded as the row's actor and
     *                 as the audit entry's actor
     * @throws edu.cit.eduasset.common.error.ApiException 404 when the item or the lab does not
     *                                                    exist; 400 when the quantity is out of
     *                                                    range, the source is not an application
     *                                                    source, or the origin IDs do not match
     *                                                    the source
     */
    void record(NewIssuance issuance, String labId, CurrentUser actor);

    /**
     * Records one issuance attributed to {@code actor.labId()}.
     *
     * <p>Convenience for the case where the actor is the destination: a lab user issuing within
     * their own lab. For anything else — and for every flow a central user can perform — use
     * {@link #record(NewIssuance, String, CurrentUser)}, because a central user's
     * {@code labId()} is null and this overload would store that null without complaint.
     *
     * @param issuance what was issued
     * @param actor    the authenticated user performing the issue, whose lab the row is attributed
     *                 to
     * @see #record(NewIssuance, String, CurrentUser)
     */
    void record(NewIssuance issuance, CurrentUser actor);
}
