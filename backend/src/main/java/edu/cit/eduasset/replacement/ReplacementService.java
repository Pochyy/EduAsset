package edu.cit.eduasset.replacement;

import edu.cit.eduasset.common.AuditFlagService;
import edu.cit.eduasset.common.AuditLogService;
import edu.cit.eduasset.common.CurrentUser;
import edu.cit.eduasset.common.enums.AuditFlagType;
import edu.cit.eduasset.common.enums.FlagSeverity;
import edu.cit.eduasset.common.enums.HealthState;
import edu.cit.eduasset.common.enums.InventoryStatus;
import edu.cit.eduasset.common.enums.Role;
import edu.cit.eduasset.common.error.ApiError;
import edu.cit.eduasset.common.error.ApiException;
import edu.cit.eduasset.common.error.ErrorCode;
import edu.cit.eduasset.common.time.AppClock;
import edu.cit.eduasset.demand.IssuanceService;
import edu.cit.eduasset.demand.NewIssuance;
import edu.cit.eduasset.replacement.ReplacementDtos.Candidate;
import edu.cit.eduasset.replacement.ReplacementDtos.NewReplacementRequest;
import edu.cit.eduasset.replacement.ReplacementDtos.ReplacementDto;
import edu.cit.eduasset.replacement.ReplacementDtos.Rule;
import edu.cit.eduasset.replacement.ReplacementDtos.Verification;
import edu.cit.eduasset.units.StorageService;
import edu.cit.eduasset.units.UnitQueryService;
import edu.cit.eduasset.units.UnitSnapshot;
import edu.cit.eduasset.units.UnitStatusService;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * Verified replacement (SDD Transaction 3.4; FR-3.18 to FR-3.25).
 *
 * <p>Flow: request ({@code DRAFT}) → scan the old unit ({@code OLD_UNIT_VERIFIED}) → verify the new
 * unit against the four rules → submit with both photos and a named second approver
 * ({@code PENDING_SECOND_APPROVAL}) → the second approver confirms ({@code COMPLETED}), or the
 * attempt is rejected ({@code REJECTED}).
 *
 * <p><b>The four rules</b> (FR-3.21, FR-3.22), checked at verify-new and again at confirm, because
 * either unit can change in between:
 * <ol>
 *   <li>{@code OLD_RETIRED}: the old unit was scanned and is in use (it is retired on completion),
 *       already retired, or under repair (it stays in repair, FR-3.20);</li>
 *   <li>{@code NEW_UNUSED}: the new unit is the same item, {@code IN_STOCK}, never issued;</li>
 *   <li>{@code DELIVERED_AFTER_REQUEST}: its delivery record is dated after the request;</li>
 *   <li>{@code DIFFERENT_ID}: it is not the old unit.</li>
 * </ol>
 * A failed rule is {@code 422 REPLACEMENT_RULE_FAILED} (SDD section 6.2), one field error per rule.
 *
 * <p><b>Integrity flags</b> (FR-3.25), raised before the second approver decides:
 * {@code DUPLICATE_REPLACEMENT} (the new unit is already the new unit of another live replacement),
 * {@code UNIT_AGE} (the "new" unit was delivered before the unit it replaces),
 * {@code RETIRED_RESCAN} (a retired unit's QR code scanned in place of the old unit), and
 * {@code REJECTED_REPLACEMENT} on every rejection.
 */
@Service
public class ReplacementService {

    static final String RULE_FAILED = "REPLACEMENT_RULE_FAILED";
    private static final Set<String> PHOTO_TYPES = Set.of("image/jpeg", "image/png");
    private static final long MAX_PHOTO_BYTES = 5L * 1024 * 1024;

    private final JdbcTemplate jdbc;
    private final UnitQueryService units;
    private final UnitStatusService status;
    private final IssuanceService issuances;
    private final AuditFlagService flags;
    private final AuditLogService audit;
    private final StorageService storage;
    private final AppClock clock;

    ReplacementService(JdbcTemplate jdbc, UnitQueryService units, UnitStatusService status,
                       IssuanceService issuances, AuditFlagService flags, AuditLogService audit,
                       StorageService storage, AppClock clock) {
        this.jdbc = jdbc;
        this.units = units;
        this.status = status;
        this.issuances = issuances;
        this.flags = flags;
        this.audit = audit;
        this.storage = storage;
        this.clock = clock;
    }

    // -------------------------------------------------------------------------
    // Reads
    // -------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<ReplacementDto> list(String statusFilter) {
        String sql = SELECT + (statusFilter == null || statusFilter.isBlank() ? "" : " WHERE r.status = ?")
                + " ORDER BY r.requested_at DESC, r.replacement_id DESC";
        return statusFilter == null || statusFilter.isBlank()
                ? jdbc.query(sql, (rs, n) -> map(rs))
                : jdbc.query(sql, (rs, n) -> map(rs), statusFilter.trim().toUpperCase(Locale.ROOT));
    }

    @Transactional(readOnly = true)
    public ReplacementDto get(String id) {
        List<ReplacementDto> found = jdbc.query(SELECT + " WHERE r.replacement_id = ?", (rs, n) -> map(rs), id);
        if (found.isEmpty()) {
            throw ApiException.notFound("Replacement", id);
        }
        return found.get(0);
    }

    /** FR-3.19, FR-3.21: IN_STOCK, never-issued units of the same item, delivered after the request. */
    @Transactional(readOnly = true)
    public List<Candidate> candidates(String requestId) {
        Map<String, Object> request = row(requestId, false);
        String oldItem = units.snapshot((String) request.get("old_asset_id")).itemId();
        LocalDate requestDate = date(timestamp(request.get("requested_at")));
        return jdbc.query("""
                SELECT u.asset_id, u.item_id, i.name, u.delivery_record_id, d.delivered_on, u.location
                  FROM units u
                  JOIN items i ON i.item_id = u.item_id
                  JOIN delivery_records d ON d.delivery_record_id = u.delivery_record_id
                 WHERE u.item_id = ? AND u.asset_id <> ? AND u.inventory_status = 'IN_STOCK'
                   AND NOT u.issued_ever AND d.delivered_on > ?
                 ORDER BY d.delivered_on, u.asset_id
                """, (rs, n) -> new Candidate(rs.getString("asset_id"), rs.getString("item_id"), rs.getString("name"),
                rs.getString("delivery_record_id"), rs.getDate("delivered_on").toLocalDate(), rs.getString("location")),
                oldItem, request.get("old_asset_id"), requestDate);
    }

    // -------------------------------------------------------------------------
    // Flow
    // -------------------------------------------------------------------------

    @Transactional
    public ReplacementDto create(NewReplacementRequest body, CurrentUser actor) {
        UnitSnapshot old = units.snapshot(body.oldAssetId().trim().toUpperCase(Locale.ROOT));
        if (old.inventoryStatus() == InventoryStatus.IN_STOCK) {
            throw ApiException.conflict(ErrorCode.CONFLICT, old.assetId() + " is IN_STOCK; only a unit that was in use is replaced.");
        }
        String id = nextId();
        OffsetDateTime now = clock.now();
        jdbc.update("""
                INSERT INTO replacements (replacement_id, old_asset_id, reason, requester_id, requester_name, status, requested_at)
                VALUES (?, ?, ?, ?, ?, 'DRAFT', ?)
                """, id, old.assetId(), body.reason().trim(), actor.userId(), actor.name(), now);
        audit.record(actor, "REPLACEMENT_REQUESTED", "REPLACEMENT", id,
                "Replacement of %s requested: %s".formatted(old.assetId(), body.reason().trim()));
        return get(id);
    }

    /**
     * The old unit must be the one scanned; otherwise 409 OLD_UNIT_MISMATCH. The mismatch is logged
     * (and a retired unit's scan flagged) without being rolled back by the 409.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public ReplacementDto scanOld(String id, String scanned, CurrentUser actor) {
        Map<String, Object> r = row(id, true);
        requireStatus(r, "DRAFT", "OLD_UNIT_VERIFIED");
        String oldId = (String) r.get("old_asset_id");
        String assetId = scanned.trim().toUpperCase(Locale.ROOT);
        if (!assetId.equals(oldId)) {
            audit.record(actor, "REPLACEMENT_OLD_SCAN_MISMATCH", "REPLACEMENT", id,
                    "Scanned %s, but the unit being replaced is %s.".formatted(assetId, oldId));
            retiredRescan(assetId, id);
            throw ApiException.conflict(ErrorCode.OLD_UNIT_MISMATCH,
                    "That is not the unit being replaced. Scan %s.".formatted(oldId));
        }
        jdbc.update("UPDATE replacements SET status = 'OLD_UNIT_VERIFIED', old_verified_at = ?, version = version + 1 WHERE replacement_id = ?",
                clock.now(), id);
        audit.record(actor, "REPLACEMENT_OLD_VERIFIED", "REPLACEMENT", id, oldId + " scanned and verified.");
        return get(id);
    }

    /**
     * Runs the four rules and records the new unit when they pass. The age and duplicate flags are
     * raised whenever the proposed unit exists, pass or fail, and survive a 422: the attempt is
     * exactly what the audit queue needs to see (FR-3.25), so a refusal must not roll them back.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public Verification verifyNew(String id, String newAssetId, CurrentUser actor) {
        Map<String, Object> r = row(id, true);
        requireStatus(r, "OLD_UNIT_VERIFIED");
        String newId = newAssetId.trim().toUpperCase(Locale.ROOT);
        Verification check = rules(r, newId);
        if (!newId.equals(r.get("old_asset_id")) && newUnit(newId) != null) {
            raiseIntegrityFlags(id, (String) r.get("old_asset_id"), newId);
        }
        if (!check.valid()) {
            String failed = check.rules().stream().filter(rule -> !rule.passed())
                    .map(Rule::code).reduce((x, y) -> x + ", " + y).orElse("");
            audit.record(actor, "REPLACEMENT_RULES_FAILED", "REPLACEMENT", id, newId + " failed: " + failed);
            // The refused attempt itself goes to the audit queue (FR-3.22, FR-3.25). The request
            // stays open so the custodian can offer a valid unit; reject() is for ending it.
            String reasons = check.rules().stream().filter(rule -> !rule.passed())
                    .map(Rule::note).reduce((x, y) -> x + " " + y).orElse("");
            String entity = newId.length() > 40 ? newId.substring(0, 40) : newId;
            flags.create(AuditFlagType.REJECTED_REPLACEMENT, FlagSeverity.HIGH, "Replacement rejected: " + entity,
                    entity, "%s · %s · %s".formatted(id, date(clock.now()), actor.name()),
                    "%s was offered as the new unit for %s (%s) and refused: %s".formatted(
                            entity, r.get("old_asset_id"), id, reasons.isBlank() ? failed : reasons));
            throw ruleFailure(check);
        }
        jdbc.update("UPDATE replacements SET new_asset_id = ?, version = version + 1 WHERE replacement_id = ?", newId, id);
        audit.record(actor, "REPLACEMENT_NEW_VERIFIED", "REPLACEMENT", id, newId + " passed the four replacement rules.");
        return check;
    }

    /** FR-3.23: both photos and a named second approver who is not the submitter. */
    @Transactional
    public ReplacementDto submit(String id, MultipartFile oldPhoto, MultipartFile newPhoto, String secondApproverId,
                                 CurrentUser actor) {
        Map<String, Object> r = row(id, true);
        requireStatus(r, "OLD_UNIT_VERIFIED");
        String newId = (String) r.get("new_asset_id");
        if (newId == null) {
            throw ApiException.conflict(ErrorCode.CONFLICT, "Verify the new unit before submitting.");
        }
        List<ApiError.FieldError> errors = new ArrayList<>();
        checkPhoto(oldPhoto, "oldPhoto", errors);
        checkPhoto(newPhoto, "newPhoto", errors);
        if (secondApproverId == null || secondApproverId.isBlank()) {
            errors.add(new ApiError.FieldError("secondApproverId", "Choose the second approver."));
        }
        if (!errors.isEmpty()) {
            throw ApiException.validation("Request validation failed.", errors);
        }
        String approver = secondApproverId.trim();
        if (approver.equals(actor.userId())) {
            throw field("secondApproverId", "The second approver must be a different person from the one who submits.");
        }
        List<String> role = jdbc.queryForList("SELECT role FROM users WHERE id = ? AND active", String.class, approver);
        if (role.isEmpty() || !Role.SECOND_APPROVER.name().equals(role.get(0))) {
            throw field("secondApproverId", "Must be an active second approver.");
        }
        Verification check = rules(r, newId);
        if (!check.valid()) {
            throw ruleFailure(check);
        }

        String folder = "replacements";
        String oldPath = storage.upload(oldPhoto, folder, oldPhoto.getOriginalFilename());
        String newPath = storage.upload(newPhoto, folder, newPhoto.getOriginalFilename());
        jdbc.update("""
                INSERT INTO replacement_evidence (replacement_id, kind, storage_path, file_name, uploaded_by)
                VALUES (?, 'OLD_PHOTO', ?, ?, ?), (?, 'NEW_PHOTO', ?, ?, ?)
                """, id, oldPath, name(oldPhoto), actor.userId(), id, newPath, name(newPhoto), actor.userId());
        jdbc.update("""
                UPDATE replacements SET status = 'PENDING_SECOND_APPROVAL', submitted_by = ?, submitted_at = ?,
                                        second_approver_id = ?, version = version + 1
                 WHERE replacement_id = ?
                """, actor.userId(), clock.now(), approver, id);
        audit.record(actor, "REPLACEMENT_SUBMITTED", "REPLACEMENT", id,
                "%s -> %s submitted with both photos for second approval by %s.".formatted(r.get("old_asset_id"), newId, approver));
        return get(id);
    }

    /** FR-3.20, FR-3.23: the named second approver, never the submitter, completes it. */
    @Transactional
    public ReplacementDto confirm(String id, CurrentUser actor) {
        Map<String, Object> r = row(id, true);
        requireStatus(r, "PENDING_SECOND_APPROVAL");
        if (actor.userId().equals(r.get("submitted_by"))) {
            throw new ApiException(HttpStatus.FORBIDDEN, ErrorCode.FORBIDDEN,
                    "The person who submitted cannot also confirm (two-person rule).");
        }
        if (!actor.userId().equals(r.get("second_approver_id"))) {
            throw new ApiException(HttpStatus.FORBIDDEN, ErrorCode.FORBIDDEN,
                    "Only the named second approver can confirm this replacement.");
        }
        String oldId = (String) r.get("old_asset_id");
        String newId = (String) r.get("new_asset_id");
        Verification check = rules(r, newId);
        if (!check.valid()) {
            throw ruleFailure(check);
        }

        UnitSnapshot old = units.snapshot(oldId);
        String detail = "Replacement %s confirmed by %s".formatted(id, actor.name());
        String oldOutcome;
        if (old.healthState() == HealthState.UNDER_REPAIR) {
            oldOutcome = "stays UNDER_REPAIR (sent to repair, FR-3.15)";
        } else if (old.inventoryStatus() == InventoryStatus.RETIRED) {
            oldOutcome = "was already RETIRED";
        } else if (old.slotId() != null) {
            status.transitionOutOfSlot(oldId, InventoryStatus.RETIRED, actor, detail + ": replaced by " + newId);
            oldOutcome = "set to RETIRED";
        } else {
            status.transition(oldId, InventoryStatus.RETIRED, actor, detail + ": replaced by " + newId);
            oldOutcome = "set to RETIRED";
        }

        status.transition(newId, InventoryStatus.IN_USE, actor, detail + ": replaces " + oldId);
        jdbc.update("UPDATE units SET lab_id = ?, location = ? WHERE asset_id = ?", old.labId(), old.location(), newId);
        issuances.record(NewIssuance.replacement(units.snapshot(newId).itemId(), newId), old.labId(), actor);
        OffsetDateTime now = clock.now();
        jdbc.update("""
                UPDATE replacements SET status = 'COMPLETED', verified_by = ?, completed_at = ?, version = version + 1
                 WHERE replacement_id = ?
                """, actor.userId(), now, id);
        jdbc.update("""
                UPDATE work_orders SET status = 'CLOSED_REPLACED', closed_at = ?
                 WHERE asset_id = ? AND status NOT IN ('CLOSED_REPAIRED', 'CLOSED_REPLACED')
                """, now, oldId);
        audit.record(actor, "REPLACEMENT_COMPLETED", "REPLACEMENT", id,
                "%s %s; %s is IN_USE at %s. Verified by %s.".formatted(oldId, oldOutcome, newId, old.location(), actor.name()));
        return get(id);
    }

    /** Logs a rejected attempt and flags it (FR-3.22, FR-3.25). */
    @Transactional
    public ReplacementDto reject(String id, String reason, CurrentUser actor) {
        Map<String, Object> r = row(id, true);
        requireStatus(r, "DRAFT", "OLD_UNIT_VERIFIED", "PENDING_SECOND_APPROVAL");
        jdbc.update("UPDATE replacements SET status = 'REJECTED', rejected_reason = ?, version = version + 1 WHERE replacement_id = ?",
                reason.trim(), id);
        String newId = (String) r.get("new_asset_id");
        String key = newId != null ? newId : (String) r.get("old_asset_id");
        flags.create(AuditFlagType.REJECTED_REPLACEMENT, FlagSeverity.MEDIUM,
                "Replacement rejected: " + key, key, id + " · " + date(clock.now()),
                "%s (replacing %s) was rejected: %s".formatted(id, r.get("old_asset_id"), reason.trim()));
        audit.record(actor, "REPLACEMENT_REJECTED", "REPLACEMENT", id, reason.trim());
        return get(id);
    }

    // -------------------------------------------------------------------------
    // Rules and flags
    // -------------------------------------------------------------------------

    Verification rules(Map<String, Object> r, String newId) {
        String oldId = (String) r.get("old_asset_id");
        boolean oldVerified = r.get("old_verified_at") != null;
        UnitSnapshot old = units.snapshot(oldId);
        boolean oldOk = oldVerified && (old.inventoryStatus() == InventoryStatus.IN_USE
                || old.inventoryStatus() == InventoryStatus.RETIRED || old.healthState() == HealthState.UNDER_REPAIR);
        Rule a = new Rule("OLD_RETIRED", oldOk, !oldVerified ? "Scan the old unit first."
                : oldOk ? oldId + " is " + old.inventoryStatus() + " / " + old.healthState() + "; it is retired or kept in repair on completion."
                : oldId + " is " + old.inventoryStatus() + "; it cannot be the unit being replaced.");

        Map<String, Object> fresh = newUnit(newId);
        boolean exists = fresh != null;
        boolean unused = exists && "IN_STOCK".equals(fresh.get("inventory_status"))
                && !Boolean.TRUE.equals(fresh.get("issued_ever")) && old.itemId().equals(fresh.get("item_id"));
        Rule b = new Rule("NEW_UNUSED", unused, !exists ? newId + " is not in the ledger."
                : !old.itemId().equals(fresh.get("item_id")) ? newId + " is a different item from " + oldId + "."
                : unused ? newId + " is IN_STOCK and has never been issued."
                : "Previously issued unit: " + newId + " is " + fresh.get("inventory_status") + ".");

        LocalDate requestDate = date(timestamp(r.get("requested_at")));
        LocalDate delivered = exists ? (LocalDate) fresh.get("delivered_on") : null;
        boolean after = delivered != null && delivered.isAfter(requestDate);
        Rule c = new Rule("DELIVERED_AFTER_REQUEST", after, delivered == null ? "No delivery record to compare."
                : after ? "Delivered %s, after the request on %s.".formatted(delivered, requestDate)
                : "Delivery record predates the request: delivered %s, requested %s.".formatted(delivered, requestDate));

        boolean different = !newId.equals(oldId);
        Rule d = new Rule("DIFFERENT_ID", different, different ? "Different asset IDs." : "Same asset ID as the old unit.");
        List<Rule> all = List.of(a, b, c, d);
        return new Verification(all.stream().allMatch(Rule::passed), all);
    }

    private void raiseIntegrityFlags(String id, String oldId, String newId) {
        List<String> other = jdbc.queryForList("""
                SELECT replacement_id FROM replacements
                 WHERE new_asset_id = ? AND replacement_id <> ? AND status <> 'REJECTED'
                 ORDER BY requested_at LIMIT 1
                """, String.class, newId, id);
        if (!other.isEmpty()) {
            flags.create(AuditFlagType.DUPLICATE_REPLACEMENT, FlagSeverity.HIGH, "Same asset ID in two replacements",
                    newId, "Detected %s · %s".formatted(date(clock.now()), newId),
                    "%s is the new unit in %s and was also entered in %s. A unit can only replace one other unit."
                            .formatted(newId, other.get(0), id));
        }
        List<Map<String, Object>> dates = jdbc.queryForList("""
                SELECT u.asset_id, d.delivered_on FROM units u
                  JOIN delivery_records d ON d.delivery_record_id = u.delivery_record_id
                 WHERE u.asset_id IN (?, ?)
                """, oldId, newId);
        LocalDate oldDate = null;
        LocalDate newDate = null;
        for (Map<String, Object> row : dates) {
            LocalDate on = ((java.sql.Date) row.get("delivered_on")).toLocalDate();
            if (oldId.equals(row.get("asset_id"))) {
                oldDate = on;
            } else {
                newDate = on;
            }
        }
        if (oldDate != null && newDate != null && newDate.isBefore(oldDate)) {
            long years = ChronoUnit.YEARS.between(newDate, oldDate);
            flags.create(AuditFlagType.UNIT_AGE, FlagSeverity.MEDIUM, "'New' unit older than the unit it replaces",
                    newId, "%s · delivered %s".formatted(newId, newDate),
                    "The proposed replacement was delivered %s, %s before the unit it replaces (%s). Check before the second approver confirms."
                            .formatted(newDate, years >= 1 ? years + " year(s)" : "earlier", oldDate));
        }
    }

    /** FR-3.25: a retired unit's QR code turning up in a replacement scan. */
    private void retiredRescan(String scanned, String replacementId) {
        List<Map<String, Object>> found = jdbc.queryForList(
                "SELECT inventory_status, health_state, location FROM units WHERE asset_id = ?", scanned);
        if (!found.isEmpty() && "RETIRED".equals(found.get(0).get("inventory_status"))) {
            Map<String, Object> u = found.get(0);
            flags.create(AuditFlagType.RETIRED_RESCAN, FlagSeverity.HIGH, "Retired unit scanned again", scanned,
                    "%s · %s".formatted(u.get("location"), u.get("inventory_status")),
                    "%s is %s / %s, but its QR code was scanned during replacement %s. A retired unit can never be issued again."
                            .formatted(scanned, u.get("inventory_status"), u.get("health_state"), replacementId));
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private static final String SELECT = """
            SELECT r.*, sa.name AS approver_name, sb.name AS submitter_name, vb.name AS verifier_name,
                   (SELECT string_agg(e.kind || ':' || e.file_name, ',' ORDER BY e.kind)
                      FROM replacement_evidence e WHERE e.replacement_id = r.replacement_id) AS photos
              FROM replacements r
              LEFT JOIN users sa ON sa.id = r.second_approver_id
              LEFT JOIN users sb ON sb.id = r.submitted_by
              LEFT JOIN users vb ON vb.id = r.verified_by
            """;

    private static ReplacementDto map(java.sql.ResultSet rs) throws java.sql.SQLException {
        String photos = rs.getString("photos");
        return new ReplacementDto(rs.getString("replacement_id"), rs.getString("old_asset_id"),
                rs.getString("new_asset_id"), rs.getString("reason"), rs.getString("requester_name"),
                rs.getString("status"), rs.getObject("requested_at", OffsetDateTime.class),
                rs.getObject("old_verified_at", OffsetDateTime.class), rs.getString("submitter_name"),
                rs.getObject("submitted_at", OffsetDateTime.class), rs.getString("second_approver_id"),
                rs.getString("approver_name"), rs.getString("verifier_name"),
                rs.getObject("completed_at", OffsetDateTime.class), rs.getString("rejected_reason"),
                photos == null ? List.of() : List.of(photos.split(",")));
    }

    private Map<String, Object> row(String id, boolean lock) {
        List<Map<String, Object>> found = jdbc.queryForList(
                "SELECT * FROM replacements WHERE replacement_id = ?" + (lock ? " FOR UPDATE" : ""), id);
        if (found.isEmpty()) {
            throw ApiException.notFound("Replacement", id);
        }
        return found.get(0);
    }

    private Map<String, Object> newUnit(String assetId) {
        List<Map<String, Object>> found = jdbc.queryForList("""
                SELECT u.item_id, u.inventory_status, u.issued_ever, d.delivered_on
                  FROM units u JOIN delivery_records d ON d.delivery_record_id = u.delivery_record_id
                 WHERE u.asset_id = ?
                """, assetId);
        if (found.isEmpty()) {
            return null;
        }
        Map<String, Object> row = found.get(0);
        row.put("delivered_on", ((java.sql.Date) row.get("delivered_on")).toLocalDate());
        return row;
    }

    private static void requireStatus(Map<String, Object> r, String... allowed) {
        String current = (String) r.get("status");
        for (String s : allowed) {
            if (s.equals(current)) {
                return;
            }
        }
        throw ApiException.conflict(ErrorCode.CONFLICT,
                "%s is %s; this step needs %s.".formatted(r.get("replacement_id"), current, String.join(" or ", allowed)));
    }

    private static ApiException ruleFailure(Verification check) {
        List<ApiError.FieldError> failed = new ArrayList<>();
        for (Rule rule : check.rules()) {
            if (!rule.passed()) {
                failed.add(new ApiError.FieldError(rule.code(), rule.note()));
            }
        }
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, RULE_FAILED,
                "The new unit fails the replacement rules: " + failed.get(0).message(),
                Map.of("rules", check.rules()), failed);
    }

    private static void checkPhoto(MultipartFile photo, String field, List<ApiError.FieldError> errors) {
        if (photo == null || photo.isEmpty()) {
            errors.add(new ApiError.FieldError(field, "Attach the " + (field.startsWith("old") ? "old" : "new") + " unit photo."));
        } else if (photo.getContentType() == null || !PHOTO_TYPES.contains(photo.getContentType().toLowerCase(Locale.ROOT))) {
            errors.add(new ApiError.FieldError(field, "Must be a JPEG or PNG image."));
        } else if (photo.getSize() > MAX_PHOTO_BYTES) {
            errors.add(new ApiError.FieldError(field, "Must be at most 5 MB."));
        }
    }

    private static String name(MultipartFile photo) {
        String n = photo.getOriginalFilename();
        return n == null || n.isBlank() ? "photo" : (n.length() > 200 ? n.substring(0, 200) : n);
    }

    /** A timestamptz read through queryForList comes back as java.sql.Timestamp. */
    private OffsetDateTime timestamp(Object value) {
        return value instanceof OffsetDateTime odt ? odt
                : ((java.sql.Timestamp) value).toInstant().atZone(clock.zone()).toOffsetDateTime();
    }

    private LocalDate date(OffsetDateTime at) {
        return at.atZoneSameInstant(clock.zone()).toLocalDate();
    }

    private String nextId() {
        jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtext('replacements'))");
        Integer highest = jdbc.queryForObject(
                "SELECT max(CAST(substring(replacement_id FROM '^RR-([0-9]+)$') AS integer)) FROM replacements", Integer.class);
        return "RR-%04d".formatted((highest == null ? 0 : highest) + 1);
    }

    private static ApiException field(String name, String message) {
        return ApiException.validation("Request validation failed.", List.of(new ApiError.FieldError(name, message)));
    }
}
