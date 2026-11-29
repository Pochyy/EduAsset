package edu.cit.eduasset.turnover;

import edu.cit.eduasset.common.AuthenticatedUser;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * API-CONTRACT section 6 {@code POST /units/{assetId}/reissue}: a partial spool going back into an
 * empty compatible slot (FR-2.11).
 *
 * <p>The path sits under {@code /units} but the behaviour belongs to turnover, so it lives here
 * next to the slot rules rather than in the units module. Dev A's
 * {@code GET|PATCH /units/{assetId}} in section 7 is a different controller on the same prefix,
 * which Spring resolves per method and path.
 */
@RestController
@RequestMapping("/units")
public class ReissueController {

    private final TurnoverService service;

    ReissueController(TurnoverService service) {
        this.service = service;
    }

    @PostMapping("/{assetId}/reissue")
    @PreAuthorize("hasAnyRole('LAB_ASSISTANT', 'LAB_MANAGER')")
    public ResponseEntity<ReissueResult> reissue(@PathVariable String assetId,
                                                 @Valid @RequestBody ReissueRequest body,
                                                 @AuthenticationPrincipal AuthenticatedUser actor) {
        return ResponseEntity.ok(service.reissue(assetId, body, actor));
    }
}
