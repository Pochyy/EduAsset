package edu.cit.eduasset.intake;

import edu.cit.eduasset.common.AuditLogService;
import edu.cit.eduasset.common.CurrentUser;
import edu.cit.eduasset.common.error.ApiError;
import edu.cit.eduasset.common.error.ApiException;
import edu.cit.eduasset.common.error.ErrorCode;
import edu.cit.eduasset.common.time.AppClock;
import java.util.List;
import java.util.Locale;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Delivery records (SDD {@code GET /deliveries}; FR-3.07, FR-4.01): a unit may only enter the system
 * through one of these. {@code POST /deliveries} records a new DR or PO, because nothing else
 * creates them and intake needs one for every new delivery.
 */
@Service
public class DeliveryService {

    private static final RowMapper<DeliveryRecordDto> MAPPER = (rs, n) -> new DeliveryRecordDto(
            rs.getString("delivery_record_id"),
            rs.getString("type"),
            rs.getDate("delivered_on").toLocalDate(),
            rs.getString("supplier"),
            rs.getString("notes"));

    private final JdbcTemplate jdbc;
    private final AuditLogService audit;
    private final AppClock clock;

    DeliveryService(JdbcTemplate jdbc, AuditLogService audit, AppClock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.clock = clock;
    }

    /** Newest delivery first; optionally only DRs or only POs. */
    @Transactional(readOnly = true)
    public List<DeliveryRecordDto> list(String type) {
        if (type == null || type.isBlank()) {
            return jdbc.query("""
                    SELECT delivery_record_id, type, delivered_on, supplier, notes FROM delivery_records
                     ORDER BY delivered_on DESC, delivery_record_id DESC
                    """, MAPPER);
        }
        String t = type.trim().toUpperCase(Locale.ROOT);
        if (!t.equals("DR") && !t.equals("PO")) {
            throw ApiException.validation("Request validation failed.",
                    List.of(new ApiError.FieldError("type", "Must be DR or PO.")));
        }
        return jdbc.query("""
                SELECT delivery_record_id, type, delivered_on, supplier, notes FROM delivery_records
                 WHERE type = ? ORDER BY delivered_on DESC, delivery_record_id DESC
                """, MAPPER, t);
    }

    /** The delivery record, or 404. */
    @Transactional(readOnly = true)
    public DeliveryRecordDto require(String deliveryRecordId) {
        List<DeliveryRecordDto> found = jdbc.query("""
                SELECT delivery_record_id, type, delivered_on, supplier, notes FROM delivery_records
                 WHERE delivery_record_id = ?
                """, MAPPER, deliveryRecordId == null ? "" : deliveryRecordId.trim().toUpperCase(Locale.ROOT));
        if (found.isEmpty()) {
            throw ApiException.notFound("Delivery record", deliveryRecordId);
        }
        return found.get(0);
    }

    @Transactional
    public DeliveryRecordDto create(NewDeliveryRequest body, CurrentUser actor) {
        String id = body.deliveryRecordId().trim().toUpperCase(Locale.ROOT);
        if (body.deliveredOn().isAfter(clock.today())) {
            throw ApiException.validation("Request validation failed.",
                    List.of(new ApiError.FieldError("deliveredOn", "Cannot be in the future.")));
        }
        Boolean exists = jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM delivery_records WHERE delivery_record_id = ?)", Boolean.class, id);
        if (Boolean.TRUE.equals(exists)) {
            throw ApiException.conflict(ErrorCode.CONFLICT, id + " is already recorded.");
        }
        String type = id.substring(0, 2);
        jdbc.update("""
                INSERT INTO delivery_records (delivery_record_id, type, delivered_on, supplier, notes)
                VALUES (?, ?, ?, ?, ?)
                """, id, type, body.deliveredOn(), blankToNull(body.supplier()), blankToNull(body.notes()));
        audit.record(actor, "DELIVERY_RECORDED", "DELIVERY", id,
                "%s %s delivered on %s%s".formatted(type, id, body.deliveredOn(),
                        body.supplier() == null || body.supplier().isBlank() ? "" : " by " + body.supplier().trim()));
        return require(id);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
