package com.muhend.backend.auth.local;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;

/**
 * Émet des jetons JWT HS256 compatibles avec {@code SecurityConfig} et {@code search-service}
 * (claims {@code sub}, {@code preferred_username}, {@code email}, {@code realm_access.roles}).
 */
@Service
@ConditionalOnProperty(name = "auth.mode", havingValue = "local")
public class LocalJwtService {

    private final JwtEncoder jwtEncoder;
    private final long expirationSeconds;
    private final Clock clock;

    @Autowired
    public LocalJwtService(
            @Value("${app.auth.local.jwt-secret:}") String secret,
            @Value("${app.auth.local.jwt-expiration-seconds:43200}") long expirationSeconds) {
        this(secret, expirationSeconds, Clock.systemUTC());
    }

    LocalJwtService(String secret, long expirationSeconds, Clock clock) {
        SecretKey key = LocalJwtConfig.buildHmacSecretKey(secret);
        this.jwtEncoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
        this.expirationSeconds = expirationSeconds > 0 ? expirationSeconds : 43200L;
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    public long getExpirationSeconds() {
        return expirationSeconds;
    }

    public String generateToken(LocalUser user) {
        Instant now = Instant.now(clock);
        Instant expiresAt = now.plusSeconds(expirationSeconds);

        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .subject(user.getId())
                .issuedAt(now)
                .expiresAt(expiresAt)
                .claim("preferred_username", user.getUsername())
                .claim("email", user.getEmail())
                .claim("realm_access", Map.of("roles", user.getRoleList()))
                .claim("pwd_change_required", user.isMustChangePassword());

        if (user.getFirstName() != null && !user.getFirstName().isBlank()) {
            claims.claim("given_name", user.getFirstName());
        }
        if (user.getLastName() != null && !user.getLastName().isBlank()) {
            claims.claim("family_name", user.getLastName());
        }

        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        return jwtEncoder.encode(JwtEncoderParameters.from(header, claims.build())).getTokenValue();
    }
}
