package edu.cit.eduasset.maintenance;

import edu.cit.eduasset.common.AuthenticatedUser;
import edu.cit.eduasset.common.PdfService;
import edu.cit.eduasset.maintenance.RepairDtos.CondemnationDto;
import edu.cit.eduasset.maintenance.RepairDtos.DecisionRequest;
import edu.cit.eduasset.maintenance.RepairDtos.RepairHistory;
import edu.cit.eduasset.maintenance.RepairDtos.RepairLogEntry;
import edu.cit.eduasset.maintenance.RepairDtos.RepairQuoteRequest;
import edu.cit.eduasset.maintenance.RepairDtos.RepairResult;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Repair & BER (SDD Transaction 3.3; FR-3.13 to FR-3.17, FR-3.29). Custodian only: lab users report
 * incidents, but repair and condemnation decisions are the Property Office's (NFR-S1).
 */
@RestController
@PreAuthorize("hasRole('CENTRAL_CUSTODIAN')")
public class RepairController {

    private final RepairService repairs;
    private final PdfService pdf;

    RepairController(RepairService repairs, PdfService pdf) {
        this.repairs = repairs;
        this.pdf = pdf;
    }

    @PostMapping("/units/{assetId}/repairs")
    public RepairResult logQuote(@PathVariable String assetId, @Valid @RequestBody RepairQuoteRequest body,
                                 @AuthenticationPrincipal AuthenticatedUser actor) {
        return repairs.logQuote(assetId, body, actor);
    }

    @GetMapping("/units/{assetId}/repairs")
    public RepairHistory history(@PathVariable String assetId) {
        return repairs.history(assetId);
    }

    @GetMapping("/repairs")
    public List<RepairLogEntry> log() {
        return repairs.log();
    }

    @PostMapping("/repairs/{assetId}/return-to-service")
    public RepairHistory returnToService(@PathVariable String assetId,
                                         @AuthenticationPrincipal AuthenticatedUser actor) {
        return repairs.returnToService(assetId, actor);
    }

    @GetMapping("/condemnations")
    public List<CondemnationDto> condemnations(@RequestParam(required = false) String status) {
        return repairs.condemnations(status);
    }

    @GetMapping("/condemnations/{id}")
    public CondemnationDto condemnation(@PathVariable String id) {
        return repairs.condemnation(id);
    }

    @PutMapping("/condemnations/{id}/decision")
    public CondemnationDto decide(@PathVariable String id, @Valid @RequestBody DecisionRequest body,
                                  @AuthenticationPrincipal AuthenticatedUser actor) {
        return repairs.decide(id, body, actor);
    }

    @GetMapping(value = "/condemnations/{id}/pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    public ResponseEntity<byte[]> form(@PathVariable String id) {
        byte[] bytes = pdf.condemnationForm(id);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.inline().filename(id + ".pdf").build().toString())
                .body(bytes);
    }
}
