package edu.cit.eduasset.units;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.lowagie.text.Element;
import com.lowagie.text.Image;
import com.lowagie.text.Paragraph;
import com.lowagie.text.pdf.PdfPCell;
import edu.cit.eduasset.common.pdf.PdfDoc;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.springframework.stereotype.Component;

/**
 * Printable QR labels (FR-3.03, FR-3.04, SDD {@code GET /units/{assetId}/qr} and
 * {@code POST /qr-sheets}): a sheet of 24 labels per A4 page, 3 across and 8 down, for an ordinary
 * printer (NFR-H1).
 *
 * <p>Each label carries the QR code with the asset ID printed under it. The code
 * encodes the unit's {@code qr_payload} ({@code /items/{assetId}}) and nothing else: status is never
 * encoded (FR-3.03).
 */
@Component
public class QrLabelPdfLayout {

    /** One label's content. */
    public record Label(String assetId, String qrPayload, String itemName) {
    }

    static final int COLUMNS = 3;
    /** 8 rows of 90 pt (720 pt) fit the 734 pt between PdfDoc's A4 margins. */
    static final float CELL_HEIGHT_PT = 90f;
    private static final int QR_PIXELS = 220;
    private static final float QR_SIZE_PT = 52f;

    /** A label sheet; one label yields a one-label sheet, which is how a reprint prints. */
    public byte[] render(String title, List<Label> labels) {
        List<Consumer<PdfPCell>> cells = new ArrayList<>(labels.size());
        for (Label label : labels) {
            cells.add(cell -> fill(cell, label));
        }
        try (PdfDoc doc = PdfDoc.a4(title)) {
            doc.grid(COLUMNS, CELL_HEIGHT_PT, cells);
            return doc.finish();
        }
    }

    private static void fill(PdfPCell cell, Label label) {
        Image qr = qrImage(label.qrPayload());
        qr.scaleAbsolute(QR_SIZE_PT, QR_SIZE_PT);
        qr.setAlignment(Element.ALIGN_CENTER);
        cell.addElement(qr);

        // The asset ID under the code (FR-3.04). The item name is left off: at 24 labels per page
        // there is no room for it without shrinking the code below easy webcam scanning.
        Paragraph id = new Paragraph(label.assetId(), PdfDoc.heading());
        id.setAlignment(Element.ALIGN_CENTER);
        id.setSpacingBefore(1f);
        cell.addElement(id);
    }

    /** The QR code as a black-and-white image (quiet zone of one module, error correction M). */
    static Image qrImage(String payload) {
        try {
            BitMatrix matrix = new QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, QR_PIXELS,
                    QR_PIXELS, Map.of(EncodeHintType.MARGIN, 1,
                            EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M));
            BufferedImage image = new BufferedImage(matrix.getWidth(), matrix.getHeight(),
                    BufferedImage.TYPE_BYTE_BINARY);
            for (int y = 0; y < matrix.getHeight(); y++) {
                for (int x = 0; x < matrix.getWidth(); x++) {
                    image.setRGB(x, y, matrix.get(x, y) ? 0x000000 : 0xFFFFFF);
                }
            }
            return Image.getInstance(image, null);
        } catch (WriterException | IOException ex) {
            throw new IllegalStateException("Could not draw the QR code for " + payload, ex);
        }
    }
}
