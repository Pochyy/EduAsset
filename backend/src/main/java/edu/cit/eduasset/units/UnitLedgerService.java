package edu.cit.eduasset.units;

import com.fasterxml.jackson.databind.JsonNode;
import edu.cit.eduasset.common.AuditLogService;
import edu.cit.eduasset.common.CurrentUser;
import edu.cit.eduasset.common.PageResponse;
import edu.cit.eduasset.common.enums.InventoryStatus;
import edu.cit.eduasset.common.enums.Role;
import edu.cit.eduasset.common.enums.ItemCategory;
import edu.cit.eduasset.common.error.ApiError;
import edu.cit.eduasset.common.error.ApiException;
import edu.cit.eduasset.common.time.AppClock;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The Master Ledger endpoints of API-CONTRACT section 7: list, detail, the custodian's
 * {@code PATCH} and the QR reprint.
 *
 * <p><b>Lab scoping.</b> Lab users see only units in their own lab, and no history.
 *
 * <p>None of these touch a unit's status, health or slot, so none of them go through
 * {@link UnitStatusService}. {@code PATCH} writes {@code units.serial_number} and
 * {@code items.require_one_to_one} directly, and those two columns are in no CHECK constraint. If a
 * later field here ever changes status or health, route it through {@link UnitStatusService}
 * instead.
 */
@Service
public class UnitLedgerService {

    static final int SERIAL_MAX = 80;

    private static final Set<String> PATCH_FIELDS = Set.of("serialNumber", "requireOneToOne");

    private final UnitLedgerQuery query;
    private final JdbcTemplate jdbc;
    private final AuditLogService auditLog;
    private final AppClock clock;

    UnitLedgerService(UnitLedgerQuery query, JdbcTemplate jdbc, AuditLogService auditLog, AppClock clock) {
        this.query = query;
        this.jdbc = jdbc;
        this.auditLog = auditLog;
        this.clock = clock;
    }

    /**
     * {@code GET /units}. {@code category} and {@code inventoryStatus} are enum tokens, matched
     * case-insensitively; an unknown token is a field error rather than a silent empty page.
     */
    @Transactional(readOnly = true)
    public PageResponse<UnitDto> list(String q, String category, String inventoryStatus,
                                      Integer page, Integer size, CurrentUser actor) {
        List<ApiError.FieldError> errors = new ArrayList<>();
        ItemCategory categoryFilter = parse(ItemCategory.class, "category", category, errors);
        InventoryStatus statusFilter = parse(InventoryStatus.class, "inventoryStatus", inventoryStatus, errors);
        if (!errors.isEmpty()) {
            throw ApiException.validation("Request validation failed.", errors);
        }
        Pageable pageable = PageResponse.pageable(page, size, Sort.by("assetId"));
        if (isLabUser(actor) && actor.labId() == null) {
            // Fail closed: a lab account with no lab must never fall through to "every lab".
            return new PageResponse<>(List.of(), pageable.getPageNumber(), pageable.getPageSize(), 0, 0);
        }
        String text = q == null || q.isBlank() ? null : q.trim();

        UnitLedgerQuery.Filter filter = new UnitLedgerQuery.Filter(text, categoryFilter, statusFilter,
                isLabUser(actor) ? actor.labId() : null);
        long total = query.count(filter);
        List<UnitDto> rows = total == 0
                ? List.of()
                : query.page(filter, (int) pageable.getOffset(), pageable.getPageSize());
        int totalPages = (int) ((total + pageable.getPageSize() - 1) / pageable.getPageSize());
        return new PageResponse<>(rows, pageable.getPageNumber(), pageable.getPageSize(), total, totalPages);
    }

