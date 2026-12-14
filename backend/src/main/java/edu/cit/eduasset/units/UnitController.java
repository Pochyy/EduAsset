package edu.cit.eduasset.units;

import com.fasterxml.jackson.databind.JsonNode;
import edu.cit.eduasset.common.AuthenticatedUser;
import edu.cit.eduasset.common.PageResponse;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * API-CONTRACT section 7, the Master Ledger: {@code GET /units}, {@code GET /units/{assetId}},
 * {@code PATCH /units/{assetId}}, {@code PUT /units/{assetId}/status} (FR-3.08/3.09) and
 * {@code POST /units/{assetId}/reprint-qr}.
 *
 * <p>The reads are open to every portal role, but lab users are scoped to their own lab: the list
 * holds only their lab's units, another lab's unit is 404, and the detail carries no history.
 * Changes and reprints are {@code CENTRAL_CUSTODIAN} only.
 *
 * <p>{@code POST /units/{assetId}/reissue} lives in the turnover module ({@code ReissueController}).
 */
@RestController
@RequestMapping("/units")
public class UnitController {

    private final UnitLedgerService service;
    private final UnitStatusChangeService statusChanges;

    UnitController(UnitLedgerService service, UnitStatusChangeService statusChanges) {
        this.service = service;
        this.statusChanges = statusChanges;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('LAB_ASSISTANT', 'LAB_MANAGER', 'CENTRAL_CUSTODIAN', 'SECOND_APPROVER')")
    public PageResponse<UnitDto> list(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String inventoryStatus,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return service.list(q, category, inventoryStatus, page, size, actor);
    }

    @GetMapping("/{assetId}")
    @PreAuthorize("hasAnyRole('LAB_ASSISTANT', 'LAB_MANAGER', 'CENTRAL_CUSTODIAN', 'SECOND_APPROVER')")
    public UnitDetailDto detail(@PathVariable String assetId,
                                @AuthenticationPrincipal AuthenticatedUser actor) {
        return service.detail(assetId, actor);
    }

    @PatchMapping("/{assetId}")
    @PreAuthorize("hasRole('CENTRAL_CUSTODIAN')")
    public UnitDetailDto update(@PathVariable String assetId,
                                @RequestBody JsonNode body,
                                @AuthenticationPrincipal AuthenticatedUser actor) {
        return service.update(assetId, body, actor);
    }

    /** FR-3.08, FR-3.09: a direct status or health change from the Master Ledger, with a reason. */
    @PutMapping("/{assetId}/status")
    @PreAuthorize("hasRole('CENTRAL_CUSTODIAN')")
    public UnitDetailDto changeStatus(@PathVariable String assetId,
                                      @Valid @RequestBody UnitStatusChangeRequest body,
                                      @AuthenticationPrincipal AuthenticatedUser actor) {
        return statusChanges.change(assetId, body, actor);
    }

    @PostMapping("/{assetId}/reprint-qr")
    @PreAuthorize("hasRole('CENTRAL_CUSTODIAN')")
    public QrLabelDto reprintQr(@PathVariable String assetId,
                                @AuthenticationPrincipal AuthenticatedUser actor) {
        return service.reprintQr(assetId, actor);
    }
}
