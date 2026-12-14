package edu.cit.eduasset.turnover;

import edu.cit.eduasset.common.AuthenticatedUser;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * API-CONTRACT section 6 {@code GET /machine-slots}: the slots themselves, filled or not (FR-2.09).
 *
 * <p>Lab users get their own lab's slots, central users every lab's. The second approver is let in
 * because the read-only Master Ledger names the slot each unit sits in.
 */
@RestController
public class MachineSlotController {

    private final TurnoverService service;

    MachineSlotController(TurnoverService service) {
        this.service = service;
    }

    @GetMapping("/machine-slots")
    @PreAuthorize("hasAnyRole('LAB_ASSISTANT', 'LAB_MANAGER', 'CENTRAL_CUSTODIAN', 'SECOND_APPROVER')")
    public List<MachineSlotDto> list(@RequestParam(required = false) String labId,
                                     @AuthenticationPrincipal AuthenticatedUser actor) {
        return service.machineSlots(labId, actor);
    }
}
