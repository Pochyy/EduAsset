package edu.cit.eduasset.units;

import edu.cit.eduasset.common.CurrentUser;
import edu.cit.eduasset.common.enums.HealthState;
import edu.cit.eduasset.common.enums.InventoryStatus;
import edu.cit.eduasset.common.error.ApiError;
import edu.cit.eduasset.common.error.ApiException;
import edu.cit.eduasset.common.error.ErrorCode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code PUT /units/{assetId}/status}: the Master Ledger's direct status and health change
 * (FR-3.08, FR-3.09, NFR-R3).
 *
 * <p>It adds no rules of its own: every change goes through {@link UnitStatusService}, the single
 * writer of a unit's status, which refuses an invalid transition with {@code 409
 * INVALID_STATUS_TRANSITION} and writes the unit history and the audit log in the same
 * transaction. Two changes have their own workflow and are refused here so they cannot bypass it:
 * <ul>
 *   <li>putting a 1-to-1 consumable into use: it enters a machine slot only through a turnover
 *       (FR-2.04);
 *   <li>CONDEMNED_BER: only the custodian's decision on a condemnation recommendation sets it
 *       (FR-3.29), and that is where the BER and the form live.
 * </ul>
 * A unit leaving a machine slot is taken out of it ({@code transitionOutOfSlot}) so the slot is
 * cleared in the same update.
 */
@Service
public class UnitStatusChangeService {

    private final UnitQueryService units;
    private final UnitStatusService status;
    private final UnitLedgerService ledger;
    private final JdbcTemplate jdbc;

    UnitStatusChangeService(UnitQueryService units, UnitStatusService status, UnitLedgerService ledger,
                            JdbcTemplate jdbc) {
        this.units = units;
        this.status = status;
        this.ledger = ledger;
        this.jdbc = jdbc;
    }

    @Transactional
    public UnitDetailDto change(String assetId, UnitStatusChangeRequest body, CurrentUser actor) {
        InventoryStatus nextStatus = parse(InventoryStatus.class, body.inventoryStatus(), "inventoryStatus");
        HealthState nextHealth = parse(HealthState.class, body.healthState(), "healthState");
        if (nextStatus == null && nextHealth == null) {
            throw ApiException.validation("Request validation failed.", List.of(
                    new ApiError.FieldError("inventoryStatus", "Give inventoryStatus, healthState or both.")));
        }

        UnitSnapshot unit = units.snapshot(assetId);
        String detail = "Master Ledger change. Reason: " + body.reason().trim();

        if (nextStatus != null) {
            if (nextStatus == InventoryStatus.IN_USE && requiresOneToOne(unit.itemId())) {
                throw ApiException.conflict(ErrorCode.INVALID_STATUS_TRANSITION,
                        "%s is a 1-to-1 consumable. It goes into use only through a turnover into a machine slot (FR-2.04)."
                                .formatted(unit.assetId()));
            }
            if (unit.slotId() != null) {
                status.transitionOutOfSlot(unit.assetId(), nextStatus, actor, detail);
            } else {
                status.transition(unit.assetId(), nextStatus, actor, detail);
            }
        }

        if (nextHealth != null) {
            if (nextHealth == HealthState.CONDEMNED_BER) {
                throw ApiException.conflict(ErrorCode.INVALID_STATUS_TRANSITION,
                        "Only the Custodian's decision on a condemnation recommendation sets CONDEMNED_BER (FR-3.29).");
            }
            status.changeHealth(unit.assetId(), nextHealth, actor, detail);
        }

        return ledger.detail(unit.assetId(), actor);
    }

    private boolean requiresOneToOne(String itemId) {
        Boolean flag = jdbc.queryForObject(
                "SELECT require_one_to_one FROM items WHERE item_id = ?", Boolean.class, itemId);
        return Boolean.TRUE.equals(flag);
    }

    private static <E extends Enum<E>> E parse(Class<E> type, String value, String field) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Enum.valueOf(type, value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            List<String> allowed = new ArrayList<>();
            for (E constant : type.getEnumConstants()) {
                allowed.add(constant.name());
            }
            throw ApiException.validation("Request validation failed.", List.of(
                    new ApiError.FieldError(field, "Must be one of " + String.join(", ", allowed) + ".")));
        }
    }
}
