package edu.cit.eduasset.maintenance;

import edu.cit.eduasset.common.AuditLogService;
import edu.cit.eduasset.common.CurrentUser;
import edu.cit.eduasset.common.enums.HealthState;
import edu.cit.eduasset.common.enums.IncidentType;
import edu.cit.eduasset.common.enums.WorkOrderStatus;
import edu.cit.eduasset.common.error.ApiError;
import edu.cit.eduasset.common.error.ApiException;
import edu.cit.eduasset.common.error.ErrorCode;
import edu.cit.eduasset.common.time.AppClock;
import edu.cit.eduasset.units.StorageService;
import edu.cit.eduasset.units.UnitQueryService;
import edu.cit.eduasset.units.UnitSnapshot;
import edu.cit.eduasset.units.UnitStatusService;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

/**
 * {@code POST /incidents} (API-CONTRACT section 7, FR-3.10 / FR-3.11).
 *
 * <p><b>What a report does</b>, by type and the recurring flag:
 * <pre>
 *                       incident row   work order            health
 *   DEFECT / JAM            yes          -                     -
 *   BROKEN                  yes        TICKET_DISPATCHED       -
 *   any type, recurring     yes        TICKET_DISPATCHED     OPERATIONAL -&gt; NEEDS_MAINTENANCE
 * </pre>
 * The recurring row is FR-3.11 as the contract states it. A non-recurring BROKEN report also opens
 * a work order because the Report Incident screen promises "Inspection by staff (repair or retire)"
 * for it, and inspection is what a work order is. A one-off defect or jam is "logged in asset
 * history" and goes no further.
 *
 * <p><b>One open work order per unit.</b> When the unit already has a work order that is not
 * {@code CLOSED_*}, the incident joins it rather than opening a second. The seed's
 * {@code WIL-PRN-02} shows why: a recurring jam already has {@code WO-0031} dispatched, and a
 * second report of the same jam should add evidence to that ticket, not duplicate it.
 *
 * <p><b>Health.</b> Changed only through {@link UnitStatusService#changeHealth}, and only from
 * {@code OPERATIONAL}. A unit already {@code NEEDS_MAINTENANCE} or {@code UNDER_REPAIR} is left as it
 * is: the service rejects the no-op and there is no edge back from {@code UNDER_REPAIR}.
 *
 * <p><b>Refusals</b>, all before the photo is uploaded:
 * <ul>
 *   <li>400 for missing or invalid fields, including the photo.
 *   <li>400 on {@code recurring} for a consumable: it has no health state
 *       ({@code NOT_APPLICABLE}) to put into maintenance. A one-off report on a consumable is fine.
 *   <li>404 for an unknown unit; 403 when the unit is not in the reporter's lab, which includes
 *       units in central storage.
 *   <li>409 for a retired or condemned unit.
 * </ul>
 *
 * <p><b>Transactions.</b> The upload to Supabase happens before the database transaction, so a
 * slow or failed upload never holds a row lock, and a storage failure ({@code 503}) writes
 * nothing. The reverse case, a database failure after a successful upload, leaves an orphan object
 * in the bucket; nothing references it, so it is harmless and can be cleaned up later.
 */
@Service
public class IncidentService {

    private static final Logger log = LoggerFactory.getLogger(IncidentService.class);

    static final int DESCRIPTION_MIN = 10;
    static final int DESCRIPTION_MAX = 2000;
    static final int TITLE_WORDS = 5;

    private final UnitQueryService units;
    private final UnitStatusService unitStatus;
    private final StorageService storage;
    private final AuditLogService auditLog;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final AppClock clock;

    IncidentService(UnitQueryService units, UnitStatusService unitStatus, StorageService storage,
                    AuditLogService auditLog, JdbcTemplate jdbc, PlatformTransactionManager txManager,
                    AppClock clock) {
        this.units = units;
        this.unitStatus = unitStatus;
        this.storage = storage;
        this.auditLog = auditLog;
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(txManager);
        this.clock = clock;
    }

    /** The validated form fields. */
    record Report(String assetId, IncidentType type, boolean recurring, String description) {
    }

