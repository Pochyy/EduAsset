package edu.cit.eduasset.common.entity;

import edu.cit.eduasset.common.enums.AuditFlagType;
import edu.cit.eduasset.common.enums.FlagSeverity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;

@Entity
@Table(name = "audit_flags")
public class AuditFlagEntity {

    @Id
    private String id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private AuditFlagType type;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private FlagSeverity severity;

    @Column(nullable = false)
    private String title;

    @Column(name = "entity_id", nullable = false)
    private String entityId;

    @Column
    private String meta;

    @Column(nullable = false)
    private String detail;

    @Column(nullable = false)
    private boolean reviewed;

    @Column(name = "review_note")
    private String reviewNote;

    @Column(name = "reviewed_by")
    private String reviewedBy;

    @Column(name = "reviewed_at")
    private OffsetDateTime reviewedAt;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    public AuditFlagEntity() {}

    public AuditFlagEntity(String id, AuditFlagType type, FlagSeverity severity, String title,
                           String entityId, String meta, String detail) {
        this.id = id;
        this.type = type;
        this.severity = severity;
        this.title = title;
        this.entityId = entityId;
        this.meta = meta;
        this.detail = detail;
        this.reviewed = false;
        this.createdAt = OffsetDateTime.now();
    }

    public String getId() { return id; }
    public AuditFlagType getType() { return type; }
    public FlagSeverity getSeverity() { return severity; }
    public String getTitle() { return title; }
    public String getEntityId() { return entityId; }
    public String getMeta() { return meta; }
    public String getDetail() { return detail; }
    public boolean isReviewed() { return reviewed; }
}
