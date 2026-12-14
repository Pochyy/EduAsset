package edu.cit.eduasset.audit;

import edu.cit.eduasset.common.PageResponse;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /audit-log} (FR-3.24, NFR-S2): the uneditable record of every scan and transaction,
 * newest first, for the custodian. Read-only by construction: there is no write endpoint, and the
 * table's triggers refuse UPDATE, DELETE and TRUNCATE for every role (NFR-S3).
 *
 * <p>Filters: {@code entityType} and {@code entityId} (one unit's or one record's trail),
 * {@code action}, and {@code since} (ISO date-time).
 */
@RestController
@PreAuthorize("hasRole('CENTRAL_CUSTODIAN')")
public class AuditLogController {

    /** One entry: who did what, when, from which account (FR-3.24). */
    public record AuditEntry(String id, OffsetDateTime at, String actorId, String actorName, String account,
                             String action, String entityType, String entityId, String detail) {
    }

    private final JdbcTemplate jdbc;

    AuditLogController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/audit-log")
    @Transactional(readOnly = true)
    public PageResponse<AuditEntry> list(@RequestParam(required = false) String entityType,
                                         @RequestParam(required = false) String entityId,
                                         @RequestParam(required = false) String action,
                                         @RequestParam(required = false) OffsetDateTime since,
                                         @RequestParam(required = false) Integer page,
                                         @RequestParam(required = false) Integer size) {
        Pageable pageable = PageResponse.pageable(page, size, Sort.unsorted());
        StringBuilder where = new StringBuilder(" WHERE true");
        List<Object> args = new ArrayList<>();
        if (entityType != null && !entityType.isBlank()) {
            where.append(" AND entity_type = ?");
            args.add(entityType.trim().toUpperCase(Locale.ROOT));
        }
        if (entityId != null && !entityId.isBlank()) {
            where.append(" AND entity_id = ?");
            args.add(entityId.trim());
        }
        if (action != null && !action.isBlank()) {
            where.append(" AND action = ?");
            args.add(action.trim().toUpperCase(Locale.ROOT));
        }
        if (since != null) {
            where.append(" AND at >= ?");
            args.add(since);
        }

        Long total = jdbc.queryForObject("SELECT count(*) FROM audit_log" + where, Long.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(pageable.getPageSize());
        pageArgs.add(pageable.getOffset());
        List<AuditEntry> content = jdbc.query("""
                SELECT id, at, actor_id, actor_name, account, action, entity_type, entity_id, detail
                  FROM audit_log""" + where + " ORDER BY at DESC, id DESC LIMIT ? OFFSET ?",
                (rs, n) -> new AuditEntry(rs.getString("id"), rs.getObject("at", OffsetDateTime.class),
                        rs.getString("actor_id"), rs.getString("actor_name"), rs.getString("account"),
                        rs.getString("action"), rs.getString("entity_type"), rs.getString("entity_id"),
                        rs.getString("detail")),
                pageArgs.toArray());
        long count = total == null ? 0 : total;
        int pages = (int) Math.ceil(count / (double) pageable.getPageSize());
        return new PageResponse<>(content, pageable.getPageNumber(), pageable.getPageSize(), count, pages);
    }
}
