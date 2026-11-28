package edu.cit.eduasset.auth.security;

import edu.cit.eduasset.common.AuthenticatedUser;
import edu.cit.eduasset.common.enums.Role;
import edu.cit.eduasset.config.EduAssetProperties;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import javax.crypto.SecretKey;
import org.springframework.stereotype.Component;

@Component
class JwtServiceImpl implements JwtService {

    private final SecretKey key;
    private final int ttlHours;

    JwtServiceImpl(EduAssetProperties props) {
        String secret = props.jwt().secret();
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.ttlHours = props.jwt().ttlHours() > 0 ? props.jwt().ttlHours() : 8;
    }

    @Override
    public String generate(AuthenticatedUser user) {
        Date now = new Date();
        Date exp = Date.from(now.toInstant().plus(ttlHours, ChronoUnit.HOURS));
        return Jwts.builder()
                .subject(user.userId())
                .claim("name", user.name())
                .claim("account", user.account())
                .claim("role", user.role().name())
                .claim("labId", user.labId())
                .issuedAt(now)
                .expiration(exp)
                .signWith(key)
                .compact();
    }

    @Override
    public AuthenticatedUser validate(String token) {
        try {
            var claims = Jwts.parser()
                    .verifyWith(key)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
            return new AuthenticatedUser(
                    claims.getSubject(),
                    claims.get("name", String.class),
                    claims.get("account", String.class),
                    Role.valueOf(claims.get("role", String.class)),
                    claims.get("labId", String.class));
        } catch (JwtException | IllegalArgumentException e) {
            return null;
        }
    }
}