    public IncidentDto report(String assetId, String type, Boolean recurring, String description,
                              MultipartFile photo, CurrentUser actor) {
        Report report = validate(assetId, type, recurring, description, photo);

        // Checked here to refuse before uploading, and again under the row lock in record().
        requireReportable(units.snapshot(report.assetId()), report, actor);

        String photoPath = storage.upload(photo, "incidents", photo.getOriginalFilename());

        IncidentDto saved = tx.execute(status -> record(report, photoPath, actor));
        return withPhotoUrl(saved, photoPath);
    }

    // -------------------------------------------------------------------------

    private IncidentDto record(Report report, String photoPath, CurrentUser actor) {
        // Lock the unit first so two reports on the same unit serialise: the second sees the
        // first one's health change and work order instead of racing it.
        jdbc.queryForObject("SELECT asset_id FROM units WHERE asset_id = ? FOR UPDATE",
                String.class, report.assetId());
        UnitSnapshot unit = units.snapshot(report.assetId());
        // Re-check everything, lab access included: the unit may have moved during the upload.
        requireReportable(unit, report, actor);

        OffsetDateTime now = clock.now();
        String incidentId = nextId("incidents", "incident_id", "INC-", 4);

        String workOrderId = null;
        boolean created = false;
        if (report.recurring() || report.type() == IncidentType.BROKEN) {
            workOrderId = openWorkOrderFor(report.assetId());
            if (workOrderId == null) {
                workOrderId = nextId("work_orders", "work_order_id", "WO-", 4);
                jdbc.update("""
                        INSERT INTO work_orders (work_order_id, asset_id, title, description, status, reported_at)
                        VALUES (?, ?, ?, ?, ?, ?)
                        """, workOrderId, report.assetId(), title(report), report.description(),
                        WorkOrderStatus.TICKET_DISPATCHED.name(), now);
                created = true;
                auditLog.record(actor, "WORK_ORDER_CREATED", "WORK_ORDER", workOrderId,
                        "Ticket dispatched for " + report.assetId() + " from incident " + incidentId);
            }
        }

        jdbc.update("""
                INSERT INTO incidents (incident_id, asset_id, type, recurring, description, photo_path,
                                       work_order_id, reported_by, reported_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, incidentId, report.assetId(), report.type().name(), report.recurring(),
                report.description(), photoPath, workOrderId, actor.userId(), now);

        String summary = summary(incidentId, report, workOrderId, created);
        jdbc.update("""
                INSERT INTO unit_history (asset_id, event, actor_id, actor_name, detail, at)
                VALUES (?, 'INCIDENT_REPORTED', ?, ?, ?, ?)
                """, report.assetId(), actor.userId(), actor.name(), summary, now);
        auditLog.record(actor, "INCIDENT_REPORTED", "UNIT", report.assetId(),
                summary + ". " + report.description());

        HealthState health = unit.healthState();
        if (report.recurring() && health == HealthState.OPERATIONAL) {
            unitStatus.changeHealth(report.assetId(), HealthState.NEEDS_MAINTENANCE, actor,
                    "Recurring " + report.type().name().toLowerCase(Locale.ROOT) + ", incident " + incidentId
                            + (workOrderId == null ? "" : ", work order " + workOrderId));
            health = HealthState.NEEDS_MAINTENANCE;
        }

        return new IncidentDto(incidentId, report.assetId(), report.type(), report.recurring(),
                report.description(), workOrderId, created, health, actor.name(), now, null);
    }

    /** The unit's open work order, or null. Open means any status that is not {@code CLOSED_*}. */
    private String openWorkOrderFor(String assetId) {
        List<String> open = jdbc.queryForList("""
                SELECT work_order_id FROM work_orders
                 WHERE asset_id = ? AND status NOT IN ('CLOSED_REPAIRED', 'CLOSED_REPLACED')
                 ORDER BY reported_at DESC, work_order_id DESC
                 LIMIT 1
                """, String.class, assetId);
        return open.isEmpty() ? null : open.get(0);
    }

    /**
     * Allocates the next {@code <prefix><n>} ID, continuing the seed's numbering ({@code WO-0031}
     * becomes {@code WO-0032}). The transaction-scoped advisory lock serialises allocation per table,
     * so two concurrent reports cannot pick the same number; it is released at commit or rollback.
     */
    private String nextId(String table, String column, String prefix, int width) {
        // table is one of this class's own constants, never request input.
        jdbc.execute("SELECT pg_advisory_xact_lock(hashtext('" + table + "'))");
        Integer highest = jdbc.queryForObject(
                "SELECT max(CAST(substring(" + column + " FROM '^" + prefix + "([0-9]+)$') AS integer)) FROM " + table,
                Integer.class);
        int next = (highest == null ? 0 : highest) + 1;
        return prefix + String.format("%0" + width + "d", next);
    }

    private void requireReportable(UnitSnapshot unit, Report report, CurrentUser actor) {
        if (!actor.canAccessLab(unit.labId())) {
            throw ApiException.forbidden(ErrorCode.FORBIDDEN,
                    "%s is not in your lab.".formatted(unit.assetId()));
        }
        if (unit.isTerminal()) {
            throw ApiException.conflict(ErrorCode.CONFLICT,
                    "%s is %s and cannot take an incident report.".formatted(unit.assetId(),
                            unit.healthState() == HealthState.CONDEMNED_BER ? "condemned" : "retired"));
        }
        if (report.recurring() && unit.healthState() == HealthState.NOT_APPLICABLE) {
            throw ApiException.validation("Request validation failed.", List.of(new ApiError.FieldError(
                    "recurring", "Consumables have no maintenance state. Report it as a one-off incident.")));
        }
    }

    private static Report validate(String assetId, String type, Boolean recurring, String description,
                                   MultipartFile photo) {
        List<ApiError.FieldError> errors = new ArrayList<>();
        String asset = assetId == null ? "" : assetId.trim().toUpperCase(Locale.ROOT);
        if (asset.isEmpty()) {
            errors.add(new ApiError.FieldError("assetId", "Required."));
        }
        IncidentType incidentType = null;
        if (type == null || type.isBlank()) {
            errors.add(new ApiError.FieldError("type", "Required."));
        } else {
            try {
                incidentType = IncidentType.valueOf(type.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                errors.add(new ApiError.FieldError("type", "Must be one of DEFECT, JAM, BROKEN."));
            }
        }
        String text = description == null ? "" : description.trim();
        if (text.length() < DESCRIPTION_MIN) {
            errors.add(new ApiError.FieldError("description",
                    "Must be at least " + DESCRIPTION_MIN + " characters."));
        } else if (text.length() > DESCRIPTION_MAX) {
            errors.add(new ApiError.FieldError("description",
                    "Must be at most " + DESCRIPTION_MAX + " characters."));
        }
        if (photo == null || photo.isEmpty()) {
            errors.add(new ApiError.FieldError("photo", "Attach a photo of the item's condition."));
        }
        if (!errors.isEmpty()) {
            throw ApiException.validation("Request validation failed.", errors);
        }
        return new Report(asset, incidentType, Boolean.TRUE.equals(recurring), text);
    }

    /** The first few words of the description, capitalised, as the Report Incident screen does. */
    static String title(Report report) {
        String[] words = report.description().split("\\s+");
        String joined = String.join(" ", java.util.Arrays.copyOf(words, Math.min(words.length, TITLE_WORDS)));
        String title = joined.isEmpty() ? report.type().name() + " report"
                : Character.toUpperCase(joined.charAt(0)) + joined.substring(1);
        return title.length() > 160 ? title.substring(0, 160) : title;
    }

    private static String summary(String incidentId, Report report, String workOrderId, boolean created) {
        String kind = report.type().name() + (report.recurring() ? " (recurring)" : "");
        if (workOrderId == null) {
            return "%s reported as %s".formatted(kind, incidentId);
        }
        return "%s reported as %s; work order %s %s".formatted(kind, incidentId, workOrderId,
                created ? "created" : "already open");
    }

    /** Signs the photo for the response. A signing failure must not hide a stored incident. */
    private IncidentDto withPhotoUrl(IncidentDto saved, String photoPath) {
        String url;
        try {
            url = storage.signedUrl(photoPath);
        } catch (ApiException ex) {
            log.warn("Incident {} stored, but its photo could not be signed", saved.incidentId());
            url = null;
        }
        return new IncidentDto(saved.incidentId(), saved.assetId(), saved.type(), saved.recurring(),
                saved.description(), saved.workOrderId(), saved.workOrderCreated(), saved.healthState(),
                saved.reportedBy(), saved.reportedAt(), url);
    }
}
