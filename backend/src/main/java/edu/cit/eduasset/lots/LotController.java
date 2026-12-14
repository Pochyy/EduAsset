package edu.cit.eduasset.lots;

import edu.cit.eduasset.common.AuthenticatedUser;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Lots and issuance: {@code GET /lots} (API-CONTRACT section 7) and SDD {@code POST /issuances}
 * (FR-1.02, FR-3.28). Lots sit in central storage, so lab users see them all and issue from them
 * into their own lab; the custodian can issue to a named lab.
 */
@RestController
public class LotController {

    private final LotService lots;

    LotController(LotService lots) {
        this.lots = lots;
    }

    @GetMapping("/lots")
    @PreAuthorize("hasAnyRole('LAB_ASSISTANT', 'LAB_MANAGER', 'CENTRAL_CUSTODIAN')")
    public List<LotDto> list(@RequestParam(required = false) String itemId) {
        return lots.list(itemId);
    }

    @PostMapping("/issuances")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('LAB_ASSISTANT', 'LAB_MANAGER', 'CENTRAL_CUSTODIAN')")
    public IssuanceResult issue(@RequestBody IssuanceRequest body,
                                @AuthenticationPrincipal AuthenticatedUser actor) {
        return lots.issue(body, actor);
    }
}
