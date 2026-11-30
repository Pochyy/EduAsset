package edu.cit.eduasset.common;

import edu.cit.eduasset.common.enums.AuditFlagType;
import edu.cit.eduasset.common.enums.FlagSeverity;

/**
 * Creates audit flags (API-CONTRACT §7). Dev A implements this; Dev B calls it, e.g. when
 * a replacement is rejected or a suspicious pattern is detected.
 *
 * <h2>Who raises which flag type</h2>
 *
 * <p>Every flag type in §7 is raised by the module that can see the pattern, never by the audit
 * queue itself. Four of them are already wired:
 *
 * <ul>
 *   <li>{@code VARIANCE} — {@code RequisitionService}, when a request locks auto-approval.
 *   <li>{@code TURNOVER_EXCEPTION} — {@code TurnoverService.raiseException} (FR-2.10).
 *   <li>{@code RECONCILIATION} — {@code ReconciliationService.finish}, one per discrepancy,
 *       keyed on the discrepant asset ID.
 *   <li>{@code RETIRED_RESCAN} — {@code ReconciliationService.scan}, when a walk turns up a
 *       {@code RETIRED} or {@code CONDEMNED_BER} unit. <b>Dev B: raise it from the replacement
 *       scan path too</b> — see the hook below.
 *   <li>{@code DORMANT} and {@code LOCATION_RATE} — {@code IntegrityCheckService}, nightly.
 * </ul>
 *
 * <p>Three remain, and all three are inside the verified-replacement flow (API-CONTRACT §7,
 * FR-3.18–FR-3.25), so they are <b>Dev B's to raise</b>. Each one below gives the exact call,
 * including the {@code entityId} to key on, because the key is what makes a flag idempotent while
 * it is open — pick a different key and the same pattern will raise a new flag every time it is
 * detected. The seed flag named in each hook is the behaviour to reproduce; the Audit Queue screen
 * renders those rows today.
 *
 * <h3>Hook 1 — {@code DUPLICATE_REPLACEMENT}, from {@code POST /replacements}</h3>
 *
 * <p>Detect it when the new unit being proposed is already named as the {@code newAssetId} of
 * another replacement that has not been rejected. A unit can only replace one other unit, so the
 * second request is either a mistake or someone trying to account for one asset twice. Raise it at
 * request or {@code verify-new} time, before the second approver sees anything; the request may
 * still proceed, the flag is the record that it needs a look.
 *
 * <pre>{@code
 * flags.create(AuditFlagType.DUPLICATE_REPLACEMENT, FlagSeverity.HIGH,
 *         "Same asset ID in two replacements",
 *         newAssetId,                                   // entityId: the duplicated unit
 *         "Detected %s · %s".formatted(today, newAssetId),
 *         "%s is the new unit in %s and was also entered in %s for %s. A unit can only "
 *                 + "replace one other unit.".formatted(newAssetId, firstId, secondId, location));
 * }</pre>
 *
 * <p>Reproduces seed flag {@code f1} ({@code entityId = "KB-0152"}).
 *
 * <h3>Hook 2 — {@code UNIT_AGE}, from {@code POST /replacements/{id}/verify-new}</h3>
 *
 * <p>Detect it when the proposed new unit's delivery record is <em>older</em> than that of the
 * unit it is replacing: a "new" unit that predates the one it replaces is not a replacement, and
 * the four rules in §7 do not catch it, because {@code IN_STOCK} and never-issued are both true of
 * old stock. Compare {@code delivery_records.delivered_on} for both units' {@code
 * delivery_record_id}. This is relational — it needs both asset IDs — which is exactly why it
 * cannot be a nightly job and has to live in the replacement flow.
 *
 * <p>Key it on the <b>new</b> unit, the one whose age is in question:
 *
 * <pre>{@code
 * flags.create(AuditFlagType.UNIT_AGE, FlagSeverity.MEDIUM,
 *         "'New' unit older than the unit it replaces",
 *         newAssetId,                                   // entityId: the questionable unit
 *         "%s · delivered %s".formatted(newAssetId, newDeliveredOn),
 *         "The proposed replacement was registered in %s, %d years before the unit it "
 *                 + "replaces. Check the manufacture and registration dates before the second "
 *                 + "approver confirms.".formatted(newYear, years));
 * }</pre>
 *
 * <p>Reproduces seed flag {@code f8} ({@code entityId = "KB-0151"}). Raise it <em>before</em>
 * {@code PENDING_SECOND_APPROVAL}, so the flag is in the queue while the decision is still open.
 *
 * <h3>Hook 3 — {@code RETIRED_RESCAN}, from {@code POST /replacements/{id}/scan-old}</h3>
 *
 * <p>Reconciliation already raises this from a room walk. The other place a retired QR code turns
 * up is a replacement scan. Key it on the scanned unit, the same key reconciliation uses, so the
 * two paths share one open flag per unit rather than stacking two:
 *
 * <pre>{@code
 * flags.create(AuditFlagType.RETIRED_RESCAN, FlagSeverity.HIGH,
 *         "Retired unit scanned again",
 *         scannedAssetId,                               // entityId: same key as reconciliation
 *         "%s · %s".formatted(location, snapshot.inventoryStatus()),
 *         "%s is %s / %s, but its QR code was scanned during a replacement at %s. A retired "
 *                 + "unit can never be issued again.".formatted(...));
 * }</pre>
 *
 * <p>Reproduces seed flag {@code f7} ({@code entityId = "KB-0007"}).
 *
 * <p><b>Not a hook:</b> {@code REJECTED_REPLACEMENT} is already specified in §7 under
 * {@code POST /replacements/{id}/reject} and needs nothing beyond what that endpoint says — key it
 * on the rejected new unit (seed {@code f2}, {@code entityId = "KB-0099"}).
 */