    /**
     * {@code GET /units/{assetId}}: the row plus its history, oldest first.
     *
     * <p>A lab user gets 404, not 403, for a unit outside their lab, including one in central
     * storage, so the endpoint cannot be used to probe which asset IDs exist elsewhere. Lab users
     * also get no {@code history}; see {@link UnitDetailDto}.
     */
    @Transactional(readOnly = true)
    public UnitDetailDto detail(String assetId, CurrentUser actor) {
        UnitDto unit = query.find(assetId).orElseThrow(() -> ApiException.notFound("Unit", assetId));
        if (isLabUser(actor)) {
            if (unit.labId() == null || !unit.labId().equals(actor.labId())) {
                throw ApiException.notFound("Unit", assetId);
            }
            return new UnitDetailDto(unit, null);
        }
        return new UnitDetailDto(unit, query.history(assetId));
    }

    /**
     * Lab assistants and managers are scoped to their own lab (the rule
     * {@code GET /labs/{labId}/inventory} and {@code GET /work-orders} apply). Central roles see
     * every lab and central storage.
     */
    private static boolean isLabUser(CurrentUser actor) {
        return actor.role() == Role.LAB_ASSISTANT || actor.role() == Role.LAB_MANAGER;
    }

    /**
     * {@code PATCH /units/{assetId}} (API-CONTRACT section 7). The body may name
     * {@code serialNumber}, {@code requireOneToOne}, or both; nothing else.
     *
     * <ul>
     *   <li>{@code serialNumber} absent leaves the serial alone. {@code null} or a blank string
     *       clears it. Otherwise it is trimmed and at most {@value #SERIAL_MAX} characters.
     *   <li>{@code requireOneToOne} sets {@code items.require_one_to_one}. It is an item-level flag,
     *       the one the frontend toggles as {@code openItem.requireOneToOne}, so changing it from one
     *       unit changes it for every unit of that item. The history entry lands on the unit the
     *       custodian edited; the audit entry is against the {@code ITEM}.
     * </ul>
     *
     * <p>A field set to the value it already holds writes nothing, so a form that resends
     * unchanged fields does not fill the history with no-op entries.
     */
    @Transactional
    public UnitDetailDto update(String assetId, JsonNode body, CurrentUser actor) {
        Patch patch = parsePatch(body);

        List<Current> locked = jdbc.query("""
                SELECT u.serial_number, u.item_id, i.require_one_to_one
                  FROM units u
                  JOIN items i ON i.item_id = u.item_id
                 WHERE u.asset_id = ?
                   FOR UPDATE OF u, i
                """, (rs, n) -> new Current(rs.getString("serial_number"), rs.getString("item_id"),
                rs.getBoolean("require_one_to_one")), assetId);
        if (locked.isEmpty()) {
            throw ApiException.notFound("Unit", assetId);
        }
        String currentSerial = locked.get(0).serial();
        String itemId = locked.get(0).itemId();
        boolean currentOneToOne = locked.get(0).oneToOne();

        if (patch.serialPresent() && !Objects.equals(patch.serial(), currentSerial)) {
            jdbc.update("""
                    UPDATE units
                       SET serial_number = ?, updated_at = ?, version = version + 1
                     WHERE asset_id = ?
                    """, patch.serial(), clock.now(), assetId);
            String message = patch.serial() == null
                    ? "Serial number cleared (was " + currentSerial + ")"
                    : currentSerial == null
                            ? "Serial number set to " + patch.serial()
                            : "Serial number changed from " + currentSerial + " to " + patch.serial();
            writeHistory(assetId, "SERIAL_UPDATED", actor, message);
            auditLog.record(actor, "UNIT_SERIAL_UPDATED", "UNIT", assetId, message);
        }

        if (patch.oneToOne() != null && patch.oneToOne() != currentOneToOne) {
            jdbc.update("""
                    UPDATE items
                       SET require_one_to_one = ?, updated_at = ?
                     WHERE item_id = ?
                    """, patch.oneToOne(), clock.now(), itemId);
            String message = (patch.oneToOne() ? "1-to-1 turnover now required" : "1-to-1 turnover no longer required")
                    + " for item " + itemId;
            writeHistory(assetId, "ONE_TO_ONE_UPDATED", actor, message);
            auditLog.record(actor, "ITEM_ONE_TO_ONE_UPDATED", "ITEM", itemId,
                    message + " (changed from unit " + assetId + ")");
        }

        return detail(assetId, actor);
    }

