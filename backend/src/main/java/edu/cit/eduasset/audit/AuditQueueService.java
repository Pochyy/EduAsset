package edu.cit.eduasset.audit;

import edu.cit.eduasset.auth.entity.UserEntity;
import edu.cit.eduasset.auth.repository.UserRepository;
import edu.cit.eduasset.common.AuditLogService;
import edu.cit.eduasset.common.CurrentUser;
import edu.cit.eduasset.common.PageResponse;
import edu.cit.eduasset.common.entity.AuditFlagEntity;
import edu.cit.eduasset.common.enums.AuditFlagType;
import edu.cit.eduasset.common.error.ApiError;
import edu.cit.eduasset.common.error.ApiException;
import edu.cit.eduasset.common.error.ErrorCode;
import edu.cit.eduasset.common.repository.AuditFlagRepository;
import edu.cit.eduasset.common.time.AppClock;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The audit queue: API-CONTRACT §7 {@code /audit-flags}, the Custodian's list of flagged patterns
 * and the review that closes each one.
 *
 * <p>Flags are created by the modules that detect the pattern (a rejected replacement, a retired
 * re-scan, a reconciliation discrepancy) through {@code AuditFlagService}. This service only reads
 * them and records reviews, so the detection rules stay with the module that owns them.
 *
 * <p>Reviews are append-once. A reviewed flag is the record of who cleared a pattern and what they
 * found, so a second review is a 409 rather than an overwrite, and every review writes an audit
 * entry in the same transaction — a rollback must take the log entry with it, because
 * {@code audit_log} is append-only and cannot be tidied afterwards.
 */
@Service
public class AuditQueueService {

    /** §7, mirrored by the {@code audit_flags} CHECK constraint. */
    private static final int MIN_NOTE_LENGTH = 10;

    private final AuditFlagRepository flags;
    private final AuditLogService audit;
    private final AppClock clock;
    private final UserRepository users;

    AuditQueueService(AuditFlagRepository flags, AuditLogService audit, AppClock clock,
                      UserRepository users) {
        this.flags = flags;
        this.audit = audit;
        this.clock = clock;
        this.users = users;
    }

    /** Reviewer display names. There are a handful of accounts, so one read per request is fine. */
    private java.util.function.Function<String, String> reviewerNames() {
        Map<String, String> byId = new java.util.HashMap<>();
        for (UserEntity user : users.findAll()) byId.put(user.getId(), user.getName());
        return id -> byId.getOrDefault(id, id);
    }

    /**
     * {@code GET /audit-flags?type=&reviewed=&page=&size=}, newest first — the order the queue's
     * tabs render, and the order a Custodian works through them.
     */
    @Transactional(readOnly = true)
    public PageResponse<AuditFlagDto> list(String type, Boolean reviewed, Integer page,
                                           Integer size) {
        AuditFlagType filter = parseType(type);
        // createdAt alone is not a total order: flags raised in the same batch (one reconciliation
        // session's discrepancies) share a timestamp, and a page boundary falling inside such a
        // group would drop or repeat rows. The ID breaks the tie.
        Pageable pageable = PageResponse.pageable(page, size,
                Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by(Sort.Direction.DESC, "id")));
        var names = reviewerNames();
        return PageResponse.of(flags.findPage(filter, reviewed, pageable),
                flag -> AuditFlagDto.from(flag, names));
    }

    /** {@code GET /audit-flags/{id}}. */
    @Transactional(readOnly = true)
    public AuditFlagDto get(String flagId) {
        return AuditFlagDto.from(load(flagId), reviewerNames());
    }

    /**
     * {@code POST /audit-flags/{id}/review}: stores the note, the reviewer and the timestamp, and
     * moves the flag to reviewed.
     */
    @Transactional
    public AuditFlagDto review(String flagId, ReviewRequest body, CurrentUser actor) {
        String note = body.trimmed();
        if (note == null || note.length() < MIN_NOTE_LENGTH) {
            throw ApiException.validation("Request validation failed.",
                    List.of(new ApiError.FieldError("note",
                            "Must be at least %d characters.".formatted(MIN_NOTE_LENGTH))));
        }

        AuditFlagEntity flag = load(flagId);

        if (flag.getType() == AuditFlagType.VARIANCE) {
            // docs/HANDOFF.md: "Variance anomalies route to Requisition Review instead." A variance
            // flag is answered by the decision on its locked requisition, not by a note here, and
            // that decision closes the flag (AuditFlagService#closeOpenFlag). Reviewing it here
            // would clear the queue entry while leaving the requisition undecided. The requisition
            // ID travels in the body so the client can send the Custodian straight to it.
            throw new ApiException(HttpStatus.CONFLICT,
                    ErrorCode.VARIANCE_REVIEWED_IN_REQUISITIONS,
                    "Variance flag %s is decided in Requisition Review on %s, not the audit queue."
                            .formatted(flag.getId(), flag.getEntityId()),
                    Map.of("requisitionId", flag.getEntityId()));
        }

        if (flag.isReviewed()) {
            throw ApiException.conflict(ErrorCode.CONFLICT,
                    "Flag %s was already reviewed by %s on %s."
                            .formatted(flag.getId(), flag.getReviewedBy(), flag.getReviewedAt()));
        }

        flag.review(actor.userId(), clock.now(), note);
        audit.record(actor, "AUDIT_FLAG_REVIEWED", "AUDIT_FLAG", flag.getId(),
                "Reviewed %s flag on %s: %s".formatted(flag.getType(), flag.getEntityId(), note));
        return AuditFlagDto.from(flag, reviewerNames());
    }

    private AuditFlagEntity load(String flagId) {
        return flags.findById(flagId)
                .orElseThrow(() -> ApiException.notFound("Audit flag", flagId));
    }

    /**
     * Parses the {@code type} filter. An unknown token is a caller error, not an empty page:
     * silently returning nothing for {@code type=VARIANCES} would read as "no variance anomalies"
     * and hide a tab's worth of flags.
     */
    private static AuditFlagType parseType(String type) {
        if (type == null || type.isBlank()) {
            return null;
        }
        try {
            return AuditFlagType.valueOf(type.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw ApiException.validation("Request validation failed.",
                    List.of(new ApiError.FieldError("type", "Must be one of %s."
                            .formatted(String.join(", ", names())))));
        }
    }

    private static String[] names() {
        AuditFlagType[] values = AuditFlagType.values();
        String[] names = new String[values.length];
        for (int i = 0; i < values.length; i++) {
            names[i] = values[i].name();
        }
        return names;
    }
}
