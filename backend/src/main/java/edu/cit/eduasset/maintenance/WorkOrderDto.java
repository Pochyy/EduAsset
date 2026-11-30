package edu.cit.eduasset.maintenance;

import edu.cit.eduasset.common.enums.WorkOrderStatus;
import java.math.BigDecimal;
import java.time.OffsetDateTime;

/**
 * One row of {@code GET /work-orders} (API-CONTRACT section 7). Field names follow the seed's
 * {@code workOrders}, plus the unit's item name and lab so the list needs no second lookup.
 *
 * @param quoteAmount the latest repair quote in PHP, or null before one is received
 * @param berPercent  beyond-economical-repair percentage for that quote, or null
 * @param closedAt    when the order closed, or null while it is open
 */
public record WorkOrderDto(
        String workOrderId,
        String assetId,
        String itemName,
        String labId,
        String title,
        String description,
        WorkOrderStatus status,
        BigDecimal quoteAmount,
        BigDecimal berPercent,
        OffsetDateTime reportedAt,
        OffsetDateTime closedAt) {
}
