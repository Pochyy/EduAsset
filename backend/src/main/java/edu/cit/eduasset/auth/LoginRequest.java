package edu.cit.eduasset.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/**
 * The account is named by {@code email}, or by {@code userId} when a second approver confirms at the
 * custodian's screen, which knows their ID but not their email. {@link AuthService} requires
 * exactly one of them.
 */
public record LoginRequest(
        @Email String email,
        String userId,
        @NotBlank String password,
        @NotNull @Pattern(regexp = "CENTRAL|LAB") String portal
) {}