    /**
     * {@code POST /units/{assetId}/reprint-qr}: returns the label's content and records the
     * reprint in the unit's history and the audit log. Allowed for a retired or condemned unit too:
     * it keeps its asset ID and QR payload (API-CONTRACT section 7), and a lost label on a
     * condemned unit still needs replacing so a later rescan is caught.
     */
    @Transactional
    public QrLabelDto reprintQr(String assetId, CurrentUser actor) {
        UnitDto unit = query.find(assetId).orElseThrow(() -> ApiException.notFound("Unit", assetId));
        String message = "QR label reprinted";
        writeHistory(assetId, "QR_REPRINTED", actor, message);
        auditLog.record(actor, "UNIT_QR_REPRINTED", "UNIT", assetId, message);
        return new QrLabelDto(unit.assetId(), unit.qrPayload(), unit.itemName(), unit.serialNumber(),
                unit.location());
    }

    // -------------------------------------------------------------------------

    private record Patch(boolean serialPresent, String serial, Boolean oneToOne) {
    }

    private record Current(String serial, String itemId, boolean oneToOne) {
    }

    private static Patch parsePatch(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw ApiException.validation("Request validation failed.",
                    List.of(new ApiError.FieldError("body", "Must be a JSON object.")));
        }
        List<ApiError.FieldError> errors = new ArrayList<>();
        for (Iterator<String> names = body.fieldNames(); names.hasNext(); ) {
            String name = names.next();
            if (!PATCH_FIELDS.contains(name)) {
                errors.add(new ApiError.FieldError(name, "Cannot be changed here."));
            }
        }

        boolean serialPresent = body.has("serialNumber");
        String serial = null;
        if (serialPresent) {
            JsonNode node = body.get("serialNumber");
            if (node.isNull()) {
                serial = null;
            } else if (!node.isTextual()) {
                errors.add(new ApiError.FieldError("serialNumber", "Must be a string or null."));
            } else {
                String trimmed = node.asText().trim();
                if (trimmed.length() > SERIAL_MAX) {
                    errors.add(new ApiError.FieldError("serialNumber",
                            "Must be at most " + SERIAL_MAX + " characters."));
                }
                serial = trimmed.isEmpty() ? null : trimmed;
            }
        }

        Boolean oneToOne = null;
        if (body.has("requireOneToOne")) {
            JsonNode node = body.get("requireOneToOne");
            if (!node.isBoolean()) {
                errors.add(new ApiError.FieldError("requireOneToOne", "Must be true or false."));
            } else {
                oneToOne = node.booleanValue();
            }
        }

        if (errors.isEmpty() && !serialPresent && oneToOne == null) {
            errors.add(new ApiError.FieldError("body", "Name serialNumber, requireOneToOne, or both."));
        }
        if (!errors.isEmpty()) {
            throw ApiException.validation("Request validation failed.", errors);
        }
        return new Patch(serialPresent, serial, oneToOne);
    }

    private void writeHistory(String assetId, String event, CurrentUser actor, String detail) {
        jdbc.update("""
                INSERT INTO unit_history (asset_id, event, actor_id, actor_name, detail, at)
                VALUES (?, ?, ?, ?, ?, ?)
                """, assetId, event, actor.userId(), actor.name(), detail, clock.now());
    }

    private static <E extends Enum<E>> E parse(Class<E> type, String field, String value,
                                               List<ApiError.FieldError> errors) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Enum.valueOf(type, value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            List<String> allowed = new ArrayList<>();
            for (E constant : type.getEnumConstants()) {
                allowed.add(constant.name());
            }
            errors.add(new ApiError.FieldError(field, "Must be one of " + String.join(", ", allowed) + "."));
            return null;
        }
    }
}
