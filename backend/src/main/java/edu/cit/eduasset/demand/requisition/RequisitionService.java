package edu.cit.eduasset.demand.requisition;

import edu.cit.eduasset.common.AuditFlagService;
import edu.cit.eduasset.common.AuditLogService;
import edu.cit.eduasset.common.CurrentUser;
import edu.cit.eduasset.common.PageResponse;
import edu.cit.eduasset.common.enums.AuditFlagType;
import edu.cit.eduasset.common.enums.FlagSeverity;
import edu.cit.eduasset.common.enums.RequisitionStatus;
import edu.cit.eduasset.common.enums.VarianceBand;
import edu.cit.eduasset.common.error.ApiError;
import edu.cit.eduasset.common.error.ApiException;
import edu.cit.eduasset.common.error.ErrorCode;
import edu.cit.eduasset.common.time.AppClock;
import edu.cit.eduasset.demand.ItemEntity;
import edu.cit.eduasset.demand.ItemRepository;
import edu.cit.eduasset.demand.policy.PolicyDto;
import edu.cit.eduasset.demand.policy.PolicyService;
import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Consumption-variance requisitions: API-CONTRACT §5 {@code /requisitions}, FR-1.10 to FR-1.16.
 *
 * <p>Submission computes the variance, bands it and derives the status in one transaction with the
 * audit entry, so a rollback takes the log entry with it (the audit table is append-only and
 * cannot be tidied afterwards). The computed values are written to the row and never recomputed:
 * a Custodian deciding a locked request days later reads what the lab saw at submission (SDD §5.1).
 *
 * <p>Minimum requested quantity rules, stock and PR drafting are a separate concern: this service
 * records what a lab asked for and whether it is anomalous. It does not issue stock.
 */
@Service
public class RequisitionService {

    private final RequisitionRepository requisitions;
    private final LabItemBaselineRepository baselines;
    private final TermRepository terms;
    private final ItemRepository items;
    private final PolicyService policy;
    private final AuditLogService audit;
    private final AuditFlagService flags;
    private final AppClock clock;

    RequisitionService(RequisitionRepository requisitions, LabItemBaselineRepository baselines,
                       TermRepository terms, ItemRepository items, PolicyService policy,
                       AuditLogService audit, AuditFlagService flags, AppClock clock) {
        this.requisitions = requisitions;
        this.baselines = baselines;
        this.terms = terms;
        this.items = items;
        this.policy = policy;
        this.audit = audit;
        this.flags = flags;
        this.clock = clock;
    }

    // -------------------------------------------------------------------------
    // Submission
    // -------------------------------------------------------------------------

    /**
     * {@code POST /requisitions} for {@code LAB_ASSISTANT} / {@code LAB_MANAGER}.
     *
     * <p>The lab in the payload is checked against the submitter's own lab rather than simply
     * trusted or silently replaced: a lab user raising a request against another lab's baseline
     * would distort that lab's term report, and quietly rewriting the field would hide a client
     * bug. §2 scopes lab users to their own lab, so this is a 403.
     */
    @Transactional
    public RequisitionDto submit(NewRequisitionRequest body, CurrentUser actor) {
        if (!actor.canAccessLab(body.labId())) {
            throw ApiException.forbidden(ErrorCode.FORBIDDEN,
                    "You may only raise requisitions for your own lab.");
        }

        ItemEntity item = items.findById(body.itemId())
                .orElseThrow(() -> ApiException.notFound("Item", body.itemId()));
        TermEntity term = currentTerm();
        PolicyDto bands = policy.current();

        int weeksElapsed = term.weeksElapsed(clock.today());
        BigDecimal baseline = baselineVolume(body.labId(), body.itemId(), term.getTermId());
        BigDecimal priorVolume = priorTermVolume(body.labId(), body.itemId(), term.getTermId());

        VarianceOutcome variance = VarianceCalculator.evaluate(
                new VarianceInputs(baseline, priorVolume, body.quantity(),
                        weeksElapsed, term.getWeeksInTerm()),
                bands.varianceNormalPct(), bands.varianceLockPct());

        String justification = body.normalizedJustification();
        if (variance.requiresJustification() && justification == null) {
            // §5: ELEVATED is processed only once the lab explains it. Refusing the submission
            // rather than storing it locked keeps the review queue to the anomalies a Custodian
            // must actually decide, and the lab can resubmit with a reason.
            throw ApiException.validation(
                    "This request is above the normal variance band and needs a justification.",
                    List.of(new ApiError.FieldError("justification",
                            "Required when the computed variance is in the ELEVATED band (%s%%)."
                                    .formatted(variance.variancePercent()))));
        }

        RequisitionStatus status = statusFor(variance.band());
        RequisitionEntity saved = requisitions.save(new RequisitionEntity(
                nextRequisitionId(), body.labId(), body.itemId(), term.getTermId(),
                body.quantity(), item.getUnit(), baseline, variance,
                weeksElapsed, term.getWeeksInTerm(), status, justification,
                actor.userId(), clock.now()));

        audit.record(actor, "REQUISITION_SUBMITTED", "REQUISITION", saved.getRequisitionId(),
                describeSubmission(saved, item));

        if (variance.band() == VarianceBand.ABNORMAL) {
            // FR-1.13: an abnormal request is an audit-queue item in its own right, not only a log
            // line, so the Custodian sees it beside the other flagged patterns.
            flags.create(AuditFlagType.VARIANCE, FlagSeverity.HIGH,
                    "Abnormal consumption variance on %s".formatted(item.getName()),
                    saved.getRequisitionId(),
                    "%s · %s".formatted(saved.getLabId(), saved.getRequisitionId()),
                    describeSubmission(saved, item));
        }

        return RequisitionDto.from(saved, item.getName());
    }

