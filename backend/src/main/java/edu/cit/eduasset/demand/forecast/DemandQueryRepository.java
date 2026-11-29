package edu.cit.eduasset.demand.forecast;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Read-side queries for the forecast: on-hand stock and issuance counts.
 *
 * <p>Deliberately JDBC rather than JPA. Stock spans {@code units} and {@code consumable_lots},
 * which are Dev B's tables (units module); mapping entities for them here would collide with
 * Dev B's own mappings for the same tables.
 */
@Repository
class DemandQueryRepository {

    private final JdbcTemplate jdbc;

    DemandQueryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * On-hand stock per item: IN_STOCK unit-tracked units plus lot quantity on hand.
     *
     * <p>One formula covers both tracking styles, and it reconciles the seed with the contract's
     * worked example: TNR has 2 IN_STOCK units and no lots, giving the documented {@code stock: 2};
     * A4 is lot-only with {@code qty_on_hand = 40}.
     */
    Map<String, Integer> stockByItem() {
        Map<String, Integer> stock = new HashMap<>();
        jdbc.query("""
                SELECT item_id, count(*) AS n
                  FROM units
                 WHERE inventory_status = 'IN_STOCK'
                 GROUP BY item_id
                """,
                rs -> { stock.merge(rs.getString("item_id"), rs.getInt("n"), Integer::sum); });
        jdbc.query("""
                SELECT item_id, coalesce(sum(qty_on_hand), 0) AS n
                  FROM consumable_lots
                 GROUP BY item_id
                """,
                rs -> { stock.merge(rs.getString("item_id"), rs.getInt("n"), Integer::sum); });
        return stock;
    }

    /** Total issued quantity per item with {@code issued_at} in [from, to). */
    Map<String, Integer> issuedBetween(OffsetDateTime from, OffsetDateTime to) {
        Map<String, Integer> out = new HashMap<>();
        jdbc.query("""
                SELECT item_id, coalesce(sum(quantity), 0) AS n
                  FROM item_issuances
                 WHERE issued_at >= ? AND issued_at < ?
                 GROUP BY item_id
                """,
                rs -> { out.put(rs.getString("item_id"), rs.getInt("n")); },
                from, to);
        return out;
    }

    /** The current term's start date, or empty when no term is marked current. */
    LocalDate currentTermStart() {
        var rows = jdbc.queryForList(
                "SELECT starts_on FROM terms WHERE is_current ORDER BY starts_on DESC LIMIT 1",
                LocalDate.class);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** The start of the term immediately before the given date, or null when there is none. */
    LocalDate previousTermStart(LocalDate currentStart) {
        if (currentStart == null) {
            return null;
        }
        var rows = jdbc.queryForList(
                "SELECT starts_on FROM terms WHERE starts_on < ? ORDER BY starts_on DESC LIMIT 1",
                LocalDate.class, currentStart);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** The open purchase requisition per item, for the reorder-alerts list. */
    Map<String, String> openPurchaseRequisitions() {
        Map<String, String> out = new HashMap<>();
        jdbc.query("""
                SELECT item_id, pr_number
                  FROM purchase_requisitions
                 WHERE status <> 'SUPERSEDED'
                """,
                rs -> { out.put(rs.getString("item_id"), rs.getString("pr_number")); });
        return out;
    }
}
