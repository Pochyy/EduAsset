package edu.cit.eduasset.demand.policy;

import edu.cit.eduasset.common.AuthenticatedUser;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** API-CONTRACT §5 {@code /settings/policy}. CENTRAL_CUSTODIAN only, both verbs. */
@RestController
@RequestMapping("/settings/policy")
@PreAuthorize("hasRole('CENTRAL_CUSTODIAN')")
public class PolicyController {

    private final PolicyService service;

    PolicyController(PolicyService service) {
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<PolicyDto> get() {
        return ResponseEntity.ok(service.current());
    }

    @PutMapping
    public ResponseEntity<PolicyDto> put(@Valid @RequestBody PolicyDto body,
                                         @AuthenticationPrincipal AuthenticatedUser actor) {
        return ResponseEntity.ok(service.update(body, actor));
    }
}