    /**
     * §5 band table. {@code NO_BASELINE} and {@code ABNORMAL} lock for the Custodian; everything
     * the lab may have in hand is {@code PROCESSED}, elevated-with-justification included
     * (FR-1.12, SDD §5.1). {@code APPROVED} is only ever a Custodian decision on a locked row.
     */
    private static RequisitionStatus statusFor(VarianceBand band) {
        return switch (band) {
            case ABNORMAL, NO_BASELINE -> RequisitionStatus.LOCKED;
            case NORMAL, ELEVATED -> RequisitionStatus.PROCESSED;
        };
    }

    // -------------------------------------------------------------------------
    // Reads
    // -------------------------------------------------------------------------

    /**
     * {@code GET /requisitions?status=&page=&size=}. A lab user sees only their own lab; the
     * Custodian sees every lab. Newest first, which is the order both review queues render.
     */
    @Transactional(readOnly = true)
    public PageResponse<RequisitionDto> list(String status, Integer page, Integer size,
                                             CurrentUser actor) {
        RequisitionStatus filter = parseStatus(status);
        Pageable pageable = PageResponse.pageable(page, size,
                Sort.by(Sort.Direction.DESC, "requestedAt").and(Sort.by("requisitionId")));
        return PageResponse.of(requisitions.findPage(actor.labId(), filter, pageable), this::toDto);
    }

    /** {@code GET /requisitions/{id}}, scoped to the caller's lab. */
    @Transactional(readOnly = true)
    public RequisitionDto get(String requisitionId, CurrentUser actor) {
        return toDto(load(requisitionId, actor));
    }

    /** {@code GET /requisitions/term-report?term=}. Defaults to the current term. */
    @Transactional(readOnly = true)
    public TermReportDto termReport(String termId) {
        String term = termId == null || termId.isBlank() ? currentTerm().getTermId() : termId;
        if (!terms.existsById(term)) {
            throw ApiException.notFound("Term", term);
        }
        return requisitions.termReport(term);
    }

    // -------------------------------------------------------------------------
    // Custodian decisions
    // -------------------------------------------------------------------------

    /** {@code POST /requisitions/{id}/approve}. {@code LOCKED} only. */
    @Transactional
    public RequisitionDto approve(String requisitionId, CurrentUser actor) {
        RequisitionEntity r = loadForDecision(requisitionId, actor);
        r.decide(RequisitionStatus.APPROVED, actor.userId(), clock.now(), null);
        String decision = "Approved %s (%s, %s) after review.".formatted(
                r.getRequisitionId(), r.getBand(), formatVariance(r));
        audit.record(actor, "REQUISITION_APPROVED", "REQUISITION", r.getRequisitionId(), decision);
        closeVarianceFlag(r, actor, decision);
        return toDto(r);
    }

    /**
     * {@code POST /requisitions/{id}/reject}. {@code LOCKED} only, and the reason must survive
     * trimming at ten characters — the DB mirrors the floor, so ten spaces would otherwise fail as
     * a constraint violation rather than a field error.
     */
    @Transactional
    public RequisitionDto reject(String requisitionId, RejectRequest body, CurrentUser actor) {
        String reason = body.trimmed();
        if (reason == null || reason.length() < 10) {
            throw ApiException.validation("Request validation failed.",
                    List.of(new ApiError.FieldError("reason",
                            "Must be at least 10 characters.")));
        }

        RequisitionEntity r = loadForDecision(requisitionId, actor);
        r.decide(RequisitionStatus.REJECTED, actor.userId(), clock.now(), reason);
        String decision = "Rejected %s (%s, %s): %s".formatted(
                r.getRequisitionId(), r.getBand(), formatVariance(r), reason);
        audit.record(actor, "REQUISITION_REJECTED", "REQUISITION", r.getRequisitionId(), decision);
        closeVarianceFlag(r, actor, decision);
        return toDto(r);
    }

