package edu.cit.eduasset.common.pdf;

import com.lowagie.text.Document;

import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.FontFactory;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.function.Consumer;

/**
 * Reusable OpenPDF building blocks for every EduAsset form: an A4 page, the CIT header band, a
 * label/value table, free-text notes, a signature strip and a fixed-cell grid.
 *
 * <p>Deliberately knows nothing about requisitions, condemnations or labels. Each form keeps its own
 * layout class next to the module that owns it and drives this helper
 * ({@code PurchaseRequisitionPdfLayout} is the worked example), so that changing the wording of one
 * form cannot disturb another, and so the house style lives in exactly one place.
 *
 * <p>Not thread-safe and single-use: create one per document, call {@link #finish()} once.
 *
 * <pre>
 * try (PdfDoc doc = PdfDoc.a4("Purchase Requisition")) {
 *     doc.headerBand("Cebu Institute of Technology - University", "PURCHASE REQUISITION", "PR-2026-0412");
 *     doc.keyValues(List.of(new PdfDoc.Field("Item", "HP LaserJet Toner")));
 *     return doc.finish();
 * }
 * </pre>
 */
public final class PdfDoc implements AutoCloseable {

    /** House style: one accent, one ink, one muted grey, one hairline. */
    private static final Color INK = new Color(0x1F, 0x24, 0x28);
    private static final Color MUTED = new Color(0x5C, 0x66, 0x6B);
    private static final Color HAIRLINE = new Color(0xD8, 0xDE, 0xE1);
    private static final Color BAND = new Color(0xF4, 0xF6, 0xF7);
    private static final Color ACCENT = new Color(0x8A, 0x3A, 0x1E);

    private static final float MARGIN = 48f;

    private final Document document;
    private final ByteArrayOutputStream out;
    private boolean finished;

    private PdfDoc(Rectangle pageSize, String title) {
        this.out = new ByteArrayOutputStream();
        this.document = new Document(pageSize, MARGIN, MARGIN, MARGIN, MARGIN + 12f);
        PdfWriter writer = PdfWriter.getInstance(document, out);
        writer.setPageEvent(new PageFooter(title));
        document.addTitle(title);
        document.addCreator("EduAsset");
        document.open();
    }

    /** A portrait A4 document. {@code title} goes in the PDF metadata and the page footer. */
    public static PdfDoc a4(String title) {
        return new PdfDoc(PageSize.A4, title);
    }

    /** A landscape A4 document, for wide tables and label sheets. */
    public static PdfDoc a4Landscape(String title) {
        return new PdfDoc(PageSize.A4.rotate(), title);
    }

    // -------------------------------------------------------------------------
    // Fonts
    // -------------------------------------------------------------------------

    public static Font title() {
        return FontFactory.getFont(FontFactory.HELVETICA_BOLD, 16f, Font.NORMAL, INK);
    }

    public static Font heading() {
        return FontFactory.getFont(FontFactory.HELVETICA_BOLD, 10.5f, Font.NORMAL, ACCENT);
    }

    public static Font label() {
        return FontFactory.getFont(FontFactory.HELVETICA, 9f, Font.NORMAL, MUTED);
    }

    public static Font value() {
        return FontFactory.getFont(FontFactory.HELVETICA_BOLD, 10f, Font.NORMAL, INK);
    }

    public static Font body() {
        return FontFactory.getFont(FontFactory.HELVETICA, 9.5f, Font.NORMAL, INK);
    }

    public static Font small() {
        return FontFactory.getFont(FontFactory.HELVETICA, 7.5f, Font.NORMAL, MUTED);
    }

    // -------------------------------------------------------------------------
    // Blocks
    // -------------------------------------------------------------------------

    /**
     * The masthead every EduAsset form opens with: issuing office, form name, and a reference line
     * (document number, date, whatever identifies this copy).
     */
    public PdfDoc headerBand(String office, String formTitle, String reference) {
        PdfPTable band = fullWidthTable(1);
        PdfPCell cell = new PdfPCell();
        cell.setBackgroundColor(BAND);
        cell.setBorderColor(HAIRLINE);
        cell.setBorderWidth(0.6f);
        cell.setPadding(12f);

        cell.addElement(paragraph(office, label()));
        cell.addElement(paragraph(formTitle, title()));
        if (reference != null && !reference.isBlank()) {
            cell.addElement(paragraph(reference, label()));
        }
        band.addCell(cell);
        return add(band, 0f, 16f);
    }

