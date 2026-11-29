package edu.cit.eduasset.units;

import edu.cit.eduasset.common.CurrentUser;
import edu.cit.eduasset.common.enums.HealthState;
import edu.cit.eduasset.common.enums.InventoryStatus;

/**
 * The single writer for a unit's {@link InventoryStatus}, {@link HealthState} and machine slot.
 * Dev A owns this; turnover, reconciliation, incidents, repairs, condemnation and verified
 * replacement all call it instead of updating {@code units} directly.
 *
 * <p><b>Transactions.</b> Every method is {@code Propagation.MANDATORY}: call it from inside your
 * own {@code @Transactional} method. Each successful call writes one {@code unit_history} row and
 * one {@code audit_log} entry in <i>your</i> transaction, so if your endpoint later fails, the
 * history and audit rows roll back with the status change. A call made outside a transaction throws
 * {@code IllegalTransactionStateException} rather than writing a history row that cannot roll back.
 *
 * <p><b>Rejections.</b> Anything not listed below throws {@code 409 INVALID_STATUS_TRANSITION}
 * (API-CONTRACT section 3). That includes a transition to the state the unit is already in, any change to
 * a {@code RETIRED} or {@code CONDEMNED_BER} unit, and any health change on a
 * {@code NOT_APPLICABLE} (consumable) unit. Nothing is written when a call is rejected.
 *
 * <p><b>Allowed inventory transitions</b> (API-CONTRACT section 3):
 * <pre>
 *   IN_STOCK         -&gt; IN_USE
 *   IN_USE           -&gt; RETURNED_EMPTY | RETIRED
 *   IN_USE           -&gt; RETURNED_PARTIAL    (only when items.partial_return, FR-2.11)
 *   RETURNED_PARTIAL -&gt; IN_USE              (only when items.partial_return, FR-2.11)
 * </pre>
 *
 * <p><b>Allowed health transitions</b> (API-CONTRACT section 3, section 7):
 * <pre>
 *   OPERATIONAL       -&gt; NEEDS_MAINTENANCE   recurring incident (FR-3.11)
 *   OPERATIONAL       -&gt; UNDER_REPAIR        repair approved straight from a quote
 *   NEEDS_MAINTENANCE -&gt; UNDER_REPAIR        repair approved on a maintenance-flagged unit
 *   UNDER_REPAIR      -&gt; OPERATIONAL         return to service
 * </pre>
 * {@code CONDEMNED_BER} is never reachable through {@link #changeHealth}; use {@link #condemn}.
 *
 * <p>{@code RETURNED_EMPTY -> RETIRED} and {@code IN_STOCK -> RETIRED} are <b>not</b> in section 3 and are
 * rejected; see the open questions in docs/BACKEND-PLAN.md.
 */
public interface UnitStatusService {

    /**
     * Validates and applies the transition {@code current -> next} for a unit that neither takes
     * nor gives up a machine slot.
     *
     * <p>Use this for slot-free units only. A unit moving <i>into</i> a slot must go through
     * {@link #transitionIntoSlot} and one moving <i>out</i> of a slot through
     * {@link #transitionOutOfSlot}, because {@code units} carries
     * {@code CHECK (slot_id IS NULL OR inventory_status = 'IN_USE')} -- status and slot cannot be
     * changed by two separate statements without breaking the constraint in between.
     *
     * <p>Called by {@code POST /replacements/{id}/confirm} (old unit to {@code RETIRED}, new unit
     * to {@code IN_USE} at a location rather than a slot).
     *
     * @param assetId the unit to transition
     * @param next    the desired new status
     * @param actor   the user performing the action (for the history and audit entries)
     * @param detail  context written to {@code unit_history.detail} and the audit entry; include
     *                the driving entity ID, e.g. {@code "Replacement RR-0043 confirmed"}
     * @throws edu.cit.eduasset.common.error.ApiException 404 when the unit does not exist,
     *                                                   409 {@code INVALID_STATUS_TRANSITION} when
     *                                                   the transition is not allowed, or
     *                                                   409 {@code CONFLICT} when the unit
     *                                                   currently occupies a slot
     */
    void transition(String assetId, InventoryStatus next, CurrentUser actor, String detail);

    /**
     * Moves a unit to {@code IN_USE} and assigns it to {@code slotId} in one UPDATE, so the
     * {@code slot_id}/{@code inventory_status} CHECK and the one-unit-per-slot unique index both
     * hold throughout.
     *
     * <p>Allowed from {@code IN_STOCK} (a fresh unit) and from {@code RETURNED_PARTIAL} (a partial
     * spool being re-issued, FR-2.11). The unit's health must not be {@code NEEDS_MAINTENANCE},
     * {@code UNDER_REPAIR} or {@code CONDEMNED_BER}.
     *
     * <p>Called by {@code PUT /turnovers/{turnoverId}/approve} and
     * {@code POST /units/{assetId}/reissue}.
     *
     * @param assetId the unit to issue
     * @param slotId  the machine slot it will occupy; must exist and be unoccupied
     * @param actor   the user performing the action
     * @param detail  context, e.g. {@code "Turnover TO-001 released"}
     * @throws edu.cit.eduasset.common.error.ApiException 404 when the unit or slot does not exist,
     *                                                   409 {@code INVALID_STATUS_TRANSITION} when
     *                                                   the unit cannot become {@code IN_USE}, or
     *                                                   409 {@code CONFLICT} when another unit
     *                                                   already occupies the slot
     */
    void transitionIntoSlot(String assetId, String slotId, CurrentUser actor, String detail);