    /**
     * Closes the audit queue's {@code VARIANCE} flag for this requisition, with the decision as the
     * review note.
     *
     * <p>Submission raises that flag for an {@code ABNORMAL} band (FR-1.13) so the Custodian sees
     * the anomaly beside the other flagged patterns, but docs/HANDOFF.md routes the decision here:
     * the audit queue refuses a direct review of a variance flag and points at this requisition.
     * The decision is therefore what closes it, in the same transaction, so the queue count and the
     * requisition's status can never disagree.
     *
     * <p>A no-op when there is no open flag — a {@code NO_BASELINE} row locks without raising one.
     */
    private void closeVarianceFlag(RequisitionEntity r, CurrentUser actor, String decision) {
        flags.closeOpenFlag(AuditFlagType.VARIANCE, r.getRequisitionId(), actor, decision);
    }

    /**
     * Loads a requisition for a decision and refuses one that is not {@code LOCKED}.
     *
     * <p>Only a locked requisition is awaiting a decision: a processed one was never in the queue,
     * and a decided one is terminal — re-deciding it would overwrite a record the Property Office
     * relies on. §3 enforces status transitions server-side, so this is a 409.
     */
    private RequisitionEntity loadForDecision(String requisitionId, CurrentUser actor) {
        RequisitionEntity r = load(requisitionId, actor);
        if (r.getStatus() != RequisitionStatus.LOCKED) {
            throw ApiException.conflict(ErrorCode.INVALID_STATUS_TRANSITION,
                    "%s is %s; only a LOCKED requisition can be approved or rejected."
                            .formatted(requisitionId, r.getStatus()));
        }
        return r;
    }

    private RequisitionEntity load(String requisitionId, CurrentUser actor) {
        RequisitionEntity r = requisitions.findById(requisitionId)
                .orElseThrow(() -> ApiException.notFound("Requisition", requisitionId));
        if (!actor.canAccessLab(r.getLabId())) {
            throw ApiException.forbidden(ErrorCode.FORBIDDEN,
                    "%s belongs to another lab.".formatted(requisitionId));
        }
        return r;
    }

    // -------------------------------------------------------------------------
    // Lookups and helpers
    // -------------------------------------------------------------------------

    private TermEntity currentTerm() {
        return terms.findFirstByCurrentIsTrue()
                .orElseThrow(() -> new ApiException(HttpStatus.INTERNAL_SERVER_ERROR,
                        ErrorCode.INTERNAL_ERROR, "No current academic term is configured."));
    }

    /**
     * H_base, or zero when this lab has no baseline row for the item. Zero is the FR-1.15
     * no-baseline case, which is exactly how a first-time item should be treated.
     */
    private BigDecimal baselineVolume(String labId, String itemId, String termId) {
        return baselines.findByLabIdAndItemIdAndTermId(labId, itemId, termId)
                .map(LabItemBaselineEntity::getBaselineVolume)
                .orElse(BigDecimal.ZERO);
    }

    private BigDecimal priorTermVolume(String labId, String itemId, String termId) {
        return baselines.findByLabIdAndItemIdAndTermId(labId, itemId, termId)
                .map(LabItemBaselineEntity::getCurrentTermVolume)
                .orElse(BigDecimal.ZERO);
    }

    /**
     * Parses the {@code status} filter. An unknown token is a caller error, not an empty page:
     * silently returning nothing for {@code status=PENDING} would read as "no locked requisitions"
     * and hide a flagged queue.
     */
    private static RequisitionStatus parseStatus(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        try {
            return RequisitionStatus.valueOf(status.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw ApiException.validation("Request validation failed.",
                    List.of(new ApiError.FieldError("status",
                            "Must be one of PROCESSED, LOCKED, APPROVED, REJECTED.")));
        }
    }

    /**
     * Allocates {@code RQ-<sequence>}, continuing the prototype's {@code RQ-1021} numbering.
     *
     * <p>Numbered from the highest sequence present, decided and rejected rows included, so a
     * number is never reused: these are the document numbers the lab and the Property Office refer
     * to. Concurrent submissions collide on the primary key rather than silently sharing a number.
     */
    private String nextRequisitionId() {
        Integer highest = requisitions.highestSequence();
        return "RQ-" + ((highest == null ? 1000 : highest) + 1);
    }

    private RequisitionDto toDto(RequisitionEntity r) {
        return RequisitionDto.from(r, items.findById(r.getItemId())
                .map(ItemEntity::getName)
                .orElse(r.getItemId()));
    }

    private static String describeSubmission(RequisitionEntity r, ItemEntity item) {
        return "%s requested %d %s of %s. H_base %s, expected %s at week %d of %d, current %s, V %s. Band %s, status %s."
                .formatted(r.getLabId(), r.getQuantity(), r.getUnit(), item.getName(),
                        r.getBaselineVolume(), text(r.getExpectedVolume()), r.getWeeksElapsed(),
                        r.getWeeksInTerm(), r.getCurrentTermVolume(), formatVariance(r),
                        r.getBand(), r.getStatus());
    }

    /** V as the UI shows it, with an em dash for the no-baseline case. */
    private static String formatVariance(RequisitionEntity r) {
        return r.getVariancePercent() == null ? "V —" : "V " + r.getVariancePercent() + "%";
    }

    private static String text(BigDecimal value) {
        return value == null ? "—" : value.toPlainString();
    }
}
