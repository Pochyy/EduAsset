package edu.cit.eduasset.intake;

import edu.cit.eduasset.common.AuditLogService;
import edu.cit.eduasset.common.CurrentUser;
import edu.cit.eduasset.common.enums.ItemCategory;
import edu.cit.eduasset.common.error.ApiError;
import edu.cit.eduasset.common.error.ApiException;
import edu.cit.eduasset.common.time.AppClock;
import edu.cit.eduasset.demand.ForecastStockService;
import edu.cit.eduasset.demand.policy.PolicyService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Saves a confirmed intake (SDD {@code POST /intake}; FR-3.01, FR-3.07, FR-3.28, FR-4.05 to FR-4.08,
 * FR-4.10). The AI suggestion, when there was one, is only a suggestion: name and category are what
 * staff confirmed, and the quantity is always typed by staff.
 *
 * <p><b>Two branches</b> (FR-4.08, API-CONTRACT section 8):
 * <ul>
 *   <li><b>Lot.</b> A consumable that is not "Require 1-to-1 Return" and whose unit cost is at or
 *       below {@code policy.lotUnitCostCutoff} becomes one {@code consumable_lots} row with the typed
 *       quantity, and no asset IDs or QR codes (FR-3.28).
 *   <li><b>Units.</b> Everything else becomes one {@code IN_STOCK} unit per quantity, each with its
 *       own asset ID and QR payload, linked to the delivery record (FR-3.01, FR-3.03).
 * </ul>
 *
 * <p><b>Asset IDs</b> continue the pattern the item already uses ({@code KB-0154} is followed by
 * {@code KB-0155}, {@code TNR-WIL-2026-003} by {@code TNR-WIL-2026-004}); a new item starts at
 * {@code <CODE>-0001}. Allocation takes a transaction-scoped advisory lock per prefix, so two intakes
 * of the same item cannot pick the same number.
 */
@Service
public class IntakeService {

    static final String DEFAULT_LOCATION = "Property storeroom";
    private static final Pattern NUMBERED = Pattern.compile("^(.*?)(\\d+)$");

    private final JdbcTemplate jdbc;
    private final DeliveryService deliveries;
    private final PolicyService policy;
    private final ForecastStockService forecastStock;
    private final AuditLogService audit;
    private final AppClock clock;

    IntakeService(JdbcTemplate jdbc, DeliveryService deliveries, PolicyService policy,
                  ForecastStockService forecastStock, AuditLogService audit, AppClock clock) {
        this.jdbc = jdbc;
        this.deliveries = deliveries;
        this.policy = policy;
        this.forecastStock = forecastStock;
        this.audit = audit;
        this.clock = clock;
    }

    /** One catalogue item as intake needs it. */
    private record Item(String itemId, String name, ItemCategory category, String unit,
                        BigDecimal unitCost, boolean requireOneToOne) {
    }

