package edu.cit.eduasset.intake;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;

/**
 * SDD {@code POST /intake} (FR-4.05 to FR-4.08): the item as staff confirmed it.
 *
 * @param deliveryRecordId  the DR or PO the delivery came with (FR-3.07, FR-4.01)
 * @param itemId            an existing catalogue item, when staff picked one; otherwise the item is
 *                          found by name or created
 * @param name              item name, possibly edited from the AI suggestion (FR-4.05)
 * @param category          {@code DURABLE}, {@code DURABLE_PERIPHERAL} or {@code CONSUMABLE}
 * @param quantity          typed by staff, never derived from the AI (FR-4.06, FR-4.10)
 * @param location          where the stock goes; default "Property storeroom"
 * @param unit              the counting unit for a new item (unit, ream, cartridge …)
 * @param unitCost          per-unit cost; decides the lot branch for a consumable (FR-3.28)
 * @param requireOneToOne   "Require 1-to-1 Return" for the item (FR-2.02)
 * @param serials           optional manufacturer serial per unit, in order (FR-3.02)
 * @param confirmed         explicit staff confirmation; must be true (FR-4.07)
 * @param suggestedName     the AI's suggestion, if one was used (kept for the record)
 * @param suggestedCategory the AI's suggested category, if one was used
 */
public record IntakeRequest(
        @NotBlank(message = "Required.") String deliveryRecordId,
        String itemId,
        @NotBlank(message = "Required.")
        @Size(min = 2, max = 160, message = "Must be 2 to 160 characters.") String name,
        @NotBlank(message = "Required.") String category,
        @NotNull(message = "Required.")
        @Min(value = 1, message = "Must be a whole number from 1 to 500.")
        @Max(value = 500, message = "Must be a whole number from 1 to 500.") Integer quantity,
        @Size(max = 160, message = "At most 160 characters.") String location,
        @Size(max = 32, message = "At most 32 characters.") String unit,
        @DecimalMin(value = "0", message = "Cannot be negative.") BigDecimal unitCost,
        Boolean requireOneToOne,
        @Size(max = 500, message = "At most one serial per unit.") List<String> serials,
        Boolean confirmed,
        @Size(max = 160) String suggestedName,
        @Size(max = 24) String suggestedCategory) {
}
