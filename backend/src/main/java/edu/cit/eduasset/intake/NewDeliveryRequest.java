package edu.cit.eduasset.intake;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;

/**
 * {@code POST /deliveries}: records a delivery receipt or purchase order so the items on it can be
 * received (FR-3.07). The ID's prefix is the type: {@code DR-118}, {@code PO-2026-0031}.
 */
public record NewDeliveryRequest(
        @NotBlank(message = "Required.")
        @Pattern(regexp = "(?i)(DR|PO)-[A-Z0-9-]{1,28}",
                message = "Must start with DR- or PO-, e.g. DR-120 or PO-2026-0032.")
        String deliveryRecordId,
        @NotNull(message = "Required.") LocalDate deliveredOn,
        @Size(max = 160, message = "At most 160 characters.") String supplier,
        @Size(max = 2000, message = "At most 2000 characters.") String notes) {
}