    @Transactional
    public IntakeResult save(IntakeRequest body, CurrentUser actor) {
        if (!Boolean.TRUE.equals(body.confirmed())) {
            throw field("confirmed", "Staff must confirm the item before it is saved (FR-4.07).");
        }
        DeliveryRecordDto delivery = deliveries.require(body.deliveryRecordId());
        ItemCategory category = category(body.category());
        String location = body.location() == null || body.location().isBlank()
                ? DEFAULT_LOCATION : body.location().trim();
        int quantity = body.quantity();

        Item item = resolveItem(body, category, actor);
        BigDecimal cost = body.unitCost() != null ? body.unitCost() : item.unitCost();
        boolean lot = item.category() == ItemCategory.CONSUMABLE
                && !item.requireOneToOne()
                && cost != null
                && cost.compareTo(policy.current().lotUnitCostCutoff()) <= 0;

        List<String> serials = cleanSerials(body.serials(), quantity);
        if (lot && serials.stream().anyMatch(s -> s != null)) {
            throw field("serials", "A lot has no per-unit records, so it takes no serial numbers.");
        }

        OffsetDateTime now = clock.now();
        String intakeId = nextId("intake_sessions", "intake_id", "INT-", 4);
        jdbc.update("""
                INSERT INTO intake_sessions (intake_id, delivery_record_id, status, suggested_name,
                                             suggested_category, name, category, item_id, quantity,
                                             location, unit_cost, require_one_to_one, created_by,
                                             created_at, confirmed_by, confirmed_at)
                VALUES (?, ?, 'CONFIRMED', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, intakeId, delivery.deliveryRecordId(), blankToNull(body.suggestedName()),
                knownCategory(body.suggestedCategory()), body.name().trim(), category.name(),
                item.itemId(), quantity, location, cost, item.requireOneToOne(), actor.userId(), now,
                actor.userId(), now);

        IntakeResult result = lot
                ? saveLot(intakeId, item, delivery, quantity, location, actor)
                : saveUnits(intakeId, item, delivery, quantity, location, serials, actor, now);
        forecastStock.adjust(item.itemId(), quantity);
        return result;
    }

    // -------------------------------------------------------------------------
    // Branches
    // -------------------------------------------------------------------------

    private IntakeResult saveUnits(String intakeId, Item item, DeliveryRecordDto delivery, int quantity,
                                   String location, List<String> serials, CurrentUser actor,
                                   OffsetDateTime now) {
        List<String> ids = nextAssetIds(item.itemId(), quantity);
        String health = item.category() == ItemCategory.CONSUMABLE ? "NOT_APPLICABLE" : "OPERATIONAL";
        List<IntakeResult.UnitLabel> labels = new ArrayList<>(quantity);
        for (int i = 0; i < quantity; i++) {
            String assetId = ids.get(i);
            String serial = serials.get(i);
            String qr = "/items/" + assetId;
            jdbc.update("""
                    INSERT INTO units (asset_id, item_id, serial_number, location, inventory_status,
                                       health_state, delivery_record_id, intake_id, qr_payload,
                                       created_at, updated_at)
                    VALUES (?, ?, ?, ?, 'IN_STOCK', ?, ?, ?, ?, ?, ?)
                    """, assetId, item.itemId(), serial, location, health, delivery.deliveryRecordId(),
                    intakeId, qr, now, now);
            jdbc.update("""
                    INSERT INTO unit_history (asset_id, event, actor_id, actor_name, detail, at)
                    VALUES (?, 'RECEIVED', ?, ?, ?, ?)
                    """, assetId, actor.userId(), actor.name(),
                    "Received IN_STOCK from %s (intake %s) at %s".formatted(
                            delivery.deliveryRecordId(), intakeId, location), now);
            labels.add(new IntakeResult.UnitLabel(assetId, qr, serial));
        }
        audit.record(actor, "INTAKE_CONFIRMED", "INTAKE", intakeId,
                "%d unit%s of %s received from %s: %s to %s.".formatted(quantity,
                        quantity == 1 ? "" : "s", item.name(), delivery.deliveryRecordId(),
                        ids.get(0), ids.get(quantity - 1)));
        return new IntakeResult(intakeId, delivery.deliveryRecordId(), item.itemId(), item.name(),
                item.category().name(), "UNITS", labels, null);
    }

    private IntakeResult saveLot(String intakeId, Item item, DeliveryRecordDto delivery, int quantity,
                                 String location, CurrentUser actor) {
        LocalDate today = clock.today();
        String prefix = "LOT-%s-%d-".formatted(item.itemId(), today.getYear());
        lock("lot:" + prefix);
        Integer highest = jdbc.queryForObject("""
                SELECT max(CAST(substr(lot_id, ?) AS integer)) FROM consumable_lots
                 WHERE starts_with(lot_id, ?) AND substr(lot_id, ?) ~ '^[0-9]+$'
                """, Integer.class, prefix.length() + 1, prefix, prefix.length() + 1);
        String lotId = prefix + "%03d".formatted((highest == null ? 0 : highest) + 1);
        jdbc.update("""
                INSERT INTO consumable_lots (lot_id, item_id, delivery_record_id, qty_received,
                                             qty_on_hand, location, received_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, lotId, item.itemId(), delivery.deliveryRecordId(), quantity, quantity, location, today);
        jdbc.update("UPDATE intake_sessions SET lot_id = ? WHERE intake_id = ?", lotId, intakeId);
        audit.record(actor, "LOT_RECEIVED", "LOT", lotId,
                "%d %s of %s received from %s as lot %s (intake %s); no per-unit QR codes.".formatted(
                        quantity, item.unit(), item.name(), delivery.deliveryRecordId(), lotId, intakeId));
        return new IntakeResult(intakeId, delivery.deliveryRecordId(), item.itemId(), item.name(),
                item.category().name(), "LOT", List.of(),
                new IntakeResult.Lot(lotId, item.itemId(), delivery.deliveryRecordId(), quantity,
                        quantity, location, today));
    }

    // -------------------------------------------------------------------------
    // Item
    // -------------------------------------------------------------------------

    /** The existing item (by ID, then by name), or a new one. */
    private Item resolveItem(IntakeRequest body, ItemCategory category, CurrentUser actor) {
        Item item = null;
        if (body.itemId() != null && !body.itemId().isBlank()) {
            item = findItem("item_id = ?", body.itemId().trim().toUpperCase(Locale.ROOT));
            if (item == null) {
                throw ApiException.notFound("Item", body.itemId());
            }
        }
        if (item == null) {
            item = findItem("lower(name) = lower(?)", body.name().trim());
        }
        if (body.requireOneToOne() != null && body.requireOneToOne() && category.isDurable()) {
            throw field("requireOneToOne", "Only consumables are returned 1-to-1.");
        }
        if (item == null) {
            return createItem(body, category, actor);
        }

        if (item.category().isDurable() != category.isDurable()) {
            throw field("category", "%s is registered as %s.".formatted(item.name(), item.category()));
        }
        if (body.requireOneToOne() != null && body.requireOneToOne() != item.requireOneToOne()) {
            jdbc.update("UPDATE items SET require_one_to_one = ?, updated_at = ? WHERE item_id = ?",
                    body.requireOneToOne(), clock.now(), item.itemId());
            audit.record(actor, "ITEM_ONE_TO_ONE_CHANGED", "ITEM", item.itemId(),
                    "Require 1-to-1 Return set to %s at intake.".formatted(body.requireOneToOne()));
            item = new Item(item.itemId(), item.name(), item.category(), item.unit(), item.unitCost(),
                    body.requireOneToOne());
        }
        return item;
    }

    private Item findItem(String where, String value) {
        List<Item> found = jdbc.query("""
                SELECT item_id, name, category, unit, unit_cost, require_one_to_one FROM items WHERE
                """ + where + " ORDER BY item_id LIMIT 1", (rs, n) -> new Item(
                rs.getString("item_id"), rs.getString("name"),
                ItemCategory.valueOf(rs.getString("category")), rs.getString("unit"),
                rs.getBigDecimal("unit_cost"), rs.getBoolean("require_one_to_one")), value);
        return found.isEmpty() ? null : found.get(0);
    }

    private Item createItem(IntakeRequest body, ItemCategory category, CurrentUser actor) {
        String name = body.name().trim();
        String base = slug(name);
        String itemId = base;
        for (int n = 2; Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM items WHERE item_id = ?)", Boolean.class, itemId)); n++) {
            itemId = base + "_" + n;
        }
        String unit = body.unit() == null || body.unit().isBlank() ? "unit" : body.unit().trim();
        boolean oneToOne = Boolean.TRUE.equals(body.requireOneToOne());
        boolean partial = category == ItemCategory.CONSUMABLE
                && name.toLowerCase(Locale.ROOT).matches(".*\\b(filament|spool)\\b.*");
        jdbc.update("""
                INSERT INTO items (item_id, name, category, unit, lead_time_days, safety_buffer_days,
                                   replacement_value, unit_cost, require_one_to_one, partial_return)
                VALUES (?, ?, ?, ?, 21, 7, ?, ?, ?, ?)
                """, itemId, name, category.name(), unit,
                category.isDurable() ? body.unitCost() : null, body.unitCost(), oneToOne, partial);
        audit.record(actor, "ITEM_CREATED", "ITEM", itemId,
                "%s (%s, counted per %s) added to the catalogue at intake.".formatted(name, category, unit));
        return new Item(itemId, name, category, unit, body.unitCost(), oneToOne);
    }

