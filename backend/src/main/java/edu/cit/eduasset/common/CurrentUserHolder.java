package edu.cit.eduasset.common;

import edu.cit.eduasset.common.enums.Role;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/**
 * Production implementation of CurrentUser backed by the Spring SecurityContextHolder.
 * Populated by JwtAuthFilter (Dev A's auth module) after JWT validation.
 * Phase 0 stub: returns a fixed system actor so the app starts; replace in be/auth.
 */
@Component
public class CurrentUserHolder implements CurrentUser {

    @Override
    public String userId() {
        return principal() == null ? "system" : principal().userId();
    }

    @Override
    public String name() {
        return principal() == null ? "System" : principal().name();
    }

    @Override
    public String account() {
        return principal() == null ? "system@eduasset.local" : principal().account();
    }

    @Override
    public Role role() {
        return principal() == null ? Role.CENTRAL_CUSTODIAN : principal().role();
    }

    @Override
    public String labId() {
        return principal() == null ? null : principal().labId();
    }

    @Override
    public boolean canAccessLab(String labId) {
        if (principal() == null) return true;
        return principal().canAccessLab(labId);
    }

    // Set by JwtAuthFilter.
    private AuthenticatedUser principal() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof AuthenticatedUser)) {
            return null;
        }
        return (AuthenticatedUser) auth.getPrincipal();
    }
}
