package edu.cit.eduasset.audit;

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
 * API-CONTRACT §7 {@code /audit-flags}: the Audit Queue screen's flagged patterns and the reviews
 * that close them.
 *
 * <p>The whole queue is {@code CENTRAL_CUSTODIAN} per §2, reads included: a flag's detail names the
 * units, labs and accounts involved in a suspicious pattern, which is not a lab user's to read even
 * for their own lab.
 */
@RestController
@RequestMapping("/audit-flags")
@PreAuthorize("hasRole('CENTRAL_CUSTODIAN')")
public class AuditFlagController {

    private final AuditQueueService service;

    AuditFlagController(AuditQueueService service) {
        this.service = service;
    }

    /**
     * A page of flags, newest first. {@code type} is an {@code AuditFlagType} token and
     * {@code reviewed} selects the open queue or the Reviewed tab; omitting either returns both.
     * {@code page} defaults to 0 and {@code size} to {@value PageResponse#DEFAULT_SIZE}, capped at
     * {@value PageResponse#MAX_SIZE}.
     */
    @GetMapping
    public ResponseEntity<PageResponse<AuditFlagDto>> list(
            @RequestParam(required = false) String type,
            @RequestParam(required = false) Boolean reviewed,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return ResponseEntity.ok(service.list(type, reviewed, page, size));
    }

    @GetMapping("/{flagId}")
    public ResponseEntity<AuditFlagDto> get(@PathVariable String flagId) {
        return ResponseEntity.ok(service.get(flagId));
    }

    /**
     * Review a flag. The note is required and at least 10 characters; the reviewer and the
     * timestamp are the server's. A {@code VARIANCE} flag is refused with a 409 naming its
     * requisition — those are decided in Requisition Review.
     */
    @PostMapping("/{flagId}/review")
    public ResponseEntity<AuditFlagDto> review(@PathVariable String flagId,
                                               @Valid @RequestBody ReviewRequest body,
                                               @AuthenticationPrincipal AuthenticatedUser actor) {
        return ResponseEntity.ok(service.review(flagId, body, actor));
    }
}
