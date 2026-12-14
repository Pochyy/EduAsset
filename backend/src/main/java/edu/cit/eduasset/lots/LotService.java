package edu.cit.eduasset.lots;

import edu.cit.eduasset.common.CurrentUser;
import edu.cit.eduasset.common.enums.HealthState;
import edu.cit.eduasset.common.enums.InventoryStatus;
import edu.cit.eduasset.common.error.ApiError;
import edu.cit.eduasset.common.error.ApiException;
import edu.cit.eduasset.common.error.ErrorCode;
import edu.cit.eduasset.demand.ForecastStockService;
import edu.cit.eduasset.demand.IssuanceService;
import edu.cit.eduasset.demand.NewIssuance;
import edu.cit.eduasset.units.UnitQueryService;
import edu.cit.eduasset.units.UnitSnapshot;
import edu.cit.eduasset.units.UnitStatusService;
import java.util.List;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Consumable lots and issuance (FR-1.02, FR-3.28; SDD {@code POST /issuances}).
 *
 * <p>An issue always records an {@link IssuanceService} row in the same transaction as the stock
 * change: that row is the only source of the burn rate (FR-1.03), so an issue without it would leave
 * the item looking idle to the forecast. The lot row is locked while it is reduced, so two issues
 * from the same lot cannot both take the last units.
 */
@Service
public class LotService {

    private static final String LOT_COLUMNS = """
            SELECT l.lot_id, l.item_id, i.name AS item_name, i.unit, l.delivery_record_id,
                   l.qty_received, l.qty_on_hand, l.location, l.received_at
              FROM consumable_lots l
              JOIN items i ON i.item_id = l.item_id
            """;

    private static final RowMapper<LotDto> MAPPER = (rs, n) -> new LotDto(
            rs.getString("lot_id"), rs.getString("item_id"), rs.getString("item_name"),
            rs.getString("unit"), rs.getString("delivery_record_id"), rs.getInt("qty_received"),
            rs.getInt("qty_on_hand"), rs.getString("location"),
            rs.getDate("received_at").toLocalDate());

    private final JdbcTemplate jdbc;
    private final IssuanceService issuances;
    private final ForecastStockService forecastStock;
    private final UnitQueryService units;
    private final UnitStatusService unitStatus;

    LotService(JdbcTemplate jdbc, IssuanceService issuances, ForecastStockService forecastStock,
               UnitQueryService units, UnitStatusService unitStatus) {
        this.jdbc = jdbc;
        this.issuances = issuances;
        this.forecastStock = forecastStock;
        this.units = units;
        this.unitStatus = unitStatus;
    }

    /** {@code GET /lots?itemId=}: every lot, newest first; empty lots are kept for the record. */
    @Transactional(readOnly = true)
    public List<LotDto> list(String itemId) {
        if (itemId == null || itemId.isBlank()) {
            return jdbc.query(LOT_COLUMNS + " ORDER BY l.received_at DESC, l.lot_id DESC", MAPPER);
        }
        return jdbc.query(LOT_COLUMNS + " WHERE l.item_id = ? ORDER BY l.received_at DESC, l.lot_id DESC",
                MAPPER, itemId.trim().toUpperCase(Locale.ROOT));
    }

    @Transactional
    public IssuanceResult issue(IssuanceRequest body, CurrentUser actor) {
        String labId = destinationLab(body.labId(), actor);
        boolean fromLot = body.lotId() != null && !body.lotId().isBlank();
        boolean fromUnit = body.assetId() != null && !body.assetId().isBlank();
        if (fromLot == fromUnit) {
            throw field("lotId", "Give either lotId and quantity (a lot issue) or assetId (a unit scan).");
        }
        return fromLot ? issueFromLot(body, labId, actor) : issueUnit(body.assetId(), labId, actor);
    }

