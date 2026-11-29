package edu.cit.eduasset.turnover;

import edu.cit.eduasset.common.AuthenticatedUser;
import edu.cit.eduasset.common.PageResponse;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * API-CONTRACT section 6 {@code /turnovers}: the 1-to-1 exchange of a consumable in a machine slot.
 *
 * <p>Roles follow section 2 and the flow is deliberately split in two. The lab raises the turnover
 * and scans the spent unit out ({@code LAB_ASSISTANT}, {@code LAB_MANAGER}); the
 * {@code CENTRAL_CUSTODIAN} alone releases the new one. That split is the control: the person
 * holding the cartridge is not the person who authorises issuing its replacement. Reads are open
 * to both and scoped to the caller's own lab in {@link TurnoverService}.
 */
@RestController
@RequestMapping("/turnovers")
public class TurnoverController {

    private final TurnoverService service;

    TurnoverController(TurnoverService service) {
        this.service = service;
    }

    /**
     * A page of turnovers, newest first. {@code status} is a {@code TurnoverStatus} token;
     * {@code page} defaults to 0 and {@code size} to {@value PageResponse#DEFAULT_SIZE}, capped at
     * {@value PageResponse#MAX_SIZE}.
     */
    @GetMapping
    @PreAuthorize("hasAnyRole('LAB_ASSISTANT', 'LAB_MANAGER', 'CENTRAL_CUSTODIAN')")
    public ResponseEntity<PageResponse<TurnoverDto>> list(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return ResponseEntity.ok(service.list(status, page, size, actor));
    }

    /**
     * Raise a turnover against a slot that has a unit in use. An empty slot comes back as
     * {@code 409 EMPTY_SLOT} pointing at {@link #raiseException}.
     */
    @PostMapping
    @PreAuthorize("hasAnyRole('LAB_ASSISTANT', 'LAB_MANAGER')")
    public ResponseEntity<TurnoverDto> raise(@Valid @RequestBody NewTurnoverRequest body,
                                             @AuthenticationPrincipal AuthenticatedUser actor) {
        return ResponseEntity.ok(service.raise(body, actor));
    }

    /**
     * Raise a first-install or defective-on-arrival turnover on a slot with nothing to return.
     * Declared before {@code /{turnoverId}/...} paths cannot collide with it, since this is a
     * {@code POST} to a fixed segment rather than an ID.
     */
    @PostMapping("/exceptions")
    @PreAuthorize("hasAnyRole('LAB_ASSISTANT', 'LAB_MANAGER')")
    public ResponseEntity<TurnoverDto> raiseException(
            @Valid @RequestBody TurnoverExceptionRequest body,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return ResponseEntity.ok(service.raiseException(body, actor));
    }

    /** Scan the spent unit out of the slot (FR-2.06). */
    @PostMapping("/{turnoverId}/scan")
    @PreAuthorize("hasAnyRole('LAB_ASSISTANT', 'LAB_MANAGER')")
    public ResponseEntity<ScanResult> scan(@PathVariable String turnoverId,
                                           @Valid @RequestBody ScanRequest body,
                                           @AuthenticationPrincipal AuthenticatedUser actor) {
        return ResponseEntity.ok(service.scan(turnoverId, body, actor));
    }

    /** Release the new unit into the slot. */
    @PutMapping("/{turnoverId}/approve")
    @PreAuthorize("hasRole('CENTRAL_CUSTODIAN')")
    public ResponseEntity<TurnoverDto> approve(@PathVariable String turnoverId,
                                               @AuthenticationPrincipal AuthenticatedUser actor) {
        return ResponseEntity.ok(service.approve(turnoverId, actor));
    }
}
