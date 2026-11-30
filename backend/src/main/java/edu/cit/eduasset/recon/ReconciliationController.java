package edu.cit.eduasset.recon;

import edu.cit.eduasset.common.AuthenticatedUser;
import edu.cit.eduasset.common.PageResponse;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * API-CONTRACT §7 {@code /reconciliation-sessions}: the periodic room scan (FR-3.26).
 *
 * <p>The whole flow is {@code CENTRAL_CUSTODIAN} per §2, reads included — and unlike turnover,
 * there is no lab-scoped read here. A reconciliation result names which of a lab's own assets
 * cannot be accounted for, which is the one record the lab holding them should not be the only
 * reader of. Lab staff may be the hands on the scanner, but the session is opened, finished and
 * read by the custodian.
 */
@RestController
@RequestMapping("/reconciliation-sessions")
@PreAuthorize("hasRole('CENTRAL_CUSTODIAN')")
public class ReconciliationController {

    private final ReconciliationService service;

    ReconciliationController(ReconciliationService service) {
        this.service = service;
    }

    /**
     * A page of sessions, newest first. {@code page} defaults to 0 and {@code size} to
     * {@value PageResponse#DEFAULT_SIZE}, capped at {@value PageResponse#MAX_SIZE}.
     */
    @GetMapping
    public ResponseEntity<PageResponse<ReconciliationSessionDto>> list(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return ResponseEntity.ok(service.list(page, size));
    }

    /** Schedule a walk of one room; the response carries {@code nextScanAt}. */
    @PostMapping
    public ResponseEntity<ReconciliationSessionDto> create(
            @Valid @RequestBody NewSessionRequest body,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return ResponseEntity.ok(service.create(body, actor));
    }

    /**
     * Record one scanned asset ID. Idempotent per session — a repeat is
     * {@code 409 DUPLICATE_SCAN} — and an ID matching no unit is accepted and reported as
     * unexpected at finish rather than refused.
     */
    @PostMapping("/{sessionId}/scans")
    public ResponseEntity<ScanRecorded> scan(@PathVariable String sessionId,
                                             @Valid @RequestBody ReconScanRequest body,
                                             @AuthenticationPrincipal AuthenticatedUser actor) {
        return ResponseEntity.ok(service.scan(sessionId, body, actor));
    }

    /**
     * Compare the scans with the room's expected units. Returns {@code matched}, {@code missing}
     * and {@code unexpected}, and raises one {@code RECONCILIATION} flag per discrepancy. Terminal:
     * a second finish is {@code 409 SESSION_FINISHED}.
     */
    @PostMapping("/{sessionId}/finish")
    public ResponseEntity<FinishResult> finish(@PathVariable String sessionId,
                                               @AuthenticationPrincipal AuthenticatedUser actor) {
        return ResponseEntity.ok(service.finish(sessionId, actor));
    }
}
