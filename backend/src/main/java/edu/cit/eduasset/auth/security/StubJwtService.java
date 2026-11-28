package edu.cit.eduasset.auth.security;

import edu.cit.eduasset.common.AuthenticatedUser;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/**
 * No-op JwtService for Phase 0. Accepts no tokens and generates a placeholder string.
 * Dev A replaces this class (and removes @Primary) in be/auth; until then the stub keeps the
 * context from failing.
 */
@Component
@Primary
class StubJwtService implements JwtService {

    @Override
    public AuthenticatedUser validate(String token) {
        // Phase 0: no tokens accepted. Dev A replaces this.
        return null;
    }

    @Override
    public String generate(AuthenticatedUser user) {
        return "stub-jwt-replace-in-be-auth";
    }
}
