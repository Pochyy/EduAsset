package edu.cit.eduasset.demand.requisition;

import edu.cit.eduasset.common.pdf.PdfDoc;
import edu.cit.eduasset.common.time.AppClock;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * The Purchase Requisition form: wording, field order and the justification the Property Office
 * needs to see. All drawing goes through {@link PdfDoc}, so this class holds layout decisions only
 * and no OpenPDF plumbing.
 *
 * <p>The field list follows API-CONTRACT §5: prNumber, item, requesting unit, current stock,
 * brWindow, brSeason, burnRate, basis, days to depletion, trigger, projected demand, requested
 * quantity, status.
 */
@Component
public class PurchaseRequisitionPdfLayout {

    private static final DateTimeFormatter DRAFTED_ON =
            DateTimeFormatter.ofPattern("d MMMM yyyy, HH:mm");

    private final AppClock clock;

    public PurchaseRequisitionPdfLayout(AppClock clock) {
        this.clock = clock;
    }

    private static final String OFFICE = "Cebu Institute of Technology - University - Property Office";

    private static final String CONDITIONS =
            "The requested quantity covers the procurement lead time plus the safety buffer at the "
                    + "burn rate recorded above. This form follows the normal CIT purchasing approval "
                    + "route (14-21 calendar days). The figures are the forecast as it stood when the "
                    + "requisition was drafted and are not restated afterwards.";

    /**
     * Renders the form.
     *
     * @param pr the stored requisition snapshot
     * @return PDF bytes
     */
    public byte[] render(PurchaseRequisitionDto pr) {
        try (PdfDoc doc = PdfDoc.a4("Purchase Requisition " + pr.prNumber())) {
            doc.headerBand(OFFICE, "PURCHASE REQUISITION",
                    pr.prNumber() + "  -  " + pr.requestingUnit()
                            + "  -  drafted " + draftedOn(pr.createdAt()));

            doc.heading("Request");
            doc.keyValues(requestFields(pr));

            doc.heading("Forecast basis");
            doc.keyValues(forecastFields(pr));

            doc.note(CONDITIONS);
            doc.signatures(List.of(
                    "Prepared by - Property Custodian",
                    "Reviewed by - Property Office",
                    "Approved by - Purchasing"));

            return doc.finish();
        }
    }

    /** Stored times come back in UTC; the form shows the campus time zone (Asia/Manila by default). */
    String draftedOn(OffsetDateTime createdAt) {
        return DRAFTED_ON.format(createdAt.atZoneSameInstant(clock.zone()));
    }

    private static List<PdfDoc.Field> requestFields(PurchaseRequisitionDto pr) {
        List<PdfDoc.Field> fields = new ArrayList<>();
        fields.add(new PdfDoc.Field("Requisition number", pr.prNumber()));
        fields.add(new PdfDoc.Field("Status", pr.status().name()));
        fields.add(new PdfDoc.Field("Item", pr.itemName() + " (" + pr.itemId() + ")"));
        fields.add(new PdfDoc.Field("Requesting unit", pr.requestingUnit()));
        fields.add(new PdfDoc.Field("Current stock", quantity(pr.currentStock(), pr.unit())));
        fields.add(new PdfDoc.Field("Requested quantity",
                quantity(pr.requestedQuantity(), pr.unit())));
        return fields;
    }

    private static List<PdfDoc.Field> forecastFields(PurchaseRequisitionDto pr) {
        List<PdfDoc.Field> fields = new ArrayList<>();
        fields.add(new PdfDoc.Field("Burn rate (BR = max of BR_w and BR_season)",
                rate(pr.burnRate())));
        fields.add(new PdfDoc.Field("BR basis", pr.basis().token()));
        fields.add(new PdfDoc.Field("BR_w / BR_season",
                rate(pr.brWindow()) + "  /  " + rate(pr.brSeason())));
        fields.add(new PdfDoc.Field("Days to depletion",
                pr.daysToDepletion() == null
                        ? "No recent use"
                        : pr.daysToDepletion().stripTrailingZeros().toPlainString() + " days"));
        fields.add(new PdfDoc.Field("Trigger (lead time + safety buffer)",
                pr.triggerDays() + " days"));
        fields.add(new PdfDoc.Field("Projected demand over the trigger window",
                quantity(pr.projectedDemand(), pr.unit())));
        return fields;
    }

    private static String quantity(int amount, String unit) {
        return amount + " " + (unit == null || unit.isBlank() ? "units" : unit);
    }

    private static String rate(BigDecimal perDay) {
        return (perDay == null ? BigDecimal.ZERO : perDay).toPlainString() + " / day";
    }
}
