package edu.cit.eduasset.turnover;

import edu.cit.eduasset.common.enums.InventoryStatus;
import edu.cit.eduasset.common.enums.TurnoverExceptionType;
import edu.cit.eduasset.common.enums.TurnoverStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.OffsetDateTime;

/**
 * One 1-to-1 turnover: the unit leaving a machine slot, the unit going in, and where that exchange
 * has got to (API-CONTRACT §6, {@code turnovers} in V1).
 *
 * <p>Two shapes share this row. A <b>normal</b> turnover starts {@code AWAITING_SCAN} with an
 * {@code oldAssetId}, and the scan fills in {@code oldStatus}. An <b>exception</b>
 * (FR-2.10) starts {@code AWAITING_APPROVAL} with no old unit at all, because there was nothing in
 * the slot to return — it carries an {@code exceptionType} and a required {@code exceptionReason}
 * instead, which the DB's own
 * {@code CHECK (exception_type IS NULL OR char_length(exception_reason) > 0)} keeps honest. Both
 * end {@code RELEASED}.
 *
 * <p>{@code machineId}, {@code itemId} and {@code location} are denormalised from the slot and the
 * incoming unit at creation and never recomputed: the turnover is the record of an exchange as it
 * stood, and a machine later moved to another room must not rewrite the history of the exchange.
 */
@Entity
@Table(name = "turnovers")
public class TurnoverEntity {

    @Id
    @Column(name = "turnover_id", nullable = false, updatable = false)
    private String turnoverId;

    @Column(name = "machine_id", nullable = false, updatable = false)
    private String machineId;

    @Column(name = "slot_id", nullable = false, updatable = false)
    private String slotId;

    @Column(name = "item_id", nullable = false, updatable = false)
    private String itemId;

    @Column(name = "location", nullable = false, updatable = false)
    private String location;

    @Column(name = "old_asset_id", updatable = false)
    private String oldAssetId;

    @Enumerated(EnumType.STRING)
    @Column(name = "old_status")
    private InventoryStatus oldStatus;

    @Column(name = "new_asset_id", nullable = false, updatable = false)
    private String newAssetId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private TurnoverStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "exception_type", updatable = false)
    private TurnoverExceptionType exceptionType;

    @Column(name = "exception_reason", updatable = false)
    private String exceptionReason;

    @Column(name = "requested_by", updatable = false)
    private String requestedBy;

    @Column(name = "requested_at", nullable = false, updatable = false)
    private OffsetDateTime requestedAt;

    @Column(name = "scanned_at")
    private OffsetDateTime scannedAt;

    @Column(name = "approved_by")
    private String approvedBy;

    @Column(name = "approved_at")
    private OffsetDateTime approvedAt;

    @Version
    @Column(name = "version", nullable = false)
    private int version;

    protected TurnoverEntity() {
    }

    private TurnoverEntity(String turnoverId, String machineId, String slotId, String itemId,
                           String location, String oldAssetId, String newAssetId,
                           TurnoverStatus status, TurnoverExceptionType exceptionType,
                           String exceptionReason, String requestedBy, OffsetDateTime requestedAt) {
        this.turnoverId = turnoverId;
        this.machineId = machineId;
        this.slotId = slotId;
        this.itemId = itemId;
        this.location = location;
        this.oldAssetId = oldAssetId;
        this.newAssetId = newAssetId;
        this.status = status;
        this.exceptionType = exceptionType;
        this.exceptionReason = exceptionReason;
        this.requestedBy = requestedBy;
        this.requestedAt = requestedAt;
    }

    /**
     * A normal turnover against an occupied slot: the lab must scan {@code oldAssetId} out before
     * the custodian can release the new unit ({@code POST /turnovers}).
     */
    static TurnoverEntity awaitingScan(String turnoverId, MachineSlotEntity slot, String itemId,
                                       String location, String oldAssetId, String newAssetId,
                                       String requestedBy, OffsetDateTime at) {
        return new TurnoverEntity(turnoverId, slot.getMachineId(), slot.getSlotId(), itemId,
                location, oldAssetId, newAssetId, TurnoverStatus.AWAITING_SCAN, null, null,
                requestedBy, at);
    }

    /**
     * A first-install or defective-on-arrival exception: there is no unit to scan out, so it goes
     * straight to the custodian with the lab's reason attached
     * ({@code POST /turnovers/exceptions}). For a defective-on-arrival exception
     * {@code defectiveAssetId} names the unit that arrived defective (SRS v1.0 FR-2.10); it is kept
     * as the old unit and retired when the custodian approves.
     */
    static TurnoverEntity awaitingApproval(String turnoverId, MachineSlotEntity slot, String itemId,
                                           String location, String defectiveAssetId,
                                           String newAssetId, TurnoverExceptionType exceptionType,
                                           String reason, String requestedBy, OffsetDateTime at) {
        return new TurnoverEntity(turnoverId, slot.getMachineId(), slot.getSlotId(), itemId,
                location, defectiveAssetId, newAssetId, TurnoverStatus.AWAITING_APPROVAL,
                exceptionType, reason, requestedBy, at);
    }

    /** Records that the defective-on-arrival unit was set to RETIRED on approval (FR-2.10). */
    void defectiveRetired() {
        this.oldStatus = InventoryStatus.RETIRED;
    }

    /** Records a matched scan: the old unit's new status, and the move to READY_TO_APPROVE. */
    void scanned(InventoryStatus returnedAs, OffsetDateTime at) {
        this.oldStatus = returnedAs;
        this.status = TurnoverStatus.READY_TO_APPROVE;
        this.scannedAt = at;
    }

    /** Records the custodian's release. */
    void released(String approvedBy, OffsetDateTime at) {
        this.status = TurnoverStatus.RELEASED;
        this.approvedBy = approvedBy;
        this.approvedAt = at;
    }

    /** True when this row is a first-install / defective-on-arrival exception (FR-2.10). */
    public boolean isException() {
        return exceptionType != null;
    }

    public String getTurnoverId() {
        return turnoverId;
    }

    public String getMachineId() {
        return machineId;
    }

    public String getSlotId() {
        return slotId;
    }

    public String getItemId() {
        return itemId;
    }

    public String getLocation() {
        return location;
    }

    public String getOldAssetId() {
        return oldAssetId;
    }

    public InventoryStatus getOldStatus() {
        return oldStatus;
    }

    public String getNewAssetId() {
        return newAssetId;
    }

    public TurnoverStatus getStatus() {
        return status;
    }

    public TurnoverExceptionType getExceptionType() {
        return exceptionType;
    }

    public String getExceptionReason() {
        return exceptionReason;
    }

    public String getRequestedBy() {
        return requestedBy;
    }

    public OffsetDateTime getRequestedAt() {
        return requestedAt;
    }

    public OffsetDateTime getScannedAt() {
        return scannedAt;
    }

    public String getApprovedBy() {
        return approvedBy;
    }

    public OffsetDateTime getApprovedAt() {
        return approvedAt;
    }
}