    /**
     * Moves a unit out of {@code IN_USE} and clears its {@code slot_id} in one UPDATE, leaving the
     * slot free for the replacement unit.
     *
     * <p>{@code next} must be {@code RETURNED_EMPTY}, {@code RETURNED_PARTIAL} or {@code RETIRED};
     * {@code RETURNED_PARTIAL} is accepted only for an item flagged {@code partial_return}
     * (FR-2.11) -- check {@link UnitQueryService#partialReturnAllowed} before offering the user the
     * choice, so the 409 is never their first signal.
     *
     * <p>Called by {@code POST /turnovers/{turnoverId}/scan} on a matched scan.
     *
     * @param assetId the unit being removed from its slot
     * @param next    {@code RETURNED_EMPTY}, {@code RETURNED_PARTIAL} or {@code RETIRED}
     * @param actor   the user performing the action
     * @param detail  context, e.g. {@code "Turnover TO-001 scan: EMPTY"}
     * @throws edu.cit.eduasset.common.error.ApiException 404 when the unit does not exist, or
     *                                                   409 {@code INVALID_STATUS_TRANSITION} when
     *                                                   the unit is not {@code IN_USE} or
     *                                                   {@code next} is not a return/retire status
     */
    void transitionOutOfSlot(String assetId, InventoryStatus next, CurrentUser actor, String detail);

    /**
     * Validates and applies a {@link HealthState} change, leaving {@code inventory_status} and the
     * slot untouched -- a unit under repair stays {@code IN_USE} in its slot.
     *
     * <p>See the class Javadoc for the four allowed edges. {@code OPERATIONAL -> UNDER_REPAIR} is
     * included because {@code POST /units/{assetId}/repairs} approves a repair directly from a
     * quote without a prior recurring incident, and because the {@code OVERRIDE} branch of
     * {@code PUT /condemnations/{id}/decision} returns the unit to {@code UNDER_REPAIR} from
     * whatever health it held when the recommendation was raised.
     *
     * <p>Called by {@code POST /incidents} (recurring, to {@code NEEDS_MAINTENANCE}),
     * {@code POST /units/{assetId}/repairs} (approved repair, to {@code UNDER_REPAIR}),
     * {@code POST /repairs/{assetId}/return-to-service} (to {@code OPERATIONAL}) and the
     * {@code OVERRIDE} branch of {@code PUT /condemnations/{id}/decision} (to
     * {@code UNDER_REPAIR}).
     *
     * <p>A second recurring incident on a unit already {@code NEEDS_MAINTENANCE} is a no-op
     * transition and is rejected, so read {@link UnitQueryService#snapshot} first and skip the call
     * when the unit is already in the state you want.
     *
     * @param assetId the unit whose health is changing
     * @param next    the desired health state; never {@code CONDEMNED_BER} (use {@link #condemn})
     *                and never {@code NOT_APPLICABLE}
     * @param actor   the user performing the action
     * @param detail  context, e.g. {@code "Work order WO-0012: quote PHP 5,000 approved"}
     * @throws edu.cit.eduasset.common.error.ApiException 404 when the unit does not exist, or
     *                                                   409 {@code INVALID_STATUS_TRANSITION} when
     *                                                   the edge is not allowed, the unit is
     *                                                   consumable ({@code NOT_APPLICABLE}), or the
     *                                                   unit is already condemned
     */
    void changeHealth(String assetId, HealthState next, CurrentUser actor, String detail);

    /**
     * Condemns a unit: sets health {@code CONDEMNED_BER}, inventory {@code RETIRED} and clears any
     * {@code slot_id} in one UPDATE, which is what keeps
     * {@code CHECK (health_state <> 'CONDEMNED_BER' OR inventory_status = 'RETIRED')} and the slot
     * CHECK satisfied -- the three columns cannot be moved one at a time.
     *
     * <p>This is terminal and irreversible through this service: every later {@link #transition},
     * {@link #transitionIntoSlot}, {@link #transitionOutOfSlot}, {@link #changeHealth} or
     * {@code condemn} call on the unit throws {@code 409 INVALID_STATUS_TRANSITION}. The unit keeps
     * its asset ID, QR payload and history (API-CONTRACT section 7) and can never be issued again.
     *
     * <p>Allowed from {@code OPERATIONAL}, {@code NEEDS_MAINTENANCE} or {@code UNDER_REPAIR} and
     * from any inventory status other than {@code RETIRED}. section 3 lists only
     * {@code UNDER_REPAIR -> CONDEMNED_BER}, but section 7 raises a condemnation recommendation without
     * first setting {@code UNDER_REPAIR}, so an {@code IN_USE} / {@code OPERATIONAL} unit can be
     * condemned on approval.
     *
     * <p>Called by the {@code APPROVE} branch of {@code PUT /condemnations/{id}/decision}. The
     * system never calls it on its own: section 7 requires a custodian's decision, and
     * {@code POST /units/{assetId}/repairs} only ever returns a {@code RECOMMENDED} condemnation.
     *
     * @param assetId the unit to condemn
     * @param actor   the custodian who approved the condemnation
     * @param detail  context; include the condemnation ID and BER %, e.g.
     *                {@code "Condemnation CN-0007 approved, BER 112%"}
     * @throws edu.cit.eduasset.common.error.ApiException 404 when the unit does not exist, or
     *                                                   409 {@code INVALID_STATUS_TRANSITION} when
     *                                                   the unit is already condemned or retired,
     *                                                   or is a consumable
     *                                                   ({@code NOT_APPLICABLE})
     */
    void condemn(String assetId, CurrentUser actor, String detail);
}
