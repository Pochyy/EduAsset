package edu.cit.eduasset.demand;

import edu.cit.eduasset.common.AuditLogService;
import edu.cit.eduasset.common.CurrentUser;
import edu.cit.eduasset.common.enums.IssuanceSource;
import edu.cit.eduasset.common.error.ApiError;
import edu.cit.eduasset.common.error.ApiException;
import edu.cit.eduasset.common.time.AppClock;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Inserts {@code item_issuances} rows and audits each one.
 *
 * <p>JDBC rather than JPA, matching
 * {@link edu.cit.eduasset.demand.forecast.DemandQueryRepository}, which reads the same table: the
 * row's {@code asset_id}, {@code lot_id} and {@code lab_id} are foreign keys into Dev B's tables,
 * and mapping an entity across them here would collide with Dev B's own mappings. It also keeps
 * the write visible to the forecast's JDBC reads without an {@code EntityManager} flush.
 */
@Service
class IssuanceServiceImpl implements IssuanceService {

    /**
     * The contract's cap on a staff-typed quantity (§8, {@code quantity} 1-500). The database only
     * requires {@code > 0}; this rejects an obvious typo before it distorts a burn rate, which a
     * single bad row would do for six weeks.
     */
    static final int MAX_QUANTITY = 500;

    private final JdbcTemplate jdbc;
    private final ItemRepository items;
    private final AuditLogService audit;
    private final AppClock clock;

    private final edu.cit.eduasset.demand.forecast.ForecastCache forecastCache;

    IssuanceServiceImpl(JdbcTemplate jdbc, ItemRepository items, AuditLogService audit,
                        AppClock clock, edu.cit.eduasset.demand.forecast.ForecastCache forecastCache) {
        this.forecastCache = forecastCache;
        this.jdbc = jdbc;
        this.items = items;
        this.audit = audit;
        this.clock = clock;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void record(NewIssuance issuance, String labId, CurrentUser actor) {
        validate(issuance);

        if (!items.existsById(issuance.itemId())) {
            throw ApiException.notFound("Item", issuance.itemId());
        }
        // Checked rather than left to the foreign key: a bad lab would otherwise arrive as a 500,
        // and the row is history nothing can correct afterwards.
        if (labId != null && !labExists(labId)) {
            throw ApiException.notFound("Lab", labId);
        }

        // An issuance feeds the burn rate (FR-1.03): the cached forecast is out of date.
        forecastCache.invalidate();
        jdbc.update("""
                INSERT INTO item_issuances (item_id, quantity, asset_id, lot_id, lab_id,
                    source, actor_id, issued_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """,
                issuance.itemId(),
                issuance.quantity(),
                issuance.assetId(),
                issuance.lotId(),
                labId,
                issuance.source().name(),
                actor.userId(),
                clock.now());

        audit.record(actor, "ITEM_ISSUED", "ITEM", issuance.itemId(), detail(issuance, labId));
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void record(NewIssuance issuance, CurrentUser actor) {
        record(issuance, actor.labId(), actor);
    }

    private boolean labExists(String labId) {
        Boolean found = jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM labs WHERE lab_id = ?)", Boolean.class, labId);
        return Boolean.TRUE.equals(found);
    }

    private static void validate(NewIssuance issuance) {
        if (issuance.itemId() == null || issuance.itemId().isBlank()) {
            throw ApiException.validation("An issuance needs an item.",
                    List.of(new ApiError.FieldError("itemId", "Must be supplied.")));
        }
        if (issuance.source() == null) {
            throw ApiException.validation("An issuance needs a source.",
                    List.of(new ApiError.FieldError("source", "Must be supplied.")));
        }
        if (!issuance.source().isApplicationSource()) {
            throw ApiException.validation("An application flow cannot record this source.",
                    List.of(new ApiError.FieldError("source",
                            issuance.source().name() + " is reserved for the dev seed loader.")));
        }
        if (issuance.quantity() < 1 || issuance.quantity() > MAX_QUANTITY) {
            throw ApiException.validation("Issued quantity is out of range.",
                    List.of(new ApiError.FieldError("quantity",
                            "Must be a whole number between 1 and " + MAX_QUANTITY + ".")));
        }
        if (issuance.assetId() != null && issuance.lotId() != null) {
            throw ApiException.validation(
                    "An issuance comes from a unit or a lot, not both.",
                    List.of(new ApiError.FieldError("lotId",
                            "Must be null when assetId is set.")));
        }
        if (issuance.source() == IssuanceSource.LOT_ISSUE && issuance.assetId() != null) {
            throw ApiException.validation("A lot issue has no asset ID.",
                    List.of(new ApiError.FieldError("assetId",
                            "Must be null for a LOT_ISSUE.")));
        }
        if (issuance.source() != IssuanceSource.LOT_ISSUE && issuance.lotId() != null) {
            throw ApiException.validation("Only a lot issue draws from a lot.",
                    List.of(new ApiError.FieldError("lotId",
                            "Must be null unless the source is LOT_ISSUE.")));
        }
    }

    /**
     * The audit log's free-text column: quantity, source, whichever origin applies, and the
     * destination lab when there is one.
     */
    private static String detail(NewIssuance issuance, String labId) {
        StringBuilder sb = new StringBuilder()
                .append("Issued ").append(issuance.quantity()).append(" x ")
                .append(issuance.itemId())
                .append(" (").append(issuance.source().name()).append(")");
        if (issuance.assetId() != null) {
            sb.append(" from unit ").append(issuance.assetId());
        }
        if (issuance.lotId() != null) {
            sb.append(" from lot ").append(issuance.lotId());
        }
        if (labId != null) {
            sb.append(" to ").append(labId);
        }
        return sb.append('.').toString();
    }
}
