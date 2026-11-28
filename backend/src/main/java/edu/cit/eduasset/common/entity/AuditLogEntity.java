package edu.cit.eduasset.common.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;

@Entity
@Table(name = "audit_log")
public class AuditLogEntity {

    @Id
    private String id;

    @Column(name = "at", nullable = false)
    private OffsetDateTime at;

    @Column(name = "actor_id", nullable = false)
    private String actorId;

    @Column(name = "actor_name", nullable = false)
    private String actorName;

    @Column(nullable = false)
    private String account;

    @Column(nullable = false)
    private String action;

    @Column(name = "entity_type", nullable = false)
    private String entityType;

    @Column(name = "entity_id", nullable = false)
    private String entityId;

    @Column
    private String detail;

    public AuditLogEntity() {}

    public AuditLogEntity(String id, OffsetDateTime at, String actorId, String actorName,
                          String account, String action, String entityType, String entityId,
                          String detail) {
        this.id = id;
        this.at = at;
        this.actorId = actorId;
        this.actorName = actorName;
        this.account = account;
        this.action = action;
        this.entityType = entityType;
        this.entityId = entityId;
        this.detail = detail;
    }

    public String getId() { return id; }
    public OffsetDateTime getAt() { return at; }
    public String getActorId() { return actorId; }
    public String getActorName() { return actorName; }
    public String getAccount() { return account; }
    public String getAction() { return action; }
    public String getEntityType() { return entityType; }
    public String getEntityId() { return entityId; }
    public String getDetail() { return detail; }
}
