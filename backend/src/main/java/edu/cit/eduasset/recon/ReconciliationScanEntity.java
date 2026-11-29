package edu.cit.eduasset.recon;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;

/**
 * One QR code read during a reconciliation walk ({@code reconciliation_scans} in V1).
 *
 * <p>{@code assetId} is deliberately <b>not</b> a foreign key to {@code units}, and that is the
 * point of the table: an ID that matches no unit at all is exactly the kind of thing a walk is
 * meant to surface, so it has to be storable. The same reason it cannot be an FK is why
 * {@code POST /{id}/scans} accepts an unknown ID with a 200 and reports it as unexpected at
 * finish, rather than 404-ing the person holding the scanner.
 *
 * <p>{@code UNIQUE (session_id, asset_id)} in the schema makes scans idempotent per session. The
 * service checks for the duplicate first so the 409 can name the asset, but the index is the
 * guarantee.
 */
@Entity
@Table(name = "reconciliation_scans")
public class ReconciliationScanEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    private Long id;

    @Column(name = "session_id", nullable = false, updatable = false)
    private String sessionId;

    @Column(name = "asset_id", nullable = false, updatable = false)
    private String assetId;

    @Column(name = "scanned_by", nullable = false, updatable = false)
    private String scannedBy;

    @Column(name = "at", nullable = false, updatable = false)
    private OffsetDateTime at;

    protected ReconciliationScanEntity() {
    }

    ReconciliationScanEntity(String sessionId, String assetId, String scannedBy,
                             OffsetDateTime at) {
        this.sessionId = sessionId;
        this.assetId = assetId;
        this.scannedBy = scannedBy;
        this.at = at;
    }

    public Long getId() { return id; }
    public String getSessionId() { return sessionId; }
    public String getAssetId() { return assetId; }
    public String getScannedBy() { return scannedBy; }
    public OffsetDateTime getAt() { return at; }
}
