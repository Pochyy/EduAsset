package edu.cit.eduasset.units;

import edu.cit.eduasset.common.PdfService;
import java.util.List;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Printable QR labels as PDFs (SDD: {@code GET /units/{assetId}/qr}, {@code POST /qr-sheets};
 * FR-3.03, FR-3.04). Custodian only, like intake and the reprint they follow.
 *
 * <p>Printing a label records nothing by itself: a reprint is recorded by
 * {@code POST /units/{assetId}/reprint-qr}, which the Master Ledger calls first.
 */
@RestController
public class QrSheetController {

    /** {@code POST /qr-sheets} body. */
    public record QrSheetRequest(List<String> assetIds) {
    }

    private final PdfService pdf;

    QrSheetController(PdfService pdf) {
        this.pdf = pdf;
    }

    @GetMapping(value = "/units/{assetId}/qr", produces = MediaType.APPLICATION_PDF_VALUE)
    @PreAuthorize("hasRole('CENTRAL_CUSTODIAN')")
    public ResponseEntity<byte[]> label(@PathVariable String assetId) {
        return pdfResponse(assetId + "-label.pdf", pdf.labelSheet(List.of(assetId)));
    }

    @PostMapping(value = "/qr-sheets", produces = MediaType.APPLICATION_PDF_VALUE)
    @PreAuthorize("hasRole('CENTRAL_CUSTODIAN')")
    public ResponseEntity<byte[]> sheet(@RequestBody QrSheetRequest body) {
        return pdfResponse("qr-labels.pdf", pdf.labelSheet(body == null ? List.of() : body.assetIds()));
    }

    private static ResponseEntity<byte[]> pdfResponse(String filename, byte[] bytes) {
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.inline().filename(filename).build().toString())
                .body(bytes);
    }
}
