package edu.cit.eduasset.turnover;

import com.fasterxml.jackson.annotation.JsonInclude;
import edu.cit.eduasset.common.enums.InventoryStatus;
import edu.cit.eduasset.common.enums.TurnoverExceptionType;
import edu.cit.eduasset.common.enums.TurnoverStatus;
import java.time.OffsetDateTime;

/**
 * A turnover as API-CONTRACT §6 describes it. The nullable fields are omitted rather than sent as
 * null: a normal turnover has no {@code exceptionType}, an exception has no {@code oldAssetId},
 * and an unscanned turnover has no {@code oldStatus} or {@code scannedAt}.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TurnoverDto(
        String turnoverId,
        String machineId,
        String slotId,
        String itemId,
        String location,
        String oldAssetId,
        InventoryStatus oldStatus,
        String newAssetId,
        TurnoverStatus status,
        TurnoverExceptionType exceptionType,
        String exceptionReason,
        OffsetDateTime requestedAt,
        OffsetDateTime scannedAt,
        OffsetDateTime approvedAt) {

    static TurnoverDto from(TurnoverEntity t) {
        return new TurnoverDto(
                t.getTurnoverId(),
                t.getMachineId(),
                t.getSlotId(),
                t.getItemId(),
                t.getLocation(),
                t.getOldAssetId(),
                t.getOldStatus(),
                t.getNewAssetId(),
                t.getStatus(),
                t.getExceptionType(),
                t.getExceptionReason(),
                t.getRequestedAt(),
                t.getScannedAt(),
                t.getApprovedAt());
    }
}