    /** {@code Keyboard (USB) wired} becomes {@code KEYBOARD_USB_WIRED}, at most 24 characters. */
    static String slug(String name) {
        String s = name.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]+", "_").replaceAll("^_+|_+$", "");
        if (s.length() > 24) {
            s = s.substring(0, 24).replaceAll("_+$", "");
        }
        return s.isEmpty() ? "ITEM" : s;
    }

    // -------------------------------------------------------------------------
    // Asset IDs
    // -------------------------------------------------------------------------

    /**
     * The next {@code count} asset IDs for the item: its most-used numbered prefix (ignoring the
     * {@code DEMO-} stock the dev seed adds), continuing after the highest number in use under it.
     */
    List<String> nextAssetIds(String itemId, int count) {
        Map<String, int[]> prefixes = new LinkedHashMap<>(); // prefix -> {count, width}
        for (String id : jdbc.queryForList("""
                SELECT asset_id FROM units WHERE item_id = ? ORDER BY created_at DESC, asset_id DESC
                """, String.class, itemId)) {
            Matcher m = NUMBERED.matcher(id);
            if (!m.matches() || m.group(1).isEmpty() || m.group(1).startsWith("DEMO")) {
                continue;
            }
            int[] stats = prefixes.computeIfAbsent(m.group(1), k -> new int[2]);
            stats[0]++;
            stats[1] = Math.max(stats[1], m.group(2).length());
        }
        String prefix = null;
        int width = 4;
        for (Map.Entry<String, int[]> e : prefixes.entrySet()) {
            if (prefix == null || e.getValue()[0] > prefixes.get(prefix)[0]) {
                prefix = e.getKey();
                width = e.getValue()[1];
            }
        }
        if (prefix == null) {
            prefix = itemCode(itemId) + "-";
        }

        lock("asset:" + prefix);
        Integer highest = jdbc.queryForObject("""
                SELECT max(CAST(substr(asset_id, ?) AS integer)) FROM units
                 WHERE starts_with(asset_id, ?) AND substr(asset_id, ?) ~ '^[0-9]+$'
                """, Integer.class, prefix.length() + 1, prefix, prefix.length() + 1);
        int next = (highest == null ? 0 : highest) + 1;
        List<String> ids = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            ids.add(prefix + String.format("%0" + width + "d", next + i));
        }
        return ids;
    }

    /** The code a new item's asset IDs start with: its ID up to the first underscore, 2-6 characters. */
    static String itemCode(String itemId) {
        String first = itemId.split("_")[0];
        return first.length() > 6 ? first.substring(0, 6) : first;
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private void lock(String key) {
        jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtext(?))", key);
    }

    /** {@code INT-0001} … under an advisory lock, like the other human-readable IDs. */
    private String nextId(String table, String column, String prefix, int width) {
        lock(table);
        Integer highest = jdbc.queryForObject(
                "SELECT max(CAST(substring(" + column + " FROM '^" + prefix + "([0-9]+)$') AS integer)) FROM " + table,
                Integer.class);
        return prefix + String.format("%0" + width + "d", (highest == null ? 0 : highest) + 1);
    }

    private static ItemCategory category(String value) {
        try {
            return ItemCategory.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw field("category", "Must be DURABLE, DURABLE_PERIPHERAL or CONSUMABLE.");
        }
    }

    /** The AI's category, kept only if it is on the fixed list (the column has a CHECK). */
    private static String knownCategory(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return ItemCategory.valueOf(value.trim().toUpperCase(Locale.ROOT)).name();
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    /** One serial (or null) per unit; at most 80 characters each; no more serials than units. */
    private static List<String> cleanSerials(List<String> serials, int quantity) {
        if (serials != null && serials.size() > quantity) {
            throw field("serials", "At most one serial per unit (%d).".formatted(quantity));
        }
        List<String> out = new ArrayList<>(quantity);
        for (int i = 0; i < quantity; i++) {
            String s = serials != null && i < serials.size() ? blankToNull(serials.get(i)) : null;
            if (s != null && s.length() > 80) {
                throw field("serials", "Serial %d is longer than 80 characters.".formatted(i + 1));
            }
            out.add(s);
        }
        return out;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static ApiException field(String name, String message) {
        return ApiException.validation("Request validation failed.", List.of(new ApiError.FieldError(name, message)));
    }
}
