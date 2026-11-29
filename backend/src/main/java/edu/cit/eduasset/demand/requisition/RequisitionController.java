package edu.cit.eduasset.demand.requisition;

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
 * API-CONTRACT §5 {@code /requisitions}: a lab's consumable requests, the consumption variance
 * computed for each, and the Custodian's decision on the ones that lock.
 *
 * <p>Roles follow §2. Labs raise requisitions ({@code LAB_ASSISTANT}, {@code LAB_MANAGER}) and the
 * {@code CENTRAL_CUSTODIAN} reviews them, so submission and decision are disjoint: the custodian
 * does not raise lab requests, and a lab cannot decide its own. Reads are open to both, scoped to
 * the caller's own lab in {@link RequisitionService}.
 */
@RestController
@RequestMapping("/requisitions")
public class RequisitionController {

    private final RequisitionService service;

    RequisitionController(RequisitionService service) {
        this.service = service;
    }

    /** Raise a requisition. The server computes the variance, band and status. */
    @PostMapping
    @PreAuthorize("hasAnyRole('LAB_ASSISTANT', 'LAB_MANAGER')")
    public ResponseEntity<RequisitionDto> submit(@Valid @RequestBody NewRequisitionRequest body,
                                                 @AuthenticationPrincipal AuthenticatedUser actor) {
        return ResponseEntity.ok(service.submit(body, actor));
    }

    /**
     * A page of requisitions, newest first. {@code status} is a {@code RequisitionStatus} token;
     * {@code page} defaults to 0 and {@code size} to {@value PageResponse#DEFAULT_SIZE}, capped at
     * {@value PageResponse#MAX_SIZE}.
     */
    @GetMapping
    @PreAuthorize("hasAnyRole('LAB_ASSISTANT', 'LAB_MANAGER', 'CENTRAL_CUSTODIAN')")
    public ResponseEntity<PageResponse<RequisitionDto>> list(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return ResponseEntity.ok(service.list(status, page, size, actor));
    }

    /**
     * The FR-1.16 term variance report. Declared before {@code /{id}} so {@code term-report} is
     * not swallowed as a requisition ID.
     */
    @GetMapping("/term-report")
    @PreAuthorize("hasRole('CENTRAL_CUSTODIAN')")
    public ResponseEntity<TermReportDto> termReport(@RequestParam(required = false) String term) {
        return ResponseEntity.ok(service.termReport(term));
    }

    @GetMapping("/{requisitionId}")
    @PreAuthorize("hasAnyRole('LAB_ASSISTANT', 'LAB_MANAGER', 'CENTRAL_CUSTODIAN')")
    public ResponseEntity<RequisitionDto> get(@PathVariable String requisitionId,
                                              @AuthenticationPrincipal AuthenticatedUser actor) {
        return ResponseEntity.ok(service.get(requisitionId, actor));
    }

    /** Confirm a locked requisition after review (FR-1.14). */
    @PostMapping("/{requisitionId}/approve")
    @PreAuthorize("hasRole('CENTRAL_CUSTODIAN')")
    public ResponseEntity<RequisitionDto> approve(@PathVariable String requisitionId,
                                                  @AuthenticationPrincipal AuthenticatedUser actor) {
        return ResponseEntity.ok(service.approve(requisitionId, actor));
    }

    /** Refuse a locked requisition. The reason is required and kept on the row. */
    @PostMapping("/{requisitionId}/reject")
    @PreAuthorize("hasRole('CENTRAL_CUSTODIAN')")
    public ResponseEntity<RequisitionDto> reject(@PathVariable String requisitionId,
                                                 @Valid @RequestBody RejectRequest body,
                                                 @AuthenticationPrincipal AuthenticatedUser actor) {
        return ResponseEntity.ok(service.reject(requisitionId, body, actor));
    }
}
