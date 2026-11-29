package edu.cit.eduasset.audit;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import edu.cit.eduasset.common.entity.AuditFlagEntity;
import edu.cit.eduasset.common.enums.AuditFlagType;
import edu.cit.eduasset.common.enums.FlagSeverity;
import java.time.OffsetDateTime;

/**
 * One row of the audit queue (API-CONTRACT §7). Carries what the Audit Queue screen renders in its
 * tabs: the flag's type and severity, the entity it is attached to, the detail shown when it is
 * opened, when it was raised, and the review once there is one.
 *
 * <p>{@code requisitionId} is present only on a {@code VARIANCE} flag, whose {@code entityId} is
 * the requisition. It is repeated under its own name because the screen uses it to link to
 * Requisition Review, where that flag is actually decided (docs/HANDOFF.md), rather than opening a
 * review dialog the queue would refuse.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonPropertyOrder({"id", "type", "severity", "title", "entityId", "requisitionId", "meta",
        "detail", "createdAt", "reviewed", "reviewNote", "reviewedBy", "reviewedAt"})
public record AuditFlagDto(
        String id,
        AuditFlagType type,
        FlagSeverity severity,
        String title,
        String entityId,
        String requisitionId,
        String meta,
        String detail,
        OffsetDateTime createdAt,
        boolean reviewed,
        String reviewNote,
        String reviewedBy,
        OffsetDateTime reviewedAt) {

    static AuditFlagDto from(AuditFlagEntity f) {
        return new AuditFlagDto(
                f.getId(), f.getType(), f.getSeverity(), f.getTitle(), f.getEntityId(),
                requisitionIdOf(f), f.getMeta(), f.getDetail(), f.getCreatedAt(),
                f.isReviewed(), f.getReviewNote(), f.getReviewedBy(), f.getReviewedAt());
    }

    /** A VARIANCE flag is raised against a requisition, so its entity ID <em>is</em> that ID. */
    private static String requisitionIdOf(AuditFlagEntity f) {
        return f.getType() == AuditFlagType.VARIANCE ? f.getEntityId() : null;
    }
}
