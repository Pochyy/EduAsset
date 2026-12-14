package edu.cit.eduasset.maintenance;

import edu.cit.eduasset.common.AuditLogService;
import edu.cit.eduasset.common.CurrentUser;
import edu.cit.eduasset.common.enums.HealthState;
import edu.cit.eduasset.common.enums.WorkOrderStatus;
import edu.cit.eduasset.common.error.ApiError;
import edu.cit.eduasset.common.error.ApiException;
import edu.cit.eduasset.common.error.ErrorCode;
import edu.cit.eduasset.common.time.AppClock;
import edu.cit.eduasset.demand.policy.PolicyService;
import edu.cit.eduasset.maintenance.RepairDtos.CondemnationDto;
import edu.cit.eduasset.maintenance.RepairDtos.DecisionRequest;
import edu.cit.eduasset.maintenance.RepairDtos.RepairEntry;
import edu.cit.eduasset.maintenance.RepairDtos.RepairHistory;
import edu.cit.eduasset.maintenance.RepairDtos.RepairLogEntry;
import edu.cit.eduasset.maintenance.RepairDtos.RepairQuoteRequest;
import edu.cit.eduasset.maintenance.RepairDtos.RepairResult;
import edu.cit.eduasset.units.UnitQueryService;
import edu.cit.eduasset.units.UnitSnapshot;
import edu.cit.eduasset.units.UnitStatusService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Repair log, BER engine and condemnation decision (FR-3.13 to FR-3.17, FR-3.29, FR-3.09).
 *
 * <p><b>BER</b> = ((cumulative repair cost + pending quote) / replacement value) × 100, against
 * {@code policy.berThresholdPct} (default 50). The replacement value is the item's
 * {@code replacement_value}, falling back to its {@code unit_cost}.
 *
 * <p><b>The system never condemns on its own</b> (FR-3.16): a quote at or above the threshold, or a
 * "not repairable" verdict, only creates a {@code RECOMMENDED} condemnation. The custodian then
 * approves it (unit {@code CONDEMNED_BER} and {@code RETIRED}, never issued again) or overrides it
 * with a reason (repair approved, unit {@code UNDER_REPAIR}) (FR-3.29). Every status change goes
 * through {@link UnitStatusService}, and every step is audited.
 */
@Service
public class RepairService {

    private static final RowMapper<CondemnationDto> CONDEMNATION = (rs, n) -> new CondemnationDto(
            rs.getString("id"), rs.getString("asset_id"), rs.getString("item_name"), rs.getString("form_no"),
            rs.getBigDecimal("ber_pct"), rs.getString("status"), rs.getString("quote_id"),
            rs.getBigDecimal("amount"), rs.getObject("created_at", OffsetDateTime.class),
            rs.getString("decided_by_name"), rs.getString("decision_reason"),
            rs.getObject("decided_at", OffsetDateTime.class));

    private static final String CONDEMNATION_SELECT = """
            SELECT c.id, c.asset_id, i.name AS item_name, c.form_no, c.ber_pct, c.status, c.quote_id,
                   q.amount, c.created_at, us.name AS decided_by_name, c.decision_reason, c.decided_at
              FROM condemnations c
              JOIN units u ON u.asset_id = c.asset_id
              JOIN items i ON i.item_id = u.item_id
              LEFT JOIN repair_quotes q ON q.quote_id = c.quote_id
              LEFT JOIN users us ON us.id = c.decided_by
            """;

    private final JdbcTemplate jdbc;
    private final UnitQueryService units;
    private final UnitStatusService status;
    private final PolicyService policy;
    private final AuditLogService audit;
    private final AppClock clock;

    RepairService(JdbcTemplate jdbc, UnitQueryService units, UnitStatusService status, PolicyService policy,
                  AuditLogService audit, AppClock clock) {
        this.jdbc = jdbc;
        this.units = units;
        this.status = status;
        this.policy = policy;
        this.audit = audit;
        this.clock = clock;
    }

    // -------------------------------------------------------------------------
    // POST /units/{assetId}/repairs
    // -------------------------------------------------------------------------