public interface AuditFlagService {

    /**
     * Creates a new, unreviewed audit flag. Idempotent on (type, entityId): if an identical open
     * flag already exists the call is a no-op and returns the existing ID.
     *
     * @param type     the flag category
     * @param severity severity level
     * @param title    short summary (shown in the queue)
     * @param entityId the asset/unit/lot ID this flag is attached to
     * @param meta     brief display meta, e.g. "Detected Nov 19 · KB-0152"
     * @param detail   full description shown when the flag is opened
     * @return the ID of the created or existing flag
     */
    String create(AuditFlagType type, FlagSeverity severity, String title,
                  String entityId, String meta, String detail);

    /**
     * True when an unreviewed flag of this (type, entityId) already exists — that is, when
     * {@link #create} would return the existing flag instead of making one.
     *
     * <p>Ask this when you need to <em>report</em> how many flags an operation raised, as
     * {@code POST /reconciliation-sessions/{id}/finish} does. You never need it to avoid a
     * duplicate: {@code create} is already idempotent, so calling it unconditionally is correct
     * and is the simpler path.
     *
     * @param type     the flag category
     * @param entityId the entity a flag would be attached to
     */
    boolean hasOpenFlag(AuditFlagType type, String entityId);

    /**
     * Closes the open flag of this (type, entityId) because the decision that answers it was taken
     * elsewhere, and writes the audit entry for the review.
     *
     * <p>This is how a {@code VARIANCE} flag leaves the audit queue: per docs/HANDOFF.md a variance
     * anomaly is decided in Requisition Review, so approving or rejecting the locked requisition
     * marks its flag reviewed with the decision as the note. The audit queue itself refuses a
     * direct review of one.
     *
     * <p>A no-op when no open flag exists: not every decided row raised a flag, and a decision must
     * not fail because there is nothing to close.
     *
     * @param type     the flag category
     * @param entityId the entity the flag is attached to, e.g. the requisition ID
     * @param actor    the user whose decision closes the flag
     * @param note     the decision, stored as the review note; must be at least 10 characters
     * @return true when a flag was closed
     */
    boolean closeOpenFlag(AuditFlagType type, String entityId, CurrentUser actor, String note);
}