    private IssuanceResult issueFromLot(IssuanceRequest body, String labId, CurrentUser actor) {
        String lotId = body.lotId().trim().toUpperCase(Locale.ROOT);
        List<LotDto> found = jdbc.query(LOT_COLUMNS + " WHERE l.lot_id = ? FOR UPDATE OF l", MAPPER, lotId);
        if (found.isEmpty()) {
            throw ApiException.notFound("Lot", lotId);
        }
        LotDto lot = found.get(0);
        if (lot.qtyOnHand() == 0) {
            throw ApiException.conflict(ErrorCode.CONFLICT, lotId + " is empty; nothing is left to issue.");
        }
        Integer quantity = body.quantity();
        if (quantity == null || quantity < 1 || quantity > lot.qtyOnHand()) {
            throw field("quantity", "Enter a whole number from 1 to %d.".formatted(lot.qtyOnHand()));
        }

        jdbc.update("""
                UPDATE consumable_lots SET qty_on_hand = qty_on_hand - ?, version = version + 1
                 WHERE lot_id = ?
                """, quantity, lotId);
        issuances.record(NewIssuance.lotIssue(lot.itemId(), quantity, lotId), labId, actor);
        forecastStock.adjust(lot.itemId(), -quantity);

        LotDto after = jdbc.query(LOT_COLUMNS + " WHERE l.lot_id = ?", MAPPER, lotId).get(0);
        return new IssuanceResult(lot.itemId(), quantity, labId, "LOT_ISSUE", after, null);
    }

    /**
     * A per-unit consumable issued by its QR code (FR-1.02). A 1-to-1 item goes through a turnover
     * instead (FR-2.04), and a durable is not consumed, so both are refused here.
     */
    private IssuanceResult issueUnit(String rawAssetId, String labId, CurrentUser actor) {
        UnitSnapshot unit = units.snapshot(rawAssetId.trim().toUpperCase(Locale.ROOT));
        if (unit.healthState() != HealthState.NOT_APPLICABLE) {
            throw ApiException.conflict(ErrorCode.CONFLICT,
                    unit.assetId() + " is equipment, not a consumable; it is not issued as consumption.");
        }
        Boolean oneToOne = jdbc.queryForObject(
                "SELECT require_one_to_one FROM items WHERE item_id = ?", Boolean.class, unit.itemId());
        if (Boolean.TRUE.equals(oneToOne)) {
            throw ApiException.conflict(ErrorCode.INVALID_STATUS_TRANSITION,
                    unit.assetId() + " is 1-to-1; it is issued through a turnover (FR-2.04).");
        }
        if (unit.inventoryStatus() != InventoryStatus.IN_STOCK) {
            throw ApiException.conflict(ErrorCode.INVALID_STATUS_TRANSITION,
                    "%s is %s; only an IN_STOCK unit can be issued.".formatted(unit.assetId(), unit.inventoryStatus()));
        }

        String labName = jdbc.queryForObject("SELECT name FROM labs WHERE lab_id = ?", String.class, labId);
        unitStatus.transition(unit.assetId(), InventoryStatus.IN_USE, actor, "Issued to " + labName + " by QR scan");
        // The unit is now the lab's, so the lab can see it and its location reads right.
        jdbc.update("UPDATE units SET lab_id = ?, location = ? WHERE asset_id = ?", labId, labName, unit.assetId());
        issuances.record(NewIssuance.unitIssue(unit.itemId(), unit.assetId()), labId, actor);
        forecastStock.adjust(unit.itemId(), -1);
        return new IssuanceResult(unit.itemId(), 1, labId, "UNIT_ISSUE", null, unit.assetId());
    }

    /**
     * Where the stock goes. A lab user issues into their own lab and may not name another; the
     * custodian, who has no lab, must name one.
     */
    private String destinationLab(String requested, CurrentUser actor) {
        String wanted = requested == null || requested.isBlank() ? null : requested.trim().toUpperCase(Locale.ROOT);
        if (actor.labId() != null) {
            if (wanted != null && !wanted.equals(actor.labId())) {
                throw new ApiException(HttpStatus.FORBIDDEN, ErrorCode.FORBIDDEN,
                        "You can only issue to your own lab (" + actor.labId() + ").");
            }
            return actor.labId();
        }
        if (wanted == null) {
            throw field("labId", "Name the lab the stock is issued to.");
        }
        Boolean exists = jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM labs WHERE lab_id = ?)", Boolean.class, wanted);
        if (!Boolean.TRUE.equals(exists)) {
            throw ApiException.notFound("Lab", wanted);
        }
        return wanted;
    }

    private static ApiException field(String name, String message) {
        return ApiException.validation("Request validation failed.", List.of(new ApiError.FieldError(name, message)));
    }
}
