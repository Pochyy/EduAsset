package edu.cit.eduasset.common;

import edu.cit.eduasset.common.enums.Role;

/**
 * Convenience wrapper around the authenticated principal. Populated by JwtAuthFilter and readable
 * from any bean or @PreAuthorize SpEL via SecurityContextHolder.
 * Dev A owns the implementation; everyone else uses this interface.
 */
public interface CurrentUser {

    String userId();

    String name();

    String account();

    Role role();

    /** The lab this user belongs to; null for central users. */
    String labId();

    /** True when this user belongs to the given lab. CENTRAL users always return true. */
    boolean canAccessLab(String labId);
}