    @Transactional
    public RepairResult logQuote(String assetId, RepairQuoteRequest body, CurrentUser actor) {
        UnitSnapshot unit = lockedDurable(assetId);
        if (openRecommendation(unit.assetId()) != null) {
            throw ApiException.conflict(ErrorCode.CONFLICT, "%s already has a condemnation recommendation "
                    + "awaiting the custodian's decision (%s).".formatted(unit.assetId(), openRecommendation(unit.assetId())));
        }
        boolean repairable = body.repairable();
        BigDecimal quote = body.quoteAmount();
        if (repairable && quote == null) {
            throw field("quoteAmount", "A quote is required for a repairable unit (FR-3.14).");
        }

        Map<String, Object> money = money(unit.assetId());
        BigDecimal value = (BigDecimal) money.get("value");
        BigDecimal cumulative = (BigDecimal) money.get("cumulative");
        BigDecimal threshold = policy.current().berThresholdPct();
        BigDecimal ber = ber(cumulative, quote, value);
        OffsetDateTime now = clock.now();
        String description = body.description() == null || body.description().isBlank()
                ? (repairable ? "Repair" : "Not repairable") : body.description().trim();

        String quoteId = nextId("repair_quotes", "quote_id", "QT-", 4);
        boolean approve = repairable && ber.compareTo(threshold) < 0;
        jdbc.update("""
                INSERT INTO repair_quotes (quote_id, asset_id, amount, repairable, ber_pct, status, created_by, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, quoteId, unit.assetId(), quote, repairable, ber, approve ? "ACCEPTED" : "PENDING",
                actor.userId(), now);

        if (approve) {
            String repairId = nextId("repair_invoices", "repair_id", "RP-", 4);
            jdbc.update("""
                    INSERT INTO repair_invoices (repair_id, asset_id, quote_id, when_label, description, cost, decision, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, 'REPAIR_APPROVED', ?)
                    """, repairId, unit.assetId(), quoteId, whenLabel(now), description, quote, now);
            jdbc.update("UPDATE units SET cumulative_repair_cost = cumulative_repair_cost + ? WHERE asset_id = ?",
                    quote, unit.assetId());
            String detail = "Repair approved: quote ₱%s, BER %s%% below the %s%% threshold (%s)."
                    .formatted(quote.toPlainString(), ber.toPlainString(), threshold.toPlainString(), quoteId);
            if (unit.healthState() != HealthState.UNDER_REPAIR) {
                status.changeHealth(unit.assetId(), HealthState.UNDER_REPAIR, actor, detail);
            }
            audit.record(actor, "REPAIR_APPROVED", "UNIT", unit.assetId(), detail);
            moveOpenWorkOrders(unit.assetId(), WorkOrderStatus.QUOTE_RECEIVED, quote, ber, actor, quoteId + " logged");
            return new RepairResult(unit.assetId(), "REPAIR_APPROVED", ber, threshold, quote, cumulative.add(quote),
                    value, quoteId, repairId, null, null, HealthState.UNDER_REPAIR.name());
        }

        String condemnationId = nextCondemnationId(now);
        jdbc.update("""
                INSERT INTO condemnations (id, asset_id, form_no, ber_pct, status, quote_id, created_at)
                VALUES (?, ?, ?, ?, 'RECOMMENDED', ?, ?)
                """, condemnationId, unit.assetId(), condemnationId, ber, quoteId, now);
        String detail = (repairable
                ? "BER %s%% is at or above the %s%% threshold (quote ₱%s)."
                        .formatted(ber.toPlainString(), threshold.toPlainString(), quote.toPlainString())
                : "Technician verdict: not repairable (BER %s%% from the repair history).".formatted(ber.toPlainString()))
                + " Condemnation %s recommended to the Property Custodian; nothing is condemned until they decide."
                        .formatted(condemnationId);
        audit.record(actor, "CONDEMNATION_RECOMMENDED", "UNIT", unit.assetId(), detail);
        moveOpenWorkOrders(unit.assetId(), WorkOrderStatus.AWAITING_DECISION, quote, ber, actor,
                condemnationId + " recommended");
        return new RepairResult(unit.assetId(), "RECOMMENDED", ber, threshold, quote, cumulative, value, quoteId,
                null, condemnationId, condemnationId, unit.healthState().name());
    }

    // -------------------------------------------------------------------------
    // POST /repairs/{assetId}/return-to-service
    // -------------------------------------------------------------------------

    /** FR-3.15: back to service with the same asset ID, QR code and history. */
    @Transactional
    public RepairHistory returnToService(String assetId, CurrentUser actor) {
        UnitSnapshot unit = lockedDurable(assetId);
        if (unit.healthState() != HealthState.UNDER_REPAIR) {
            throw ApiException.conflict(ErrorCode.INVALID_STATUS_TRANSITION,
                    "%s is %s; only a unit UNDER_REPAIR returns to service.".formatted(unit.assetId(), unit.healthState()));
        }
        String open = openRecommendation(unit.assetId());
        if (open != null) {
            throw ApiException.conflict(ErrorCode.CONFLICT,
                    "%s has condemnation %s awaiting a decision; decide it first.".formatted(unit.assetId(), open));
        }
        OffsetDateTime now = clock.now();
        status.changeHealth(unit.assetId(), HealthState.OPERATIONAL, actor, "Repaired and returned to service.");
        jdbc.update("""
                INSERT INTO repair_invoices (repair_id, asset_id, when_label, description, cost, decision, created_at)
                VALUES (?, ?, ?, 'Returned to service', 0, 'RETURNED_TO_SERVICE', ?)
                """, nextId("repair_invoices", "repair_id", "RP-", 4), unit.assetId(), whenLabel(now), now);
        int closed = jdbc.update("""
                UPDATE work_orders SET status = 'CLOSED_REPAIRED', closed_at = ?
                 WHERE asset_id = ? AND status NOT IN ('CLOSED_REPAIRED', 'CLOSED_REPLACED')
                """, now, unit.assetId());
        audit.record(actor, "RETURNED_TO_SERVICE", "UNIT", unit.assetId(),
                "%s returned to service (OPERATIONAL); %d open work order(s) closed as repaired.".formatted(unit.assetId(), closed));
        return history(unit.assetId());
    }

    // -------------------------------------------------------------------------
    // PUT /condemnations/{id}/decision
    // -------------------------------------------------------------------------

    @Transactional
    public CondemnationDto decide(String condemnationId, DecisionRequest body, CurrentUser actor) {
        String decision = body.decision().trim().toUpperCase(Locale.ROOT);
        if (!decision.equals("APPROVE") && !decision.equals("OVERRIDE")) {
            throw field("decision", "Must be APPROVE or OVERRIDE.");
        }
        String reason = body.reason() == null ? "" : body.reason().trim();
        if (decision.equals("OVERRIDE") && reason.length() < 10) {
            throw field("reason", "An override needs a reason of at least 10 characters (FR-3.29).");
        }

        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT c.asset_id, c.status, c.quote_id, c.ber_pct, q.amount
                  FROM condemnations c LEFT JOIN repair_quotes q ON q.quote_id = c.quote_id
                 WHERE c.id = ? FOR UPDATE OF c
                """, condemnationId);
        if (rows.isEmpty()) {
            throw ApiException.notFound("Condemnation", condemnationId);
        }
        Map<String, Object> row = rows.get(0);
        if (!"RECOMMENDED".equals(row.get("status"))) {
            throw ApiException.conflict(ErrorCode.CONFLICT,
                    "%s is already %s.".formatted(condemnationId, row.get("status")));
        }
        String assetId = (String) row.get("asset_id");
        String quoteId = (String) row.get("quote_id");
        BigDecimal amount = (BigDecimal) row.get("amount");
        OffsetDateTime now = clock.now();

        if (decision.equals("APPROVE")) {
            status.condemn(assetId, actor, "Condemnation %s approved%s".formatted(condemnationId,
                    reason.isEmpty() ? "." : ": " + reason));
            jdbc.update("UPDATE condemnations SET status = 'APPROVED', decided_by = ?, decision_reason = ?, decided_at = ? WHERE id = ?",
                    actor.userId(), reason.isEmpty() ? null : reason, now, condemnationId);
            if (quoteId != null) {
                jdbc.update("UPDATE repair_quotes SET status = 'SUPERSEDED' WHERE quote_id = ?", quoteId);
            }
            jdbc.update("""
                    INSERT INTO repair_invoices (repair_id, asset_id, quote_id, when_label, description, cost, decision, created_at)
                    VALUES (?, ?, ?, ?, ?, 0, 'CONDEMNED', ?)
                    """, nextId("repair_invoices", "repair_id", "RP-", 4), assetId, quoteId, whenLabel(now),
                    "Condemned (" + condemnationId + ")", now);
            audit.record(actor, "CONDEMNATION_APPROVED", "CONDEMNATION", condemnationId,
                    "%s is CONDEMNED_BER and RETIRED; it can never be issued again.".formatted(assetId));
        } else {
            UnitSnapshot unit = lockedDurable(assetId);
            jdbc.update("UPDATE condemnations SET status = 'OVERRIDDEN', decided_by = ?, decision_reason = ?, decided_at = ? WHERE id = ?",
                    actor.userId(), reason, now, condemnationId);
            BigDecimal cost = amount == null ? BigDecimal.ZERO : amount;
            if (quoteId != null) {
                jdbc.update("UPDATE repair_quotes SET status = 'ACCEPTED' WHERE quote_id = ?", quoteId);
            }
            jdbc.update("""
                    INSERT INTO repair_invoices (repair_id, asset_id, quote_id, when_label, description, cost, decision, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, 'OVERRIDDEN', ?)
                    """, nextId("repair_invoices", "repair_id", "RP-", 4), assetId, quoteId, whenLabel(now),
                    "Repair approved by override (" + condemnationId + ")", cost, now);
            jdbc.update("UPDATE units SET cumulative_repair_cost = cumulative_repair_cost + ? WHERE asset_id = ?", cost, assetId);
            String detail = "Condemnation %s overridden; repair approved. Reason: %s".formatted(condemnationId, reason);
            if (unit.healthState() != HealthState.UNDER_REPAIR) {
                status.changeHealth(assetId, HealthState.UNDER_REPAIR, actor, detail);
            }
            audit.record(actor, "CONDEMNATION_OVERRIDDEN", "CONDEMNATION", condemnationId, detail);
            // The decision is made and the repair goes ahead, so the ticket no longer awaits one.
            moveOpenWorkOrders(assetId, WorkOrderStatus.QUOTE_RECEIVED, amount, (BigDecimal) row.get("ber_pct"), actor,
                    condemnationId + " overridden");
        }
        return condemnation(condemnationId);
    }

