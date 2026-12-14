package edu.cit.eduasset.replacement;

import edu.cit.eduasset.common.AuthenticatedUser;
import edu.cit.eduasset.replacement.ReplacementDtos.Candidate;
import edu.cit.eduasset.replacement.ReplacementDtos.NewReplacementRequest;
import edu.cit.eduasset.replacement.ReplacementDtos.RejectRequest;
import edu.cit.eduasset.replacement.ReplacementDtos.ReplacementDto;
import edu.cit.eduasset.replacement.ReplacementDtos.ScanOldRequest;
import edu.cit.eduasset.replacement.ReplacementDtos.Verification;
import edu.cit.eduasset.replacement.ReplacementDtos.VerifyNewRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * Verified replacement (SDD Transaction 3.4, API-CONTRACT section 7; FR-3.18 to FR-3.23). The
 * custodian prepares and submits; only the named second approver confirms (NFR-S1).
 */
@RestController
@RequestMapping("/replacements")
public class ReplacementController {

    private final ReplacementService replacements;

    ReplacementController(ReplacementService replacements) {
        this.replacements = replacements;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('CENTRAL_CUSTODIAN', 'SECOND_APPROVER')")
    public List<ReplacementDto> list(@RequestParam(required = false) String status) {
        return replacements.list(status);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('CENTRAL_CUSTODIAN', 'SECOND_APPROVER')")
    public ReplacementDto get(@PathVariable String id) {
        return replacements.get(id);
    }

    @GetMapping("/candidates")
    @PreAuthorize("hasRole('CENTRAL_CUSTODIAN')")
    public List<Candidate> candidates(@RequestParam String requestId) {
        return replacements.candidates(requestId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('CENTRAL_CUSTODIAN')")
    public ReplacementDto create(@Valid @RequestBody NewReplacementRequest body,
                                 @AuthenticationPrincipal AuthenticatedUser actor) {
        return replacements.create(body, actor);
    }

    @PostMapping("/{id}/scan-old")
    @PreAuthorize("hasRole('CENTRAL_CUSTODIAN')")
    public ReplacementDto scanOld(@PathVariable String id, @Valid @RequestBody ScanOldRequest body,
                                  @AuthenticationPrincipal AuthenticatedUser actor) {
        return replacements.scanOld(id, body.assetId(), actor);
    }

    @PostMapping("/{id}/verify-new")
    @PreAuthorize("hasRole('CENTRAL_CUSTODIAN')")
    public Verification verifyNew(@PathVariable String id, @Valid @RequestBody VerifyNewRequest body,
                                  @AuthenticationPrincipal AuthenticatedUser actor) {
        return replacements.verifyNew(id, body.newAssetId(), actor);
    }

    @PostMapping(value = "/{id}/submit", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('CENTRAL_CUSTODIAN')")
    public ReplacementDto submit(@PathVariable String id,
                                 @RequestPart(name = "oldPhoto", required = false) MultipartFile oldPhoto,
                                 @RequestPart(name = "newPhoto", required = false) MultipartFile newPhoto,
                                 @RequestParam(name = "secondApproverId", required = false) String secondApproverId,
                                 @AuthenticationPrincipal AuthenticatedUser actor) {
        return replacements.submit(id, oldPhoto, newPhoto, secondApproverId, actor);
    }

    @PostMapping("/{id}/confirm")
    @PreAuthorize("hasRole('SECOND_APPROVER')")
    public ReplacementDto confirm(@PathVariable String id, @AuthenticationPrincipal AuthenticatedUser actor) {
        return replacements.confirm(id, actor);
    }

    @PostMapping("/{id}/reject")
    @PreAuthorize("hasAnyRole('CENTRAL_CUSTODIAN', 'SECOND_APPROVER')")
    public ReplacementDto reject(@PathVariable String id, @Valid @RequestBody RejectRequest body,
                                 @AuthenticationPrincipal AuthenticatedUser actor) {
        return replacements.reject(id, body.reason(), actor);
    }
}
