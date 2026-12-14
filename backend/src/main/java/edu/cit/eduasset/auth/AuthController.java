package edu.cit.eduasset.auth;

import edu.cit.eduasset.common.AuthenticatedUser;
import edu.cit.eduasset.common.enums.Role;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/login")
    public ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest req) {
        return ResponseEntity.ok(authService.login(req));
    }

    @GetMapping("/me")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<UserDto> me(@AuthenticationPrincipal AuthenticatedUser user) {
        return ResponseEntity.ok(
                new UserDto(user.userId(), user.name(), user.role(),
                        portalFor(user.role()), user.labId()));
    }

    private static String portalFor(Role role) {
        return switch (role) {
            case LAB_ASSISTANT, LAB_MANAGER -> "LAB";
            default -> "CENTRAL";
        };
    }
}
