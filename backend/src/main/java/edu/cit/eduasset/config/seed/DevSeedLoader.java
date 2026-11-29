package edu.cit.eduasset.config.seed;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.cit.eduasset.config.EduAssetProperties;
import java.io.File;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Dev-only seed loader.  Reads docs/SEED-DATA.json into the empty database.
 * Active when {@code SPRING_PROFILES_ACTIVE=dev} and all tables are empty.
 *
 * <p>Notes on seed-data quirks handled here:
 * <ul>
 *   <li>Delivery records are synthesised from unit.deliveryRecordId + deliveryDate fields,
 *       since SEED-DATA.json has no delivery_records list of its own.</li>
 *   <li>Labs are synthesised from unit.location values and requisition.labId values.</li>
 *   <li>Replacement status "REQUESTED" is mapped to the contract enum "DRAFT".</li>
 *   <li>Repair decision "APPROVED" is mapped to "REPAIR_APPROVED".</li>
 *   <li>MachineSlots seed uses id_counters only after units exist (FK order).</li>
 *   <li>All user passwords are set from SEED_USER_PASSWORD (required env var when dev profile is active).</li>
 *   <li>SEED-DATA.json carries no issuance history and only one term, so Module 1's forecast needs
 *       a second step: {@link DemandHistorySeedLoader} runs after this one and adds both.</li>
 * </ul>
 */
