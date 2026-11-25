package com.muhend.backend.auth.local;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;

/**
 * Configuration cryptographique pour l'authentification locale HS256 (sans Keycloak).
 * Enregistre un {@link JwtDecoder} dédié dès que {@code auth.mode=local}, ce qui court-circuite
 * la configuration OIDC/JWK distante de Spring Security.
 */
@Configuration
public class LocalJwtConfig {

    public static final int MIN_SECRET_BYTES = 32;

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    @ConditionalOnProperty(name = "auth.mode", havingValue = "local")
    public JwtDecoder localJwtDecoder(@Value("${app.auth.local.jwt-secret:}") String secret) {
        SecretKey secretKey = buildHmacSecretKey(secret);
        return NimbusJwtDecoder.withSecretKey(secretKey)
                .macAlgorithm(MacAlgorithm.HS256)
                .build();
    }

    public static SecretKey buildHmacSecretKey(String secret) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException(
                    "app.auth.local.jwt-secret (JWT_SECRET) est obligatoire lorsque auth.mode=local.");
        }
        byte[] keyBytes = secret.trim().getBytes(StandardCharsets.UTF_8);
        if (keyBytes.length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(
                    "app.auth.local.jwt-secret (JWT_SECRET) doit contenir au moins "
                            + MIN_SECRET_BYTES + " octets.");
        }
        return new SecretKeySpec(keyBytes, "HmacSHA256");
    }
}