    /** A small accent-coloured section heading. */
    public PdfDoc heading(String text) {
        return add(paragraph(text.toUpperCase(), heading()), 6f, 6f);
    }

    /** A paragraph of ordinary body text. */
    public PdfDoc text(String text) {
        return add(paragraph(text, body()), 0f, 8f);
    }

    /**
     * A boxed note for the standing conditions a form has to carry (approval route, retention
     * rules, disclaimers).
     */
    public PdfDoc note(String text) {
        PdfPTable table = fullWidthTable(1);
        PdfPCell cell = new PdfPCell(new Phrase(text, body()));
        cell.setBackgroundColor(BAND);
        cell.setBorderColor(HAIRLINE);
        cell.setBorderWidth(0.6f);
        cell.setPadding(10f);
        table.addCell(cell);
        return add(table, 10f, 6f);
    }

    /** One row of a {@link #keyValues} table. */
    public record Field(String label, String value) {
    }

    /**
     * The two-column label/value table that carries the body of most forms: hairline rules,
     * label left, value right-aligned, alternating row tint.
     */
    public PdfPTable keyValues(List<Field> fields) {
        PdfPTable table = fullWidthTable(new float[] {52f, 48f});
        boolean tint = false;
        for (Field field : fields) {
            table.addCell(bodyCell(field.label(), label(), Element.ALIGN_LEFT, tint));
            table.addCell(bodyCell(field.value(), value(), Element.ALIGN_RIGHT, tint));
            tint = !tint;
        }
        add(table, 0f, 12f);
        return table;
    }

    /**
     * A signature strip: one ruled line per caption, laid out side by side, for the approvals a
     * printed form collects by hand.
     */
    public PdfDoc signatures(List<String> captions) {
        if (captions.isEmpty()) {
            return this;
        }
        PdfPTable table = fullWidthTable(captions.size());
        for (String caption : captions) {
            PdfPCell cell = new PdfPCell();
            cell.setBorder(Rectangle.NO_BORDER);
            cell.setPaddingTop(26f);
            cell.setPaddingRight(14f);

            PdfPTable rule = new PdfPTable(1);
            rule.setWidthPercentage(100f);
            PdfPCell line = new PdfPCell(new Phrase(" ", small()));
            line.setBorder(Rectangle.TOP);
            line.setBorderColor(INK);
            line.setBorderWidth(0.7f);
            line.setPaddingTop(2f);
            rule.addCell(line);

            cell.addElement(rule);
            cell.addElement(paragraph(caption, small()));
            table.addCell(cell);
        }
        return add(table, 18f, 0f);
    }

    /**
     * A grid of equally sized cells that flows across pages: the primitive behind sheets of QR
     * labels. Each cell's content is composed by the caller, so this helper stays free of any
     * knowledge of what a label says.
     *
     * @param columns      cells per row
     * @param cellHeightPt fixed cell height in points, so the grid lines up with pre-cut stock
     * @param cells        one renderer per cell, called in order
     */
    public PdfDoc grid(int columns, float cellHeightPt, List<Consumer<PdfPCell>> cells) {
        if (columns < 1) {
            throw new IllegalArgumentException("A grid needs at least one column.");
        }
        PdfPTable table = fullWidthTable(columns);
        for (Consumer<PdfPCell> renderer : cells) {
            PdfPCell cell = new PdfPCell();
            cell.setFixedHeight(cellHeightPt);
            cell.setBorderColor(HAIRLINE);
            cell.setBorderWidth(0.5f);
            cell.setPadding(6f);
            cell.setHorizontalAlignment(Element.ALIGN_CENTER);
            cell.setVerticalAlignment(Element.ALIGN_MIDDLE);
            renderer.accept(cell);
            table.addCell(cell);
        }
        // Pad the last row so every cell keeps its border and the sheet stays rectangular.
        int remainder = cells.size() % columns;
        if (remainder != 0) {
            for (int i = remainder; i < columns; i++) {
                PdfPCell blank = new PdfPCell(new Phrase(" ", small()));
                blank.setFixedHeight(cellHeightPt);
                blank.setBorderColor(HAIRLINE);
                blank.setBorderWidth(0.5f);
                table.addCell(blank);
            }
        }
        return add(table, 0f, 8f);
    }

