package edu.cit.eduasset.common.pdf;

import com.lowagie.text.Phrase;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The shared PDF helpers on their own, with no Spring context and no database: these are the blocks
 * Dev B builds the condemnation form and the label sheets from, so they have to hold up outside the
 * requisition flow.
 */
class PdfDocTest {

    private static String asText(byte[] pdf) {
        return new String(pdf, StandardCharsets.ISO_8859_1);
    }

    @Test
    @DisplayName("a document built from the shared blocks is a complete PDF")
    void buildsACompleteDocument() {
        byte[] pdf;
        try (PdfDoc doc = PdfDoc.a4("Test Form")) {
            doc.headerBand("Property Office", "TEST FORM", "TF-0001");
            doc.heading("Details");
            doc.keyValues(List.of(
                    new PdfDoc.Field("Item", "HP LaserJet Toner"),
                    new PdfDoc.Field("Quantity", "4 cartridges")));
            doc.text("Body copy.");
            doc.note("Standing conditions.");
            doc.signatures(List.of("Prepared by", "Approved by"));
            pdf = doc.finish();
        }

        assertThat(asText(pdf)).startsWith("%PDF-").contains("%%EOF");
        assertThat(pdf.length).isGreaterThan(1000);
    }

    @Test
    @DisplayName("a label grid pads its last row and flows onto further pages")
    void labelGridFlowsAcrossPages() throws java.io.IOException {
        // 24 labels per A4 page is the intake sheet; 30 cells must therefore need two pages.
        List<Consumer<com.lowagie.text.pdf.PdfPCell>> cells = new ArrayList<>();
        for (int i = 1; i <= 30; i++) {
            String assetId = "KB-%04d".formatted(i);
            cells.add(cell -> cell.addElement(new Phrase(assetId, PdfDoc.small())));
        }

        byte[] pdf;
        try (PdfDoc doc = PdfDoc.a4("Label Sheet")) {
            // 4 columns at 120pt is the 24-per-A4 geometry: 6 rows fill one page.
            doc.grid(4, 120f, cells);
            pdf = doc.finish();
        }

        assertThat(asText(pdf)).startsWith("%PDF-").contains("%%EOF");
        // The footer stamps every page, so its count is the page count.
        assertThat(pageCount(pdf))
                .as("30 cells at 4 per row do not fit on one page")
                .isGreaterThan(1);
    }

    @Test
    @DisplayName("an empty signature strip and an empty grid are both allowed")
    void toleratesEmptyBlocks() {
        byte[] pdf;
        try (PdfDoc doc = PdfDoc.a4("Empty")) {
            doc.signatures(List.of());
            doc.grid(2, 40f, List.of());
            pdf = doc.finish();
        }
        assertThat(asText(pdf)).startsWith("%PDF-").contains("%%EOF");
    }

    @Test
    @DisplayName("a grid needs at least one column")
    void rejectsAColumnlessGrid() {
        try (PdfDoc doc = PdfDoc.a4("Bad")) {
            assertThatThrownBy(() -> doc.grid(0, 40f, List.of()))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    @DisplayName("finish is idempotent and close after finish is a no-op")
    void finishIsIdempotent() {
        PdfDoc doc = PdfDoc.a4("Once");
        doc.text("One line.");
        byte[] first = doc.finish();
        byte[] second = doc.finish();
        doc.close();

        assertThat(second).isEqualTo(first);
    }

    @Test
    @DisplayName("landscape A4 is available for wide sheets")
    void landscapeIsAvailable() {
        byte[] pdf;
        try (PdfDoc doc = PdfDoc.a4Landscape("Wide")) {
            doc.text("Sideways.");
            pdf = doc.finish();
        }
        assertThat(asText(pdf)).startsWith("%PDF-").contains("%%EOF");
    }

    /** Reads the finished bytes back, which also proves they parse as a real PDF. */
    private static int pageCount(byte[] pdf) throws java.io.IOException {
        com.lowagie.text.pdf.PdfReader reader = new com.lowagie.text.pdf.PdfReader(pdf);
        try {
            return reader.getNumberOfPages();
        } finally {
            reader.close();
        }
    }
}
