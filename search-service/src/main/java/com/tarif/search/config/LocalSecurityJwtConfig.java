package com.tarif.search.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;

/**
 * Configuration JWT locale HS256 (sans Keycloak) pour {@code search-service}.
 */
@Configuration
public class LocalSecurityJwtConfig {

    private static final int MIN_SECRET_BYTES = 32;

    @Bean
    @ConditionalOnProperty(name = "auth.mode", havingValue = "local")
    public JwtDecoder localJwtDecoder(@Value("${app.auth.local.jwt-secret:}") String secret) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException(
                    "app.auth.local.jwt-secret (JWT_SECRET) est obligatoire lorsque auth.mode=local.");
        }
        byte[] keyBytes = secret.trim().getBytes(StandardCharsets.UTF_8);
        if (keyBytes.length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(
                    "app.auth.local.jwt-secret (JWT_SECRET) doit contenir au moins " + MIN_SECRET_BYTES + " octets.");
        }
        SecretKeySpec secretKey = new SecretKeySpec(keyBytes, "HmacSHA256");
        return NimbusJwtDecoder.withSecretKey(secretKey)
                .macAlgorithm(MacAlgorithm.HS256)
                .build();
    }
}