    /** Starts a fresh page. */
    public PdfDoc newPage() {
        document.newPage();
        return this;
    }

    /** Adds any OpenPDF element directly, for layouts these blocks do not cover. */
    public PdfDoc add(Element element) {
        document.add(element);
        return this;
    }

    // -------------------------------------------------------------------------
    // Finishing
    // -------------------------------------------------------------------------

    /**
     * Closes the document and returns the bytes. Call once; afterwards this instance is spent.
     *
     * @return a complete PDF, ready to stream as {@code application/pdf}
     */
    public byte[] finish() {
        if (!finished) {
            document.close();
            finished = true;
        }
        return out.toByteArray();
    }

    /**
     * Releases the document if {@link #finish()} was never reached, so a layout that throws
     * half-way does not leave an open document behind. Closing after finish is a no-op.
     *
     * <p>Swallows everything OpenPDF raises here, including the {@code ExceptionConverter} thrown
     * when the document has no pages at all. This runs while another exception is already
     * unwinding, and that exception is the one worth seeing.
     */
    @Override
    public void close() {
        if (!finished) {
            finished = true;
            try {
                document.close();
            } catch (RuntimeException ignored) {
                // Nothing useful to do while unwinding another failure.
            }
        }
    }

    // -------------------------------------------------------------------------
    // Internals
    // -------------------------------------------------------------------------

    private PdfDoc add(Element element, float spaceBefore, float spaceAfter) {
        if (spaceBefore > 0f) {
            document.add(spacer(spaceBefore));
        }
        document.add(element);
        if (spaceAfter > 0f) {
            document.add(spacer(spaceAfter));
        }
        return this;
    }

    private static Paragraph spacer(float height) {
        Paragraph p = new Paragraph(" ", FontFactory.getFont(FontFactory.HELVETICA, 1f));
        p.setSpacingAfter(height);
        return p;
    }

    private static Paragraph paragraph(String text, Font font) {
        Paragraph p = new Paragraph(text == null ? "" : text, font);
        p.setLeading(font.getSize() * 1.35f);
        return p;
    }

    private static PdfPCell bodyCell(String text, Font font, int alignment, boolean tint) {
        PdfPCell cell = new PdfPCell(new Phrase(text == null ? "-" : text, font));
        cell.setHorizontalAlignment(alignment);
        cell.setPaddingTop(6f);
        cell.setPaddingBottom(6f);
        cell.setPaddingLeft(10f);
        cell.setPaddingRight(10f);
        cell.setBorder(Rectangle.BOTTOM);
        cell.setBorderColor(HAIRLINE);
        cell.setBorderWidth(0.5f);
        if (tint) {
            cell.setBackgroundColor(BAND);
        }
        return cell;
    }

    private static PdfPTable fullWidthTable(int columns) {
        PdfPTable table = new PdfPTable(columns);
        table.setWidthPercentage(100f);
        return table;
    }

    private static PdfPTable fullWidthTable(float[] widths) {
        PdfPTable table = new PdfPTable(widths);
        table.setWidthPercentage(100f);
        return table;
    }

    /** Footer on every page: the form name on the left, the page number on the right. */
    private static final class PageFooter extends com.lowagie.text.pdf.PdfPageEventHelper {

        private final String formName;

        private PageFooter(String formName) {
            this.formName = formName;
        }

        @Override
        public void onEndPage(PdfWriter writer, Document doc) {
            Rectangle page = doc.getPageSize();
            com.lowagie.text.pdf.ColumnText.showTextAligned(
                    writer.getDirectContent(), Element.ALIGN_LEFT,
                    new Phrase("EduAsset - " + formName, small()),
                    page.getLeft(MARGIN), page.getBottom(MARGIN - 18f), 0f);
            com.lowagie.text.pdf.ColumnText.showTextAligned(
                    writer.getDirectContent(), Element.ALIGN_RIGHT,
                    new Phrase("Page " + writer.getPageNumber(), small()),
                    page.getRight(MARGIN), page.getBottom(MARGIN - 18f), 0f);
        }
    }
}
