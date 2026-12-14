package edu.cit.eduasset.auth;

import edu.cit.eduasset.auth.repository.UserRepository;
import edu.cit.eduasset.auth.security.JwtService;
import edu.cit.eduasset.common.AuthenticatedUser;
import edu.cit.eduasset.common.error.ApiError;
import edu.cit.eduasset.common.error.ApiException;
import edu.cit.eduasset.common.error.ErrorCode;
import java.util.List;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class AuthService {

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final JwtService jwt;

    public AuthService(UserRepository users, PasswordEncoder encoder, JwtService jwt) {
        this.users = users;
        this.encoder = encoder;
        this.jwt = jwt;
    }

    public LoginResponse login(LoginRequest req) {
        boolean byEmail = req.email() != null && !req.email().isBlank();
        boolean byId = req.userId() != null && !req.userId().isBlank();
        if (byEmail == byId) {
            throw ApiException.validation("Request validation failed.", List.of(
                    new ApiError.FieldError("email", "Enter either an email or a user ID.")));
        }
        var user = (byEmail ? users.findByEmail(req.email()) : users.findById(req.userId()))
                .orElseThrow(() -> new ApiException(
                        org.springframework.http.HttpStatus.UNAUTHORIZED,
                        ErrorCode.INVALID_CREDENTIALS, "Invalid email or password."));

        if (user.getPasswordHash() == null || !encoder.matches(req.password(), user.getPasswordHash())) {
            throw new ApiException(org.springframework.http.HttpStatus.UNAUTHORIZED,
                    ErrorCode.INVALID_CREDENTIALS, "Invalid email or password.");
        }

        // Portal check: the user's portal column must match the requested portal.
        String userPortal = user.getPortal();
        if (userPortal == null || !userPortal.equals(req.portal())) {
            throw ApiException.forbidden(ErrorCode.WRONG_PORTAL,
                    "This account does not have access to the " + req.portal() + " portal.");
        }

        var principal = new AuthenticatedUser(
                user.getId(), user.getName(), user.getEmail(),
                user.getRole(), user.getLabId());

        String token = jwt.generate(principal);
        return new LoginResponse(token,
                new UserDto(user.getId(), user.getName(), user.getRole(), userPortal,
                        user.getLabId()));
    }
}
