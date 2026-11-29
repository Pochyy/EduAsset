package edu.cit.eduasset.turnover;

import edu.cit.eduasset.common.AuthenticatedUser;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * API-CONTRACT section 6 {@code GET /labs/{labId}/inventory}: what a lab currently has in its
 * machine slots, plus the partial spools waiting to go back into one.
 *
 * <p>The role check lets any authenticated portal user through; the lab check is in
 * {@link TurnoverService#labInventory}, which refuses a lab user asking about a lab that is not
 * theirs. Keeping it there rather than in SpEL means the 403 carries the contract's error shape
 * and names the lab.
 */
@RestController
@RequestMapping("/labs")
public class LabInventoryController {

    private final TurnoverService service;

    LabInventoryController(TurnoverService service) {
        this.service = service;
    }

    @GetMapping("/{labId}/inventory")
    @PreAuthorize("hasAnyRole('LAB_ASSISTANT', 'LAB_MANAGER', 'CENTRAL_CUSTODIAN')")
    public ResponseEntity<List<LabInventoryRow>> inventory(
            @PathVariable String labId,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return ResponseEntity.ok(service.labInventory(labId, actor));
    }
}