@Component
@Profile("dev")
@Order(10)
public class DevSeedLoader implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(DevSeedLoader.class);

    /** The single term the seed describes; docs/SEED-DATA.json carries week 10 of 16. */
    static final String CURRENT_TERM_ID = "TERM-2026-S1";

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final PasswordEncoder passwordEncoder;
    private final EduAssetProperties props;

    public DevSeedLoader(JdbcTemplate jdbc, ObjectMapper mapper,
                         PasswordEncoder passwordEncoder, EduAssetProperties props) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.passwordEncoder = passwordEncoder;
        this.props = props;
    }

    @Override
    @Transactional
    public void run(String... args) throws Exception {
        // Skip when users already exist (idempotent guard).
        Integer existingUsers = jdbc.queryForObject("SELECT count(*) FROM users", Integer.class);
        if (existingUsers != null && existingUsers > 0) {
            log.info("Seed data already loaded ({} users). Skipping.", existingUsers);
            return;
        }

        String passwordRaw = props.seed().userPassword();
        if (passwordRaw == null || passwordRaw.isBlank()) {
            log.warn("SEED_USER_PASSWORD is not set. Seed user accounts will have no password and cannot log in. Set SEED_USER_PASSWORD before running with dev profile.");
            passwordRaw = "";
        }

        Path seedPath = Paths.get(props.seed().path()).toAbsolutePath().normalize();
        log.info("Loading seed data from {}", seedPath);
        File seedFile = seedPath.toFile();
        if (!seedFile.exists()) {
            log.error("Seed file not found: {}. Start with SEED_DATA_PATH pointing to docs/SEED-DATA.json.", seedPath);
            return;
        }

        Map<String, Object> seed = mapper.readValue(seedFile, new TypeReference<>() { });

        insertLabsAndSlots(seed);
        insertDeliveryRecords(seed);
        insertUsers(seed, passwordRaw);
        insertPolicyAndTerm(seed);
        insertItems(seed);
        insertUnits(seed);
        insertMachineSlots(seed);
        insertLots(seed);
        insertRequisitionBaselines(seed);
        insertRequisitions(seed);
        insertTurnovers(seed);
        insertReplacements(seed);
        insertWorkOrdersAndRepairs(seed);
        insertCondemnations(seed);
        insertAuditFlags(seed);
        insertAuditLog(seed);

        log.info("Seed data loaded successfully.");
    }

    // -------------------------------------------------------------------------
    // Labs  (synthesised from unit locations and requisition labIds)
    // -------------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private void insertLabsAndSlots(Map<String, Object> seed) {
        Set<String> labIds = new LinkedHashSet<>();
        // Explicit lab IDs from requisitions
        for (Map<String, Object> r : (List<Map<String, Object>>) seed.get("requisitions")) {
            labIds.add((String) r.get("labId"));
        }
        labIds.addAll(List.of("WIL-LAB-1", "WIL-LAB-2", "WIL-LAB-3"));

        for (String labId : labIds) {
            int num = labId.replaceAll("[^0-9]", "").isEmpty() ? 0
                    : Integer.parseInt(labId.replaceAll("[^0-9]", ""));
            String name = "WIL Lab " + num;
            jdbc.update("INSERT INTO labs (lab_id, name) VALUES (?,?) ON CONFLICT DO NOTHING", labId, name);
        }
    }

    // -------------------------------------------------------------------------
    // Delivery records  (synthesised from units.deliveryRecordId + deliveryDate)
    // -------------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private void insertDeliveryRecords(Map<String, Object> seed) {
        Map<String, LocalDate> records = new LinkedHashMap<>();
        for (Map<String, Object> u : (List<Map<String, Object>>) seed.get("units")) {
            String drId = (String) u.get("deliveryRecordId");
            String dateStr = (String) u.getOrDefault("deliveryDate", "2025-01-01");
            records.putIfAbsent(drId, LocalDate.parse(dateStr));
        }
        for (Map<String, Object> lot : (List<Map<String, Object>>) seed.get("lots")) {
            String drId = (String) lot.get("deliveryRecordId");
            String dateStr = (String) lot.getOrDefault("receivedAt", "2026-01-01");
            records.putIfAbsent(drId, LocalDate.parse(dateStr));
        }
        for (Map.Entry<String, LocalDate> e : records.entrySet()) {
            String drId = e.getKey();
            String type = drId.startsWith("PO") ? "PO" : "DR";
            jdbc.update(
                "INSERT INTO delivery_records (delivery_record_id, type, delivered_on) VALUES (?,?,?) ON CONFLICT DO NOTHING",
                drId, type, e.getValue());
        }
    }

    // -------------------------------------------------------------------------
    // Users
    // -------------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private void insertUsers(Map<String, Object> seed, String passwordRaw) {
        String hash = passwordRaw.isBlank() ? null : passwordEncoder.encode(passwordRaw);
        for (Map<String, Object> u : (List<Map<String, Object>>) seed.get("users")) {
            String role = (String) u.get("role");
            String portal = (String) u.get("portal");
            // TECHNICIAN has no portal and cannot log in.
            String pwHash = "TECHNICIAN".equals(role) ? null : hash;
            // Lab users carry their lab: own-lab scoping (POST /requisitions, §5) needs it, and
            // AuthenticatedUser.canAccessLab treats a null lab as "no lab at all".
            jdbc.update(
                "INSERT INTO users (id, name, email, password_hash, role, portal, lab_id) VALUES (?,?,?,?,?,?,?)",
                u.get("id"), u.get("name"), u.get("email"), pwHash, role, portal, u.get("labId"));
        }
    }

    // -------------------------------------------------------------------------
    // Policy and term
    // -------------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private void insertPolicyAndTerm(Map<String, Object> seed) {
        Map<String, Object> policy = (Map<String, Object>) seed.get("policy");
        jdbc.update("""
            UPDATE policy_settings SET
                variance_normal_pct        = ?,
                variance_lock_pct          = ?,
                forecast_window_days       = ?,
                low_volume_window_days     = ?,
                low_volume_issue_threshold = ?,
                ber_threshold_pct          = ?,
                dormant_days               = ?,
                lot_unit_cost_cutoff       = ?
            WHERE id = 1
            """,
            num(policy, "varianceNormalPct"),
            num(policy, "varianceLockPct"),
            num(policy, "forecastWindowDays"),
            num(policy, "lowVolumeWindowDays"),
            num(policy, "lowVolumeIssueThreshold"),
            num(policy, "berThresholdPct"),
            num(policy, "dormantDays"),
            num(policy, "lotUnitCostCutoff"));

        Map<String, Object> term = (Map<String, Object>) seed.get("term");
        int weeksElapsed = num(term, "weeksElapsed").intValue();
        // Compute starts_on so that today is weeksElapsed weeks into the term.
        LocalDate startsOn = LocalDate.now().minusWeeks(weeksElapsed);
        jdbc.update("""
            INSERT INTO terms (term_id, label, starts_on, weeks_in_term, weeks_elapsed_override, is_current)
            VALUES (?, '2026 First Semester', ?, ?, ?, true)
            ON CONFLICT (term_id) DO NOTHING
            """,
            CURRENT_TERM_ID, startsOn, num(term, "weeksInTerm").intValue(), weeksElapsed);
    }

    // -------------------------------------------------------------------------
    // Items
    // -------------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private void insertItems(Map<String, Object> seed) {
        for (Map<String, Object> i : (List<Map<String, Object>>) seed.get("items")) {
            String cat = (String) i.get("category");
            // requireOneToOne also implies partialReturn for spools (item PLA).
            boolean isPartial = "PLA".equals(i.get("itemId"));
            jdbc.update("""
                INSERT INTO items (item_id, name, category, unit, lead_time_days, safety_buffer_days,
                    replacement_value, unit_cost, require_one_to_one, partial_return)
                VALUES (?,?,?,?,?,?,?,?,?,?)
                """,
                i.get("itemId"), i.get("name"), cat, i.get("unit"),
                num(i, "leadTimeDays"), num(i, "safetyBufferDays"),
                i.get("replacementValue"), i.get("unitCost"),
                i.get("requireOneToOne"), isPartial);
        }
    }

    // -------------------------------------------------------------------------
    // Units  (insert machines first, then consumable units for FK order)
    // -------------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private void insertUnits(Map<String, Object> seed) {
        List<Map<String, Object>> units = (List<Map<String, Object>>) seed.get("units");
        // Machines first (they are referenced by linked_machine_id before slot FK is set).
        insertUnitRows(units, true);
        insertUnitRows(units, false);
    }

    private void insertUnitRows(List<Map<String, Object>> units, boolean machinesFirst) {
        for (Map<String, Object> u : units) {
            String assetId = (String) u.get("assetId");
            boolean isMachine = assetId.contains("PRN") || assetId.contains("3DP") ||
                                assetId.contains("WS-") || assetId.contains("SHR") ||
                                assetId.contains("LAM");
            if (isMachine != machinesFirst) continue;

            String status = (String) u.get("inventoryStatus");
            String health = (String) u.get("healthState");
            String drId = (String) u.get("deliveryRecordId");
            String linkedMachine = strOrNull(u, "linkedMachineId");
            // slot_id is set after machine_slots table is populated
            String qrPayload = "/items/" + assetId;
            String labId = resolveLabId(strOrNull(u, "location"));

            jdbc.update("""
                INSERT INTO units (asset_id, item_id, serial_number, location, lab_id,
                    inventory_status, health_state, delivery_record_id,
                    issued_ever, linked_machine_id, pending_disbursement,
                    qr_payload)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
                """,
                assetId, u.get("itemId"), u.get("serialNumber"),
                u.get("location"), labId,
                status, health, drId,
                u.getOrDefault("issuedEver", false),
                linkedMachine,
                u.getOrDefault("pendingDisbursement", false),
                qrPayload);
        }
    }

    // -------------------------------------------------------------------------
    // Machine slots (after units so the machine FK is satisfied)
    // -------------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private void insertMachineSlots(Map<String, Object> seed) {
        for (Map<String, Object> s : (List<Map<String, Object>>) seed.get("machineSlots")) {
            jdbc.update("INSERT INTO machine_slots (slot_id, machine_id, slot_name) VALUES (?,?,?)",
                s.get("id"), s.get("machineId"), s.get("slotName"));
        }
        // Now back-fill slot_id on units that have one
        for (Map<String, Object> u : (List<Map<String, Object>>) seed.get("units")) {
            Object slotId = u.get("slotId");
            if (slotId != null && !"null".equals(slotId.toString()) && !slotId.toString().isBlank()) {
                jdbc.update("UPDATE units SET slot_id = ? WHERE asset_id = ?", slotId, u.get("assetId"));
            }
        }
    }

    // -------------------------------------------------------------------------
    // Lots
    // -------------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private void insertLots(Map<String, Object> seed) {
        for (Map<String, Object> lot : (List<Map<String, Object>>) seed.get("lots")) {
            jdbc.update("""
                INSERT INTO consumable_lots (lot_id, item_id, delivery_record_id,
                    qty_received, qty_on_hand, location, received_at)
                VALUES (?,?,?,?,?,?,?)
                """,
                lot.get("lotId"), lot.get("itemId"), lot.get("deliveryRecordId"),
                lot.get("qtyReceived"), lot.get("qtyOnHand"),
                lot.get("location"), LocalDate.parse((String) lot.get("receivedAt")));
            // Sync forecast_stock
            jdbc.update("UPDATE items SET forecast_stock = ? WHERE item_id = ?",
                lot.get("qtyOnHand"), lot.get("itemId"));
        }
    }

    // -------------------------------------------------------------------------
    // Requisition baselines  (H_base and consumption-to-date per lab and item)
    // -------------------------------------------------------------------------

    /**
     * Loads {@code lab_item_baselines} (V2), the source POST /requisitions reads H_base and the
     * term's consumption-to-date from. The figures are the prototype's
     * {@code labRequisitionCatalog} (src/lib/lab.ts), which is what the recomputed seed variances
     * in docs/REVISION-2-DELTA.md were derived from.
     */
    @SuppressWarnings("unchecked")
    private void insertRequisitionBaselines(Map<String, Object> seed) {
        List<Map<String, Object>> rows =
                (List<Map<String, Object>>) seed.get("requisitionBaselines");
        if (rows == null) {
            return;
        }
        for (Map<String, Object> b : rows) {
            jdbc.update("""
                    INSERT INTO lab_item_baselines
                        (lab_id, item_id, term_id, baseline_volume, current_term_volume)
                    VALUES (?,?,?,?,?)
                    ON CONFLICT DO NOTHING
                    """,
                    b.get("labId"), b.get("itemId"), CURRENT_TERM_ID,
                    num(b, "baselineVolume"), num(b, "currentTermVolume"));
        }
    }

    // -------------------------------------------------------------------------
    // Requisitions
    // -------------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private void insertRequisitions(Map<String, Object> seed) {
        for (Map<String, Object> r : (List<Map<String, Object>>) seed.get("requisitions")) {
            String termId = CURRENT_TERM_ID;
            jdbc.update("""
                INSERT INTO requisitions (requisition_id, lab_id, item_id, term_id, quantity, unit,
                    baseline_volume, expected_volume, current_term_volume, variance_percent, band,
                    weeks_elapsed, weeks_in_term, status, justification, requested_at)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """,
                r.get("requisitionId"), r.get("labId"), r.get("itemId"), termId,
                r.get("quantity"), r.get("unit"),
                r.get("baselineVolume"), r.get("expectedVolume"), r.get("currentTermVolume"),
                r.get("variancePercent"), r.get("band"),
                r.get("weeksElapsed"), r.get("weeksInTerm"),
                r.get("status"), r.get("justification"),
                OffsetDateTime.parse((String) r.get("requestedAt")));
        }
    }

    // -------------------------------------------------------------------------
    // Turnovers
    // -------------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private void insertTurnovers(Map<String, Object> seed) {
        for (Map<String, Object> t : (List<Map<String, Object>>) seed.get("turnovers")) {
            jdbc.update("""
                INSERT INTO turnovers (turnover_id, machine_id, slot_id, item_id, location,
                    old_asset_id, old_status, new_asset_id, status,
                    exception_type, exception_reason, requested_at)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
                """,
                t.get("turnoverId"), t.get("machineId"), t.get("slotId"),
                t.get("itemId"), t.get("location"),
                strOrNull(t, "oldAssetId"), strOrNull(t, "oldStatus"),
                t.get("newAssetId"), t.get("status"),
                strOrNull(t, "exceptionType"), strOrNull(t, "exceptionReason"),
                OffsetDateTime.parse((String) t.get("requestedAt")));
        }
    }

    // -------------------------------------------------------------------------
    // Replacements  (REQUESTED → DRAFT per open-questions note)
    // -------------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private void insertReplacements(Map<String, Object> seed) {
        for (Map<String, Object> r : (List<Map<String, Object>>) seed.get("replacements")) {
            // Map seed status "REQUESTED" → contract enum "DRAFT"
            String status = "REQUESTED".equals(r.get("status")) ? "DRAFT" : (String) r.get("status");
            jdbc.update("""
                INSERT INTO replacements (replacement_id, old_asset_id, new_asset_id,
                    reason, requester_name, status, requested_at)
                VALUES (?,?,?,?,?,?,?)
                """,
                r.get("replacementId"), r.get("oldAssetId"), strOrNull(r, "newAssetId"),
                r.get("reason"), r.get("requester"), status,
                OffsetDateTime.parse((String) r.get("requestedAt")));
        }
    }

    // -------------------------------------------------------------------------
    // Work orders and repair history
    // -------------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private void insertWorkOrdersAndRepairs(Map<String, Object> seed) {
        for (Map<String, Object> wo : (List<Map<String, Object>>) seed.get("workOrders")) {
            jdbc.update("""
                INSERT INTO work_orders (work_order_id, asset_id, title, description,
                    status, quote_amount, ber_percent, reported_at, closed_at)
                VALUES (?,?,?,?,?,?,?,?,?)
                """,
                wo.get("workOrderId"), wo.get("assetId"), wo.get("title"), wo.get("description"),
                wo.get("status"), wo.get("quoteAmount"), wo.get("berPercent"),
                OffsetDateTime.parse((String) wo.get("reportedAt")),
                wo.get("closedAt") != null ? OffsetDateTime.parse((String) wo.get("closedAt")) : null);
        }
        for (Map<String, Object> rp : (List<Map<String, Object>>) seed.get("repairs")) {
            // Map seed decision "APPROVED" → contract enum "REPAIR_APPROVED"
            String decision = "APPROVED".equals(rp.get("decision")) ? "REPAIR_APPROVED" : (String) rp.get("decision");
            jdbc.update("""
                INSERT INTO repair_invoices (repair_id, asset_id, when_label, description, cost, decision, created_at)
                VALUES (?,?,?,?,?,?,?)
                """,
                rp.get("repairId"), rp.get("assetId"), rp.get("when"),
                rp.getOrDefault("what", "Repair"),
                num(rp, "cost"),
                decision,
                OffsetDateTime.parse((String) rp.get("createdAt")));
            // Update cumulative_repair_cost on the unit
            jdbc.update("""
                UPDATE units SET cumulative_repair_cost = cumulative_repair_cost + ? WHERE asset_id = ?
                """,
                num(rp, "cost"), rp.get("assetId"));
        }
    }

    // -------------------------------------------------------------------------
    // Condemnations
    // -------------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private void insertCondemnations(Map<String, Object> seed) {
        for (Map<String, Object> c : (List<Map<String, Object>>) seed.get("condemnations")) {
            jdbc.update("""
                INSERT INTO condemnations (id, asset_id, form_no, ber_pct, status,
                    decided_by, decision_reason, decided_at, created_at)
                VALUES (?,?,?,?,?,?,?,?,?)
                """,
                c.get("id"), c.get("assetId"), c.get("formNo"),
                num(c, "berPct"), c.get("status"),
                strOrNull(c, "decidedBy"), strOrNull(c, "decisionReason"),
                c.get("decidedAt") != null ? OffsetDateTime.parse((String) c.get("decidedAt")) : null,
                OffsetDateTime.parse((String) c.get("createdAt")));
        }
    }

    // -------------------------------------------------------------------------
    // Audit flags and audit log
    // -------------------------------------------------------------------------

    /**
     * SEED-DATA.json carries no detection timestamp for a flag, so {@code created_at} is staggered
     * a minute apart in file order rather than left to the column default: the audit queue is
     * served newest first, and ten flags sharing one {@code now()} would come back in an order the
     * database is free to change between calls. The file lists them newest first, so the first flag
     * gets the latest time.
     */
    @SuppressWarnings("unchecked")
    private void insertAuditFlags(Map<String, Object> seed) {
        List<Map<String, Object>> flags = (List<Map<String, Object>>) seed.get("auditFlags");
        OffsetDateTime newest = OffsetDateTime.now();
        for (int i = 0; i < flags.size(); i++) {
            Map<String, Object> f = flags.get(i);
            jdbc.update("""
                INSERT INTO audit_flags (id, type, severity, title, entity_id, meta, detail,
                    reviewed, review_note, reviewed_by, reviewed_at, created_at)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
                """,
                f.get("id"), f.get("type"), f.get("severity"), f.get("title"),
                f.get("entityId"), f.get("meta"), f.get("detail"),
                f.getOrDefault("reviewed", false),
                strOrNull(f, "reviewNote"), strOrNull(f, "reviewedBy"),
                f.get("reviewedAt") != null ? OffsetDateTime.parse((String) f.get("reviewedAt")) : null,
                newest.minusMinutes(i));
        }
    }

    @SuppressWarnings("unchecked")
    private void insertAuditLog(Map<String, Object> seed) {
        for (Map<String, Object> a : (List<Map<String, Object>>) seed.get("auditLog")) {
            jdbc.update("""
                INSERT INTO audit_log (id, at, actor_id, actor_name, account, action, entity_type, entity_id, detail)
                VALUES (?,?,?,?,?,?,?,?,?)
                """,
                a.get("id"),
                OffsetDateTime.parse((String) a.get("at")),
                a.get("actorId"), a.get("actor"), a.get("account"),
                a.get("action"), a.get("entityType"), a.get("entityId"),
                a.get("detail"));
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private static String strOrNull(Map<String, Object> map, String key) {
        Object v = map.get(key);
        return (v == null || "null".equals(v.toString())) ? null : v.toString();
    }

    private static Number num(Map<String, Object> map, String key) {
        Object v = map.get(key);
        if (v == null) return 0;
        if (v instanceof Number n) return n;
        return Double.parseDouble(v.toString());
    }

    private static String resolveLabId(String location) {
        if (location == null) return null;
        if (location.contains("Lab 1")) return "WIL-LAB-1";
        if (location.contains("Lab 2")) return "WIL-LAB-2";
        if (location.contains("Lab 3")) return "WIL-LAB-3";
        return null;
    }
}
