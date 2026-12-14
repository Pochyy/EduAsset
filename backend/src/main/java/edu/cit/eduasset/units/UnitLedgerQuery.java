package edu.cit.eduasset.units;

import edu.cit.eduasset.common.enums.HealthState;
import edu.cit.eduasset.common.enums.InventoryStatus;
import edu.cit.eduasset.common.enums.ItemCategory;
import java.sql.Date;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * The reads behind the Master Ledger (API-CONTRACT section 7 {@code GET /units} and
 * {@code GET /units/{assetId}}).
 *
 * <p>JdbcTemplate rather than JPA, like {@code UnitQueryServiceImpl} and {@code LabInventoryQuery}:
 * every row joins {@code units}, {@code items} and {@code delivery_records}, and
 * {@code UnitStatusService} writes {@code units} with JDBC, so a JPA entity here could serve a stale
 * first-level-cache copy after a status change made earlier in the same transaction.
 */
@Repository
class UnitLedgerQuery {

    private static final String SELECT = """
            SELECT u.asset_id, u.item_id, i.name AS item_name, i.category, u.location, u.lab_id,
                   u.inventory_status, u.health_state, u.delivery_record_id, d.delivered_on,
                   u.serial_number, u.issued_ever, u.linked_machine_id, u.slot_id,
                   u.pending_disbursement, i.require_one_to_one, u.qr_payload,
                   u.cumulative_repair_cost,
                   COALESCE(i.replacement_value, i.unit_cost) AS replacement_value
              FROM units u
              JOIN items i ON i.item_id = u.item_id
              JOIN delivery_records d ON d.delivery_record_id = u.delivery_record_id
            """;

    private static final String COUNT = """
            SELECT count(*)
              FROM units u
              JOIN items i ON i.item_id = u.item_id
            """;

    private static final RowMapper<UnitDto> UNIT = (rs, n) -> {
        Date delivered = rs.getDate("delivered_on");
        return new UnitDto(
                rs.getString("asset_id"),
                rs.getString("item_id"),
                rs.getString("item_name"),
                ItemCategory.valueOf(rs.getString("category")),
                rs.getString("location"),
                rs.getString("lab_id"),
                InventoryStatus.valueOf(rs.getString("inventory_status")),
                HealthState.valueOf(rs.getString("health_state")),
                rs.getString("delivery_record_id"),
                delivered == null ? null : delivered.toLocalDate(),
                rs.getString("serial_number"),
                rs.getBoolean("issued_ever"),
                rs.getString("linked_machine_id"),
                rs.getString("slot_id"),
                rs.getBoolean("pending_disbursement"),
                rs.getBoolean("require_one_to_one"),
                rs.getString("qr_payload"),
                rs.getBigDecimal("cumulative_repair_cost"),
                rs.getBigDecimal("replacement_value"));
    };

    private static final RowMapper<UnitDetailDto.HistoryEntry> HISTORY = (rs, n) ->
            new UnitDetailDto.HistoryEntry(
                    rs.getString("event"),
                    rs.getString("actor_name"),
                    rs.getObject("at", OffsetDateTime.class),
                    rs.getString("detail"));

    private final JdbcTemplate jdbc;

    UnitLedgerQuery(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * The filters of {@code GET /units}; null means "no filter".
     *
     * @param labId only units in this lab; set for lab users, null for central roles
     */
    record Filter(String q, ItemCategory category, InventoryStatus inventoryStatus, String labId) {
    }

    /** One page of ledger rows, ordered by asset ID so paging is stable. */
    List<UnitDto> page(Filter filter, int offset, int limit) {
        Where where = where(filter);
        List<Object> args = new ArrayList<>(where.args());
        args.add(limit);
        args.add(offset);
        return jdbc.query(SELECT + where.sql() + " ORDER BY u.asset_id LIMIT ? OFFSET ?",
                UNIT, args.toArray());
    }

    long count(Filter filter) {
        Where where = where(filter);
        Long total = jdbc.queryForObject(COUNT + where.sql(), Long.class, where.args().toArray());
        return total == null ? 0 : total;
    }

    Optional<UnitDto> find(String assetId) {
        return jdbc.query(SELECT + " WHERE u.asset_id = ?", UNIT, assetId).stream().findFirst();
    }

    /** History oldest first; {@code id} breaks ties between rows written in the same instant. */
    List<UnitDetailDto.HistoryEntry> history(String assetId) {
        return jdbc.query("""
                SELECT event, actor_name, at, detail
                  FROM unit_history
                 WHERE asset_id = ?
                 ORDER BY at, id
                """, HISTORY, assetId);
    }

    private record Where(String sql, List<Object> args) {
    }

    private static Where where(Filter filter) {
        List<String> clauses = new ArrayList<>();
        List<Object> args = new ArrayList<>();
        if (filter.q() != null) {
            String like = "%" + escapeLike(filter.q().toLowerCase(Locale.ROOT)) + "%";
            clauses.add("""
                    (lower(u.asset_id) LIKE ? ESCAPE '\\' OR lower(i.name) LIKE ? ESCAPE '\\'
                     OR lower(u.serial_number) LIKE ? ESCAPE '\\' OR lower(u.location) LIKE ? ESCAPE '\\')""");
            args.add(like);
            args.add(like);
            args.add(like);
            args.add(like);
        }
        if (filter.category() != null) {
            clauses.add("i.category = ?");
            args.add(filter.category().name());
        }
        if (filter.inventoryStatus() != null) {
            clauses.add("u.inventory_status = ?");
            args.add(filter.inventoryStatus().name());
        }
        if (filter.labId() != null) {
            clauses.add("u.lab_id = ?");
            args.add(filter.labId());
        }
        String sql = clauses.isEmpty() ? "" : " WHERE " + String.join(" AND ", clauses);
        return new Where(sql, args);
    }

    /** Makes {@code %}, {@code _} and the escape character itself match literally. */
    private static String escapeLike(String text) {
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
