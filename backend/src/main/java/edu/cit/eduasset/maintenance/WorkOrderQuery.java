package edu.cit.eduasset.maintenance;

import edu.cit.eduasset.common.enums.WorkOrderStatus;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** The read behind {@code GET /work-orders}, newest first. */
@Repository
class WorkOrderQuery {

    private static final String FROM = """
              FROM work_orders w
              JOIN units u ON u.asset_id = w.asset_id
              JOIN items i ON i.item_id = u.item_id
            """;

    private static final RowMapper<WorkOrderDto> ROW = (rs, n) -> new WorkOrderDto(
            rs.getString("work_order_id"),
            rs.getString("asset_id"),
            rs.getString("item_name"),
            rs.getString("lab_id"),
            rs.getString("title"),
            rs.getString("description"),
            WorkOrderStatus.valueOf(rs.getString("status")),
            rs.getBigDecimal("quote_amount"),
            rs.getBigDecimal("ber_percent"),
            rs.getObject("reported_at", OffsetDateTime.class),
            rs.getObject("closed_at", OffsetDateTime.class));

    private final JdbcTemplate jdbc;

    WorkOrderQuery(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * @param statuses the statuses to include; empty means all
     * @param labId    only work orders for units in this lab, or null for every lab
     */
    record Filter(Collection<WorkOrderStatus> statuses, String labId) {
    }

    List<WorkOrderDto> page(Filter filter, int offset, int limit) {
        Where where = where(filter);
        List<Object> args = new ArrayList<>(where.args());
        args.add(limit);
        args.add(offset);
        return jdbc.query("""
                SELECT w.work_order_id, w.asset_id, i.name AS item_name, u.lab_id, w.title,
                       w.description, w.status, w.quote_amount, w.ber_percent, w.reported_at, w.closed_at
                """ + FROM + where.sql() + " ORDER BY w.reported_at DESC, w.work_order_id DESC LIMIT ? OFFSET ?",
                ROW, args.toArray());
    }

    long count(Filter filter) {
        Where where = where(filter);
        Long total = jdbc.queryForObject("SELECT count(*) " + FROM + where.sql(), Long.class,
                where.args().toArray());
        return total == null ? 0 : total;
    }

    private record Where(String sql, List<Object> args) {
    }

    private static Where where(Filter filter) {
        List<String> clauses = new ArrayList<>();
        List<Object> args = new ArrayList<>();
        if (!filter.statuses().isEmpty()) {
            clauses.add("w.status IN (" + String.join(", ", filter.statuses().stream().map(s -> "?").toList()) + ")");
            filter.statuses().forEach(s -> args.add(s.name()));
        }
        if (filter.labId() != null) {
            clauses.add("u.lab_id = ?");
            args.add(filter.labId());
        }
        return new Where(clauses.isEmpty() ? "" : " WHERE " + String.join(" AND ", clauses), args);
    }
}
