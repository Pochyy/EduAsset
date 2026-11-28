package edu.cit.eduasset.common;

import edu.cit.eduasset.common.enums.Role;
import java.util.Collection;
import java.util.List;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

/**
 * Stored in SecurityContextHolder after JWT validation (Dev A's auth module).
 * Phase 0: data class only — JwtAuthFilter sets it; SecurityConfig reads it for @PreAuthorize.
 */
public final class AuthenticatedUser implements UserDetails, CurrentUser {

    private final String userId;
    private final String name;
    private final String account;
    private final Role role;
    private final String labId;

    public AuthenticatedUser(String userId, String name, String account, Role role, String labId) {
        this.userId = userId;
        this.name = name;
        this.account = account;
        this.role = role;
        this.labId = labId;
    }

    @Override public String userId() { return userId; }
    @Override public String name() { return name; }
    @Override public String account() { return account; }
    @Override public Role role() { return role; }
    @Override public String labId() { return labId; }

    @Override
    public boolean canAccessLab(String lab) {
        if (role == Role.CENTRAL_CUSTODIAN || role == Role.SECOND_APPROVER) return true;
        return lab != null && lab.equals(labId);
    }

    // UserDetails
    @Override public String getUsername() { return account; }
    @Override public String getPassword() { return null; }
    @Override public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of(new SimpleGrantedAuthority("ROLE_" + role.name()));
    }
    @Override public boolean isAccountNonExpired() { return true; }
    @Override public boolean isAccountNonLocked() { return true; }
    @Override public boolean isCredentialsNonExpired() { return true; }
    @Override public boolean isEnabled() { return true; }
}
