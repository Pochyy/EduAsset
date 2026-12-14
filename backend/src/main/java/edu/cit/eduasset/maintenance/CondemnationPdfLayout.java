package edu.cit.eduasset.maintenance;

import edu.cit.eduasset.common.pdf.PdfDoc;
import edu.cit.eduasset.common.time.AppClock;
import edu.cit.eduasset.maintenance.RepairDtos.CondemnationDto;
import edu.cit.eduasset.maintenance.RepairDtos.RepairEntry;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The pre-filled CIT Property Office condemnation/disposal request (FR-3.17, NFR-C1; SDD
 * {@code GET /condemnations/{id}/pdf}): property tag, description, serial number, location /
 * custodian, replacement value, BER and threshold, the maintenance expense ledger and the decision.
 *
 * <p>The SRS leaves the Property Office's form name open ("[form name]"), so the title is generic
 * and the field order follows the SRS list.
 */
@Component
public class CondemnationPdfLayout {

    private static final String OFFICE = "Cebu Institute of Technology - University - Property Office";
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMMM yyyy");

    private final RepairService repairs;
    private final JdbcTemplate jdbc;
    private final AppClock clock;

    CondemnationPdfLayout(RepairService repairs, JdbcTemplate jdbc, AppClock clock) {
        this.repairs = repairs;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public byte[] render(String condemnationId) {
        CondemnationDto c = repairs.condemnation(condemnationId);
        RepairDtos.RepairHistory history = repairs.history(c.assetId());
        Map<String, Object> unit = jdbc.queryForMap("""
                SELECT u.serial_number, u.location, l.name AS lab_name
                  FROM units u LEFT JOIN labs l ON l.lab_id = u.lab_id WHERE u.asset_id = ?
                """, c.assetId());

        try (PdfDoc doc = PdfDoc.a4("Condemnation " + c.formNo())) {
            doc.headerBand(OFFICE, "CONDEMNATION / DISPOSAL REQUEST",
                    c.formNo() + "  -  prepared " + date(c.createdAt()));

            doc.heading("Property");
            doc.keyValues(List.of(
                    new PdfDoc.Field("Property tag / asset ID", c.assetId()),
                    new PdfDoc.Field("Description", c.itemName()),
                    new PdfDoc.Field("Serial number", text(unit.get("serial_number"), "None recorded")),
                    new PdfDoc.Field("Location / custodian", text(unit.get("location"), "-")
                            + (unit.get("lab_name") == null ? "" : " (" + unit.get("lab_name") + ")")),
                    new PdfDoc.Field("Replacement value", peso(history.replacementValue()))));

            doc.heading("Beyond-economic-repair assessment");
            doc.keyValues(List.of(
                    new PdfDoc.Field("Pending quote", c.quoteAmount() == null ? "Not repairable (no quote)" : peso(c.quoteAmount())),
                    new PdfDoc.Field("Cumulative repair cost", peso(history.cumulativeRepairCost())),
                    new PdfDoc.Field("Calculated BER", c.berPct().toPlainString() + "%"),
                    new PdfDoc.Field("Threshold", history.thresholdPct().stripTrailingZeros().toPlainString() + "%")));

            doc.heading("Maintenance expense ledger");
            List<PdfDoc.Field> ledger = new ArrayList<>();
            for (RepairEntry entry : history.repairs()) {
                ledger.add(new PdfDoc.Field(
                        (entry.whenLabel() == null ? date(entry.createdAt()) : entry.whenLabel()) + " - " + entry.description(),
                        peso(entry.cost()) + "  (" + entry.decision() + ")"));
            }
            if (ledger.isEmpty()) {
                doc.text("No repairs on record.");
            } else {
                doc.keyValues(ledger);
            }

            doc.heading("Decision");
            List<PdfDoc.Field> decision = new ArrayList<>();
            decision.add(new PdfDoc.Field("Status", switch (c.status()) {
                case "APPROVED" -> "APPROVED - CONDEMNED / BER, RETIRED";
                case "OVERRIDDEN" -> "OVERRIDDEN - REPAIR APPROVED";
                default -> "RECOMMENDED - AWAITING PROPERTY CUSTODIAN";
            }));
            if (c.decidedBy() != null) {
                decision.add(new PdfDoc.Field("Decided by", c.decidedBy() + ", " + date(c.decidedAt())));
            }
            if (c.decisionReason() != null) {
                decision.add(new PdfDoc.Field("Reason", c.decisionReason()));
            }
            doc.keyValues(decision);
            doc.note("The system only recommends condemnation; the Property Custodian decides (FR-3.16, FR-3.29). "
                    + "Printed " + date(clock.now()) + ".");
            doc.signatures(List.of("Prepared by (Property Office)", "Property Custodian", "Approved by"));
            return doc.finish();
        }
    }

    private String date(OffsetDateTime at) {
        return at == null ? "-" : DATE.format(at.atZoneSameInstant(clock.zone()));
    }

    private static String peso(BigDecimal amount) {
        if (amount == null) {
            return "-";
        }
        NumberFormat format = NumberFormat.getNumberInstance(Locale.US);
        format.setMinimumFractionDigits(2);
        format.setMaximumFractionDigits(2);
        return "PHP " + format.format(amount);
    }

    private static String text(Object value, String fallback) {
        return value == null || value.toString().isBlank() ? fallback : value.toString();
    }
}
