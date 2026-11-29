package edu.cit.eduasset.turnover;

import edu.cit.eduasset.common.enums.ReturnCondition;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;

/**
 * One scan attempt against a turnover, matched or not ({@code turnover_scans} in V1).
 *
 * <p>Every attempt is kept, which is the point: FR-2.06 wants the mismatched scans as much as the
 * good ones, so a lab repeatedly presenting the wrong cartridge leaves a trail.
 * {@code scannedAssetId} is deliberately not a foreign key — a mismatch may be an ID that belongs
 * to no unit at all.
 */
@Entity
@Table(name = "turnover_scans")
public class TurnoverScanEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    private Long id;

    @Column(name = "turnover_id", nullable = false, updatable = false)
    private String turnoverId;

    @Column(name = "scanned_asset_id", nullable = false, updatable = false)
    private String scannedAssetId;

    @Enumerated(EnumType.STRING)
    @Column(name = "return_condition", updatable = false)
    private ReturnCondition returnCondition;

    @Column(name = "matched", nullable = false, updatable = false)
    private boolean matched;

    @Column(name = "actor_id", nullable = false, updatable = false)
    private String actorId;

    @Column(name = "at", nullable = false, updatable = false)
    private OffsetDateTime at;

    protected TurnoverScanEntity() {
    }

    private TurnoverScanEntity(String turnoverId, String scannedAssetId,
                               ReturnCondition returnCondition, boolean matched, String actorId,
                               OffsetDateTime at) {
        this.turnoverId = turnoverId;
        this.scannedAssetId = scannedAssetId;
        this.returnCondition = returnCondition;
        this.matched = matched;
        this.actorId = actorId;
        this.at = at;
    }

    /** The scanned unit was the one in the slot; it is on its way out. */
    static TurnoverScanEntity matched(String turnoverId, String assetId,
                                      ReturnCondition returnCondition, String actorId,
                                      OffsetDateTime at) {
        return new TurnoverScanEntity(turnoverId, assetId, returnCondition, true, actorId, at);
    }

    /** The scanned unit was not the one in the slot; issuance stays locked (FR-2.06). */
    static TurnoverScanEntity mismatched(String turnoverId, String assetId,
                                         ReturnCondition returnCondition, String actorId,
                                         OffsetDateTime at) {
        return new TurnoverScanEntity(turnoverId, assetId, returnCondition, false, actorId, at);
    }

    public Long getId() {
        return id;
    }

    public String getTurnoverId() {
        return turnoverId;
    }

    public String getScannedAssetId() {
        return scannedAssetId;
    }

    public ReturnCondition getReturnCondition() {
        return returnCondition;
    }

    public boolean isMatched() {
        return matched;
    }

    public String getActorId() {
        return actorId;
    }

    public OffsetDateTime getAt() {
        return at;
    }
}
