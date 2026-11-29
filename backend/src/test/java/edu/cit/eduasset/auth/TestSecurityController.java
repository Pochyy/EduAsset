package edu.cit.eduasset.auth;

import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Test-only controller. Loaded only when the "test" profile is active;
 * never compiled into the production jar. Provides role-check probe endpoints.
 */
@RestController
@RequestMapping("/auth")
@Profile("test")
class TestSecurityController {

    @GetMapping("/admin-check")
    @PreAuthorize("hasRole('CENTRAL_CUSTODIAN')")
    ResponseEntity<Void> adminCheck() {
        return ResponseEntity.noContent().build();
    }
}
