package edu.cit.eduasset.intake;

import java.time.LocalDate;

/** A delivery receipt (DR) or purchase order (PO) that units are received against (FR-3.07, FR-4.01). */
public record DeliveryRecordDto(
        String deliveryRecordId,
        String type,
        LocalDate deliveredOn,
        String supplier,
        String notes) {
}
