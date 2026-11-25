package com.muhend.backend.auth.local;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocalJwtServiceTest {

    private static final String TEST_SECRET = "0123456789abcdef0123456789abcdef_tci_local_secret";

    @Test
    void generateToken_shouldProduceValidHs256JwtWithKeycloakCompatibleClaims() {
        Instant fixedNow = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Clock fixedClock = Clock.fixed(fixedNow, ZoneOffset.UTC);
        LocalJwtService jwtService = new LocalJwtService(TEST_SECRET, 3600L, fixedClock);
        JwtDecoder decoder = new LocalJwtConfig().localJwtDecoder(TEST_SECRET);

        LocalUser user = LocalUser.builder()
                .id("user-uuid-123")
                .username("ali@cabinet.dz")
                .email("ali@cabinet.dz")
                .firstName("Ali")
                .lastName("Ben")
                .roles("USER,COLLABORATOR,ORGANIZATION")
                .mustChangePassword(true)
                .enabled(true)
                .build();

        String token = jwtService.generateToken(user);
        Jwt decoded = decoder.decode(token);

        assertEquals("user-uuid-123", decoded.getSubject());
        assertEquals("ali@cabinet.dz", decoded.getClaimAsString("preferred_username"));
        assertEquals("ali@cabinet.dz", decoded.getClaimAsString("email"));
        assertEquals("Ali", decoded.getClaimAsString("given_name"));
        assertEquals("Ben", decoded.getClaimAsString("family_name"));
        assertTrue(Boolean.TRUE.equals(decoded.getClaimAsBoolean("pwd_change_required")));
        assertEquals(fixedNow.plusSeconds(3600L), decoded.getExpiresAt());

        @SuppressWarnings("unchecked")
        Map<String, Object> realmAccess = (Map<String, Object>) decoded.getClaim("realm_access");
        @SuppressWarnings("unchecked")
        List<String> roles = (List<String>) realmAccess.get("roles");
        assertEquals(List.of("USER", "COLLABORATOR", "ORGANIZATION"), roles);
    }

    @Test
    void buildHmacSecretKey_whenTooShort_shouldThrow() {
        assertThrows(IllegalStateException.class, () -> new LocalJwtConfig().localJwtDecoder("short-secret"));
    }
}
