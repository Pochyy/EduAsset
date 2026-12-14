package edu.cit.eduasset.turnover;

import edu.cit.eduasset.common.AuditFlagService;
import edu.cit.eduasset.common.AuditLogService;
import edu.cit.eduasset.common.CurrentUser;
import edu.cit.eduasset.common.PageResponse;
import edu.cit.eduasset.common.enums.AuditFlagType;
import edu.cit.eduasset.common.enums.FlagSeverity;
import edu.cit.eduasset.common.enums.InventoryStatus;
import edu.cit.eduasset.common.enums.ReturnCondition;
import edu.cit.eduasset.common.enums.TurnoverExceptionType;
import edu.cit.eduasset.common.enums.TurnoverStatus;
import edu.cit.eduasset.common.error.ApiError;
import edu.cit.eduasset.common.error.ApiException;
import edu.cit.eduasset.common.error.ErrorCode;
import edu.cit.eduasset.common.time.AppClock;
import edu.cit.eduasset.demand.IssuanceService;
import edu.cit.eduasset.demand.NewIssuance;
import edu.cit.eduasset.units.UnitQueryService;
import edu.cit.eduasset.units.UnitSnapshot;
import edu.cit.eduasset.units.UnitStatusService;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 1-to-1 turnover and machine slots (API-CONTRACT section 6, FR-2.01-2.11).
 *
 * <p><b>This service never writes {@code units}.</b> Every status or slot change goes through
 * {@link UnitStatusService}, the single writer for that table, which writes the
 * {@code unit_history} and {@code audit_log} rows inside this transaction. The slot-aware pair is
 * used rather than {@link UnitStatusService#transition}: a unit entering or leaving a slot has to
 * move its status and its {@code slot_id} in one UPDATE, or the
 * {@code CHECK (slot_id IS NULL OR inventory_status = 'IN_USE')} breaks in between.
 *
 * <p><b>Release records an issuance.</b> A turnover is where a consumable actually leaves stock,
 * so {@link #approve} and {@link #reissue} both call {@link IssuanceService}. Without that row the
 * item looks idle to the forecast: its stock falls, no alert is raised, and nothing can
 * reconstruct the history later. A partial <i>return</i> records nothing, because the spool is
 * coming back rather than going out. Both calls name the destination lab explicitly, taken from
 * the machine: the custodian who releases a turnover has no lab of their own, so leaving it to the
 * actor would attribute every release to no lab at all.
 *
 * <p><b>Lab scoping.</b> {@code turnovers} has no lab column, only a location string. The
 * authoritative lab is the one on the machine's {@code units} row, so it is resolved through
 * {@link UnitQueryService#snapshot} and checked with {@link CurrentUser#canAccessLab}, which is
 * always true for central users. Taking it from the machine rather than from the request means a
 * lab user can neither name another lab nor reach one by naming a slot inside it.
 */
@Service
public class TurnoverService {

    /** The statuses a custodian may release from (section 6). */
    private static final Set<TurnoverStatus> APPROVABLE =
            EnumSet.of(TurnoverStatus.READY_TO_APPROVE, TurnoverStatus.AWAITING_APPROVAL);

    private final TurnoverRepository turnovers;
    private final TurnoverScanRepository scans;
    private final MachineSlotRepository slots;
    private final LabInventoryQuery inventory;
    private final UnitQueryService units;
    private final UnitStatusService unitStatus;
    private final IssuanceService issuances;
    private final AuditLogService audit;
    private final AuditFlagService flags;
    private final MismatchRecorder mismatches;
    private final AppClock clock;

    TurnoverService(TurnoverRepository turnovers, TurnoverScanRepository scans,
                    MachineSlotRepository slots, LabInventoryQuery inventory,
                    UnitQueryService units, UnitStatusService unitStatus,
                    IssuanceService issuances, AuditLogService audit, AuditFlagService flags,
                    MismatchRecorder mismatches, AppClock clock) {
        this.turnovers = turnovers;
        this.scans = scans;
        this.slots = slots;
        this.inventory = inventory;
        this.units = units;
        this.unitStatus = unitStatus;
        this.issuances = issuances;
        this.audit = audit;
        this.flags = flags;
        this.mismatches = mismatches;
        this.clock = clock;
    }

    // -------------------------------------------------------------------------
    // GET /turnovers
    // -------------------------------------------------------------------------

    /**
     * A page of turnovers, newest first. A lab user sees only their own lab; a central user sees
     * every lab.
     */
    @Transactional(readOnly = true)
    public PageResponse<TurnoverDto> list(String status, Integer page, Integer size,
                                          CurrentUser actor) {
        TurnoverStatus parsed = parseStatus(status);
        Pageable pageable = PageResponse.pageable(page, size, Sort.unsorted());
        return PageResponse.of(
                turnovers.search(parsed == null ? null : parsed.name(), actor.labId(), pageable),
                TurnoverDto::from);
    }

    // -------------------------------------------------------------------------
    // POST /turnovers
    // -------------------------------------------------------------------------

    /**
     * Opens a normal turnover against an occupied slot. Nothing moves yet: the lab still has to
     * scan the spent unit out, and the custodian still has to release the new one.
     *
     * <p>The open-turnover check comes before the empty-slot check on purpose. A slot whose
     * turnover is mid-flight is usually empty too, because the spent unit has already been scanned
     * out, and "finish the turnover you have" is the more useful answer than "this slot is empty,
     * raise an exception".
     */
    @Transactional
    public TurnoverDto raise(NewTurnoverRequest body, CurrentUser actor) {
        MachineSlotEntity slot = slot(body.slotId());
        UnitSnapshot machine = machineOf(slot, actor);

        requireNoOpenTurnover(slot);
        String oldAssetId = units.activeUnitInSlot(slot.getSlotId());
        if (oldAssetId == null) {
            throw ApiException.conflict(ErrorCode.EMPTY_SLOT,
                    ("Slot %s on %s has no unit in use. A first install or a defective delivery "
                            + "goes to POST /turnovers/exceptions with a reason.")
                            .formatted(slot.getSlotId(), slot.getMachineId()));
        }

        UnitSnapshot incoming = requireIssuable(body.newAssetId());
        String outgoingItem = units.itemIdOf(oldAssetId);
        if (!incoming.itemId().equals(outgoingItem)) {
            throw ApiException.validation("Request validation failed.",
                    List.of(new ApiError.FieldError("newAssetId",
                            "%s is a %s; slot %s currently holds a %s."
                                    .formatted(body.newAssetId(), incoming.itemId(),
                                            slot.getSlotId(), outgoingItem))));
        }
        requireSlotAccepts(slot, incoming.itemId(), "newAssetId");

        TurnoverEntity saved = turnovers.save(TurnoverEntity.awaitingScan(
                nextTurnoverId(), slot, incoming.itemId(), machine.location(), oldAssetId,
                body.newAssetId(), actor.userId(), clock.now()));

        audit.record(actor, "TURNOVER_REQUESTED", "TURNOVER", saved.getTurnoverId(),
                "%s requested on slot %s (%s): %s out, %s in. Awaiting the scan of %s."
                        .formatted(saved.getTurnoverId(), slot.getSlotId(), slot.getMachineId(),
                                oldAssetId, body.newAssetId(), oldAssetId));
        return TurnoverDto.from(saved);
    }

    // -------------------------------------------------------------------------
    // POST /turnovers/exceptions
    // -------------------------------------------------------------------------

    /**
     * Opens a turnover for a slot with nothing to return (FR-2.10): a first install, or a delivery
     * that arrived unusable. It skips the scan and goes straight to the custodian, and it raises a
     * {@code TURNOVER_EXCEPTION} flag so the exception is reviewed rather than merely logged.
     */
    @Transactional
    public TurnoverDto raiseException(TurnoverExceptionRequest body, CurrentUser actor) {
        MachineSlotEntity slot = slot(body.slotId());
        UnitSnapshot machine = machineOf(slot, actor);

        requireNoOpenTurnover(slot);
        String defective = defectiveUnit(body, slot);
        String occupant = units.activeUnitInSlot(slot.getSlotId());
        // The only unit allowed in the slot is the defective one being taken out (FR-2.10 b).
        if (occupant != null && !occupant.equals(defective)) {
            throw ApiException.conflict(ErrorCode.CONFLICT,
                    ("Slot %s already holds %s, so this is an ordinary turnover. Use "
                            + "POST /turnovers and scan %s out.")
                            .formatted(slot.getSlotId(), occupant, occupant));
        }

        UnitSnapshot incoming = requireIssuable(body.newAssetId());
        requireSlotAccepts(slot, incoming.itemId(), "newAssetId");

        TurnoverEntity saved = turnovers.save(TurnoverEntity.awaitingApproval(
                nextTurnoverId(), slot, incoming.itemId(), machine.location(), defective,
                body.newAssetId(), body.exceptionType(), body.reason(), actor.userId(),
                clock.now()));

        String detail = (defective == null
                ? "%s raised as %s on empty slot %s (%s), installing %s. Reason: %s"
                        .formatted(saved.getTurnoverId(), body.exceptionType(), slot.getSlotId(),
                                slot.getMachineId(), body.newAssetId(), body.reason())
                : "%s raised as %s on slot %s (%s): %s arrived defective and is replaced by %s. Reason: %s"
                        .formatted(saved.getTurnoverId(), body.exceptionType(), slot.getSlotId(),
                                slot.getMachineId(), defective, body.newAssetId(), body.reason()));
        audit.record(actor, "TURNOVER_EXCEPTION_RAISED", "TURNOVER", saved.getTurnoverId(), detail);
        flags.create(AuditFlagType.TURNOVER_EXCEPTION, FlagSeverity.MEDIUM,
                "%s on %s".formatted(body.exceptionType(), slot.getSlotId()),
                saved.getTurnoverId(),
                "%s - %s".formatted(machine.location(), saved.getTurnoverId()), detail);
        return TurnoverDto.from(saved);
    }

    // -------------------------------------------------------------------------
    // POST /turnovers/{turnoverId}/scan
    // -------------------------------------------------------------------------

    /**
     * Scans the spent unit out of the slot. A match returns it {@code RETURNED_EMPTY} or
     * {@code RETURNED_PARTIAL}, frees the slot and makes the turnover ready to approve. A mismatch
     * keeps issuance locked, is recorded, and comes back as {@code 409 SPENT_UNIT_MISMATCH} with
     * {@code match: false} (FR-2.06).
     *
     * <p>The lab check in {@link #load} runs before anything is recorded, so a cross-lab scan is a
     * 403 and leaves no mismatch behind. Only a user entitled to this turnover can put a mismatch
     * in its history.
     */
    @Transactional
    public ScanResult scan(String turnoverId, ScanRequest body, CurrentUser actor) {
        TurnoverEntity turnover = load(turnoverId, actor).turnover();
        if (turnover.getStatus() != TurnoverStatus.AWAITING_SCAN) {
            throw ApiException.conflict(ErrorCode.INVALID_STATUS_TRANSITION,
                    turnover.isException()
                            ? "%s is a %s exception and has no spent unit to scan."
                                    .formatted(turnoverId, turnover.getExceptionType())
                            : "%s is %s and is not awaiting a scan."
                                    .formatted(turnoverId, turnover.getStatus()));
        }

        String occupant = units.activeUnitInSlot(turnover.getSlotId());
        if (occupant == null || !occupant.equals(body.assetId())) {
            // Committed on its own connection, so it outlives the 409 thrown next.
            mismatches.record(turnover, body.assetId(), body.returnCondition(), actor);
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.SPENT_UNIT_MISMATCH,
                    ("%s is not the unit in slot %s. Issuance stays locked and the scan has been "
                            + "recorded.").formatted(body.assetId(), turnover.getSlotId()),
                    Map.of("match", false));
        }

        InventoryStatus returnedAs = returnStatus(body.returnCondition(), occupant);
        unitStatus.transitionOutOfSlot(occupant, returnedAs, actor,
                "Turnover %s scan: %s".formatted(turnoverId, body.returnCondition()));

        turnover.scanned(returnedAs, clock.now());
        scans.save(TurnoverScanEntity.matched(
                turnoverId, occupant, body.returnCondition(), actor.userId(), clock.now()));
        audit.record(actor, "TURNOVER_SCANNED", "TURNOVER", turnoverId,
                "%s scanned out of slot %s as %s. %s is ready to approve."
                        .formatted(occupant, turnover.getSlotId(), returnedAs, turnoverId));
        return ScanResult.matched(returnedAs);
    }

    // -------------------------------------------------------------------------
    // PUT /turnovers/{turnoverId}/approve
    // -------------------------------------------------------------------------

    /**
     * Releases the new unit into the slot and records the issuance. Allowed from
     * {@code READY_TO_APPROVE} (the spent unit has been scanned out) and
     * {@code AWAITING_APPROVAL} (an exception, where there was nothing to scan).
     */
    @Transactional
    public TurnoverDto approve(String turnoverId, CurrentUser actor) {
        ScopedTurnover scoped = load(turnoverId, actor);
        TurnoverEntity turnover = scoped.turnover();
        if (!APPROVABLE.contains(turnover.getStatus())) {
            throw ApiException.conflict(ErrorCode.INVALID_STATUS_TRANSITION,
                    "%s is %s; only READY_TO_APPROVE or AWAITING_APPROVAL can be released."
                            .formatted(turnoverId, turnover.getStatus()));
        }

        if (turnover.getExceptionType() == TurnoverExceptionType.DEFECTIVE_ON_ARRIVAL
                && turnover.getOldAssetId() != null) {
            retireDefective(turnover, actor);
        }
        unitStatus.transitionIntoSlot(turnover.getNewAssetId(), turnover.getSlotId(), actor,
                "Turnover %s released".formatted(turnoverId));
        // The lab comes from the machine, not the actor: only a custodian can get here, and a
        // custodian has no lab of their own.
        issuances.record(NewIssuance.turnover(turnover.getItemId(), turnover.getNewAssetId()),
                scoped.labId(), actor);

        turnover.released(actor.userId(), clock.now());
        audit.record(actor, "TURNOVER_RELEASED", "TURNOVER", turnoverId, releaseDetail(turnover));
        return TurnoverDto.from(turnover);
    }

    /**
     * The release as the audit log tells it. An exception's reason and the custodian's decision are
     * preserved together, because that reason is the whole justification for releasing a unit into
     * a slot nothing came out of (section 6).
     */
    private static String releaseDetail(TurnoverEntity t) {
        String base = "%s released: %s is now IN_USE in slot %s on %s."
                .formatted(t.getTurnoverId(), t.getNewAssetId(), t.getSlotId(), t.getMachineId());
        if (t.isException()) {
            String retired = t.getOldAssetId() == null ? ""
                    : " %s was set to RETIRED (%s).".formatted(t.getOldAssetId(), DEFECTIVE_REASON);
            return base + retired + " Approved as a %s exception. Reason given: %s"
                    .formatted(t.getExceptionType(), t.getExceptionReason());
        }
        return base + " %s was returned %s.".formatted(t.getOldAssetId(), t.getOldStatus());
    }

    /** The reason SRS v1.0 FR-2.10 puts on a unit retired as defective on arrival. */
    static final String DEFECTIVE_REASON = "defective on arrival";

    /**
     * FR-2.10 (b): the unit that arrived defective leaves service for good, to go back to the
     * supplier. Installed in the slot, it comes out of it; never installed, it goes straight from
     * IN_STOCK to RETIRED (FR-3.08). Either way the status service writes the history and audit.
     */
    private void retireDefective(TurnoverEntity turnover, CurrentUser actor) {
        String assetId = turnover.getOldAssetId();
        UnitSnapshot unit = units.snapshot(assetId);
        String detail = "RETIRED: %s (turnover %s), for return to the supplier. Reason given: %s"
                .formatted(DEFECTIVE_REASON, turnover.getTurnoverId(), turnover.getExceptionReason());
        if (unit.inventoryStatus() == InventoryStatus.RETIRED) {
            throw ApiException.conflict(ErrorCode.INVALID_STATUS_TRANSITION,
                    "%s is already RETIRED.".formatted(assetId));
        }
        if (turnover.getSlotId().equals(unit.slotId())) {
            unitStatus.transitionOutOfSlot(assetId, InventoryStatus.RETIRED, actor, detail);
        } else {
            unitStatus.transition(assetId, InventoryStatus.RETIRED, actor, detail);
        }
        turnover.defectiveRetired();
    }

    /**
     * The unit named as defective on arrival, checked; null for a first install. It must exist,
     * differ from the replacement, fit the slot, and be either IN_STOCK or IN_USE in this slot.
     */
    private String defectiveUnit(TurnoverExceptionRequest body, MachineSlotEntity slot) {
        String defective = body.defectiveAssetId() == null || body.defectiveAssetId().isBlank()
                ? null : body.defectiveAssetId().trim().toUpperCase(Locale.ROOT);
        if (body.exceptionType() == TurnoverExceptionType.FIRST_INSTALL) {
            if (defective != null) {
                throw fieldError("defectiveAssetId",
                        "Only a DEFECTIVE_ON_ARRIVAL exception names a defective unit.");
            }
            return null;
        }
        if (defective == null) {
            throw fieldError("defectiveAssetId",
                    "Required for DEFECTIVE_ON_ARRIVAL: the unit that arrived defective.");
        }
        if (defective.equalsIgnoreCase(body.newAssetId())) {
            throw fieldError("defectiveAssetId", "Must differ from the replacement unit.");
        }
        UnitSnapshot unit = units.snapshot(defective);
        requireSlotAccepts(slot, unit.itemId(), "defectiveAssetId");
        boolean inThisSlot = unit.inventoryStatus() == InventoryStatus.IN_USE
                && slot.getSlotId().equals(unit.slotId());
        if (unit.inventoryStatus() != InventoryStatus.IN_STOCK && !inThisSlot) {
            throw ApiException.conflict(ErrorCode.INVALID_STATUS_TRANSITION,
                    ("%s is %s; a defective-on-arrival unit is either still IN_STOCK or IN_USE in "
                            + "slot %s.").formatted(defective, unit.inventoryStatus(), slot.getSlotId()));
        }
        return defective;
    }

    private static ApiException fieldError(String field, String message) {
        return ApiException.validation("Request validation failed.",
                List.of(new ApiError.FieldError(field, message)));
    }

    // -------------------------------------------------------------------------
    // POST /units/{assetId}/reissue
    // -------------------------------------------------------------------------

    /**
     * Puts a partial spool back into an empty, compatible slot (FR-2.11). This creates no unit and
     * no turnover: the same spool returns to {@code IN_USE}, and the issuance is recorded as a
     * {@code REISSUE} so the forecast counts the consumption without counting a second unit.
     */
    @Transactional
    public ReissueResult reissue(String assetId, ReissueRequest body, CurrentUser actor) {
        UnitSnapshot unit = units.snapshot(assetId);
        MachineSlotEntity slot = slot(body.slotId());
        UnitSnapshot machine = machineOf(slot, actor);

        if (unit.inventoryStatus() != InventoryStatus.RETURNED_PARTIAL) {
            throw ApiException.conflict(ErrorCode.INVALID_STATUS_TRANSITION,
                    "%s is %s; only a RETURNED_PARTIAL unit can be re-issued."
                            .formatted(assetId, unit.inventoryStatus()));
        }
        requireSlotAccepts(slot, unit.itemId(), "slotId");

        String occupant = units.activeUnitInSlot(slot.getSlotId());
        if (occupant != null) {
            throw ApiException.conflict(ErrorCode.CONFLICT,
                    "Slot %s already holds %s. A re-issue needs an empty slot."
                            .formatted(slot.getSlotId(), occupant));
        }

        unitStatus.transitionIntoSlot(assetId, slot.getSlotId(), actor,
                "Partial spool re-issued into slot %s".formatted(slot.getSlotId()));
        // The destination lab is the machine's, which for a re-issue is also the actor's — named
        // explicitly so the row does not depend on that happening to be true.
        issuances.record(NewIssuance.reissue(unit.itemId(), assetId), machine.labId(), actor);
        audit.record(actor, "UNIT_REISSUED", "UNIT", assetId,
                "%s re-issued into slot %s on %s after a partial return."
                        .formatted(assetId, slot.getSlotId(), slot.getMachineId()));

        return new ReissueResult(assetId, unit.itemId(), InventoryStatus.IN_USE, slot.getSlotId());
    }

    // -------------------------------------------------------------------------
    // GET /labs/{labId}/inventory
    // -------------------------------------------------------------------------

    /**
     * Every slot in the lab with its occupant or null, then any partial spools awaiting re-issue.
     */
    @Transactional(readOnly = true)
    public List<LabInventoryRow> labInventory(String labId, CurrentUser actor) {
        if (!inventory.labExists(labId)) {
            throw ApiException.notFound("Lab", labId);
        }
        if (!actor.canAccessLab(labId)) {
            throw ApiException.forbidden(ErrorCode.FORBIDDEN,
                    "%s is not your lab.".formatted(labId));
        }
        return inventory.rowsFor(labId);
    }

    // -------------------------------------------------------------------------
    // GET /machine-slots
    // -------------------------------------------------------------------------

    /**
     * The machine slots the caller may see. Without {@code labId} a lab user gets their own lab
     * and a central user gets every lab; asking for another lab is refused as in
     * {@link #labInventory}.
     */
    @Transactional(readOnly = true)
    public List<MachineSlotDto> machineSlots(String labId, CurrentUser actor) {
        if (labId == null) {
            if (actor.canAccessLab(null)) {
                return inventory.slots(null);
            }
            return actor.labId() == null ? List.of() : inventory.slots(actor.labId());
        }
        if (!inventory.labExists(labId)) {
            throw ApiException.notFound("Lab", labId);
        }
        if (!actor.canAccessLab(labId)) {
            throw ApiException.forbidden(ErrorCode.FORBIDDEN,
                    "%s is not your lab.".formatted(labId));
        }
        return inventory.slots(labId);
    }

    // -------------------------------------------------------------------------
    // Lookups and shared rules
    // -------------------------------------------------------------------------

    private MachineSlotEntity slot(String slotId) {
        return slots.findById(slotId).orElseThrow(() -> ApiException.notFound("Slot", slotId));
    }

    /**
     * Reads the slot's machine and refuses a lab user reaching into another lab. The lab comes
     * from the machine's own row, never from the request.
     */
    private UnitSnapshot machineOf(MachineSlotEntity slot, CurrentUser actor) {
        UnitSnapshot machine = units.snapshot(slot.getMachineId());
        if (!actor.canAccessLab(machine.labId())) {
            throw ApiException.forbidden(ErrorCode.FORBIDDEN,
                    "Slot %s is on %s, which belongs to another lab."
                            .formatted(slot.getSlotId(), slot.getMachineId()));
        }
        return machine;
    }

    /**
     * A turnover together with the lab its machine stands in.
     *
     * <p>The lab is carried alongside rather than re-read because it answers two different
     * questions from one lookup: may this actor touch this turnover, and which lab did the stock
     * go to when it is released. The second is not derivable from the actor — the custodian who
     * releases a turnover has no lab.
     */
    private record ScopedTurnover(TurnoverEntity turnover, String labId) {
    }

    private ScopedTurnover load(String turnoverId, CurrentUser actor) {
        TurnoverEntity turnover = turnovers.findById(turnoverId)
                .orElseThrow(() -> ApiException.notFound("Turnover", turnoverId));
        UnitSnapshot machine = units.snapshot(turnover.getMachineId());
        if (!actor.canAccessLab(machine.labId())) {
            throw ApiException.forbidden(ErrorCode.FORBIDDEN,
                    "%s belongs to another lab.".formatted(turnoverId));
        }
        return new ScopedTurnover(turnover, machine.labId());
    }

    private void requireNoOpenTurnover(MachineSlotEntity slot) {
        turnovers.findOpenBySlot(slot.getSlotId()).ifPresent(open -> {
            throw ApiException.conflict(ErrorCode.CONFLICT,
                    "Slot %s already has an open turnover (%s, %s). Finish that one first."
                            .formatted(slot.getSlotId(), open.getTurnoverId(), open.getStatus()));
        });
    }

    /** The incoming unit must exist and be sitting in stock, not already in use or retired. */
    private UnitSnapshot requireIssuable(String assetId) {
        UnitSnapshot unit = units.snapshot(assetId);
        if (unit.inventoryStatus() != InventoryStatus.IN_STOCK) {
            throw ApiException.conflict(ErrorCode.INVALID_STATUS_TRANSITION,
                    "%s is %s; only an IN_STOCK unit can be issued into a slot."
                            .formatted(assetId, unit.inventoryStatus()));
        }
        return unit;
    }

    /** A slot with a {@code compatible_item_id} takes only that item; a null one takes anything. */
    private void requireSlotAccepts(MachineSlotEntity slot, String itemId, String field) {
        if (!slot.accepts(itemId)) {
            throw ApiException.validation("Request validation failed.",
                    List.of(new ApiError.FieldError(field,
                            "Slot %s takes %s, not %s.".formatted(
                                    slot.getSlotId(), slot.getCompatibleItemId(), itemId))));
        }
    }

    /**
     * {@code PARTIAL} is a field error rather than a 409 when the item does not allow it: the lab
     * picked the wrong option, and {@link UnitQueryService#partialReturnAllowed} is what the scan
     * screen uses to decide whether to offer it at all (FR-2.11).
     */
    private InventoryStatus returnStatus(ReturnCondition condition, String assetId) {
        if (condition == ReturnCondition.PARTIAL && !units.partialReturnAllowed(assetId)) {
            throw ApiException.validation("Request validation failed.",
                    List.of(new ApiError.FieldError("returnCondition",
                            "%s is not a partial-return item; it must come back EMPTY."
                                    .formatted(assetId))));
        }
        return condition == ReturnCondition.PARTIAL
                ? InventoryStatus.RETURNED_PARTIAL : InventoryStatus.RETURNED_EMPTY;
    }

    private static TurnoverStatus parseStatus(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        try {
            return TurnoverStatus.valueOf(status.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw ApiException.validation("Request validation failed.",
                    List.of(new ApiError.FieldError("status",
                            "Must be one of AWAITING_SCAN, READY_TO_APPROVE, AWAITING_APPROVAL,"
                                    + " RELEASED.")));
        }
    }

    /**
     * Allocates {@code TO-###}, continuing the prototype's {@code TO-001} numbering from the
     * highest sequence present so a number is never reused. Concurrent requests collide on the
     * primary key rather than silently sharing one.
     */
    private String nextTurnoverId() {
        Integer highest = turnovers.highestSequence();
        return "TO-%03d".formatted((highest == null ? 0 : highest) + 1);
    }
}
