package edu.cit.eduasset.auth.security;

import edu.cit.eduasset.common.AuthenticatedUser;

/**
 * JWT generation and validation. Owned by Dev A (be/auth).
 * Phase 0 stub: validate() always returns null (no token accepted).
 * Replace with the real implementation using jjwt-api.
 */
public interface JwtService {

    /** Returns the validated user, or null if the token is absent/invalid. */
    AuthenticatedUser validate(String token);

    /**
     * Generates an 8-hour JWT for the given user. Called by {@code POST /auth/login}.
     */
    String generate(AuthenticatedUser user);
}