    // -------------------------------------------------------------------------
    // Reads
    // -------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<CondemnationDto> condemnations(String statusFilter) {
        if (statusFilter == null || statusFilter.isBlank()) {
            return jdbc.query(CONDEMNATION_SELECT + " ORDER BY c.created_at DESC", CONDEMNATION);
        }
        return jdbc.query(CONDEMNATION_SELECT + " WHERE c.status = ? ORDER BY c.created_at DESC", CONDEMNATION,
                statusFilter.trim().toUpperCase(Locale.ROOT));
    }

    @Transactional(readOnly = true)
    public CondemnationDto condemnation(String id) {
        List<CondemnationDto> found = jdbc.query(CONDEMNATION_SELECT + " WHERE c.id = ?", CONDEMNATION, id);
        if (found.isEmpty()) {
            throw ApiException.notFound("Condemnation", id);
        }
        return found.get(0);
    }

    /** Every unit's repair ledger in one read, for the Repair & BER asset list. */
    @Transactional(readOnly = true)
    public List<RepairLogEntry> log() {
        return jdbc.query("""
                SELECT repair_id, asset_id, when_label, description, cost, decision, created_at
                  FROM repair_invoices ORDER BY created_at, repair_id
                """, (rs, n) -> new RepairLogEntry(rs.getString("repair_id"), rs.getString("asset_id"),
                rs.getString("when_label"), rs.getString("description"), rs.getBigDecimal("cost"),
                rs.getString("decision"), rs.getObject("created_at", OffsetDateTime.class)));
    }

    @Transactional(readOnly = true)
    public RepairHistory history(String assetId) {
        UnitSnapshot unit = units.snapshot(assetId);
        Map<String, Object> money = money(unit.assetId());
        List<RepairEntry> repairs = jdbc.query("""
                SELECT repair_id, when_label, description, cost, decision, created_at
                  FROM repair_invoices WHERE asset_id = ? ORDER BY created_at, repair_id
                """, (rs, n) -> new RepairEntry(rs.getString("repair_id"), rs.getString("when_label"),
                rs.getString("description"), rs.getBigDecimal("cost"), rs.getString("decision"),
                rs.getObject("created_at", OffsetDateTime.class)), unit.assetId());
        List<CondemnationDto> condemnations = jdbc.query(
                CONDEMNATION_SELECT + " WHERE c.asset_id = ? ORDER BY c.created_at DESC", CONDEMNATION, unit.assetId());
        return new RepairHistory(unit.assetId(), (String) money.get("name"), (BigDecimal) money.get("value"),
                (BigDecimal) money.get("cumulative"), policy.current().berThresholdPct(), unit.healthState().name(),
                repairs, condemnations);
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    /** BER rounded to 2 decimals; a missing quote counts as 0 (FR-3.14). */
    static BigDecimal ber(BigDecimal cumulative, BigDecimal quote, BigDecimal value) {
        BigDecimal total = cumulative.add(quote == null ? BigDecimal.ZERO : quote);
        return total.multiply(BigDecimal.valueOf(100)).divide(value, 2, RoundingMode.HALF_UP);
    }

    private UnitSnapshot lockedDurable(String assetId) {
        UnitSnapshot unit = units.snapshot(assetId);
        jdbc.queryForList("SELECT asset_id FROM units WHERE asset_id = ? FOR UPDATE", unit.assetId());
        unit = units.snapshot(unit.assetId());
        if (unit.healthState() == HealthState.NOT_APPLICABLE) {
            throw ApiException.conflict(ErrorCode.CONFLICT,
                    unit.assetId() + " is a consumable; repairs and BER apply to equipment only.");
        }
        if (unit.isTerminal()) {
            throw ApiException.conflict(ErrorCode.INVALID_STATUS_TRANSITION,
                    unit.assetId() + " is condemned or retired; it cannot be repaired.");
        }
        return unit;
    }

    private Map<String, Object> money(String assetId) {
        Map<String, Object> row = jdbc.queryForMap("""
                SELECT i.name, COALESCE(i.replacement_value, i.unit_cost) AS value, u.cumulative_repair_cost AS cumulative
                  FROM units u JOIN items i ON i.item_id = u.item_id WHERE u.asset_id = ?
                """, assetId);
        BigDecimal value = (BigDecimal) row.get("value");
        if (value == null || value.signum() <= 0) {
            throw ApiException.conflict(ErrorCode.CONFLICT,
                    "%s has no replacement value on record, so BER cannot be computed.".formatted(assetId));
        }
        return row;
    }

    /**
     * Moves the unit's open work orders to {@code next} with the quote and BER behind it (FR-3.12),
     * one audit entry each. A unit without an open work order is left alone; the closing statuses
     * are set by {@link #returnToService} and by a completed replacement.
     */
    private void moveOpenWorkOrders(String assetId, WorkOrderStatus next, BigDecimal quote, BigDecimal ber,
                                    CurrentUser actor, String cause) {
        List<Map<String, Object>> open = jdbc.queryForList("""
                SELECT work_order_id, status FROM work_orders
                 WHERE asset_id = ? AND status NOT IN ('CLOSED_REPAIRED', 'CLOSED_REPLACED')
                 ORDER BY work_order_id FOR UPDATE
                """, assetId);
        for (Map<String, Object> order : open) {
            String workOrderId = (String) order.get("work_order_id");
            jdbc.update("UPDATE work_orders SET status = ?, quote_amount = ?, ber_percent = ? WHERE work_order_id = ?",
                    next.name(), quote, ber, workOrderId);
            audit.record(actor, "WORK_ORDER_STATUS_CHANGED", "WORK_ORDER", workOrderId,
                    "%s → %s for %s (%s).".formatted(order.get("status"), next, assetId, cause));
        }
    }

    private String openRecommendation(String assetId) {
        List<String> open = jdbc.queryForList(
                "SELECT id FROM condemnations WHERE asset_id = ? AND status = 'RECOMMENDED' ORDER BY created_at DESC LIMIT 1",
                String.class, assetId);
        return open.isEmpty() ? null : open.get(0);
    }

    private static String whenLabel(OffsetDateTime at) {
        return at.getMonth().getDisplayName(java.time.format.TextStyle.SHORT, Locale.ENGLISH) + " " + at.getYear();
    }

    /** {@code CD-2026-0020}, continuing the year's numbering (the seed has CD-2026-0019). */
    private String nextCondemnationId(OffsetDateTime now) {
        String prefix = "CD-" + now.getYear() + "-";
        jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtext('condemnations'))");
        Integer highest = jdbc.queryForObject("""
                SELECT max(CAST(substr(id, ?) AS integer)) FROM condemnations
                 WHERE starts_with(id, ?) AND substr(id, ?) ~ '^[0-9]+$'
                """, Integer.class, prefix.length() + 1, prefix, prefix.length() + 1);
        return prefix + "%04d".formatted((highest == null ? 0 : highest) + 1);
    }

    private String nextId(String table, String column, String prefix, int width) {
        jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtext(?))", table);
        Integer highest = jdbc.queryForObject(
                "SELECT max(CAST(substring(" + column + " FROM '^" + prefix + "([0-9]+)$') AS integer)) FROM " + table,
                Integer.class);
        return prefix + String.format("%0" + width + "d", (highest == null ? 0 : highest) + 1);
    }

    private static ApiException field(String name, String message) {
        return ApiException.validation("Request validation failed.", List.of(new ApiError.FieldError(name, message)));
    }
}
