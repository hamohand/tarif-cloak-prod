package com.muhend.backend.auth.local;

import com.muhend.backend.auth.local.LocalAuthController.ChangePasswordRequest;
import com.muhend.backend.auth.local.LocalAuthController.LocalLoginRequest;
import com.muhend.backend.auth.local.LocalAuthController.LocalLoginResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LocalAuthControllerTest {

    private static final String TEST_SECRET = "0123456789abcdef0123456789abcdef_tci_local_secret";

    @Mock
    private LocalUserService localUserService;

    private LocalJwtService localJwtService;
    private LocalAuthController controller;

    @BeforeEach
    void setUp() {
        localJwtService = new LocalJwtService(
                TEST_SECRET, 3600L, Clock.fixed(Instant.parse("2026-11-24T10:00:00Z"), ZoneOffset.UTC));
        controller = new LocalAuthController(localUserService, localJwtService);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void login_withValidUser_shouldReturnJwtAndMustChangePasswordFlag() {
        LocalUser user = LocalUser.builder()
                .id("u-1")
                .username("collab@local.dz")
                .email("collab@local.dz")
                .roles("USER,COLLABORATOR")
                .mustChangePassword(true)
                .enabled(true)
                .build();
        when(localUserService.authenticate("collab@local.dz", "Temp1234!")).thenReturn(user);

        ResponseEntity<?> res = controller.login(new LocalLoginRequest("collab@local.dz", "Temp1234!"));
        assertEquals(HttpStatus.OK, res.getStatusCode());

        LocalLoginResponse body = assertInstanceOf(LocalLoginResponse.class, res.getBody());
        assertNotNull(body.getAccessToken());
        assertTrue(body.isMustChangePassword());
        assertEquals(List.of("USER", "COLLABORATOR"), body.getUser().getRoles());
    }

    @Test
    void login_withBadCredentials_shouldReturn401() {
        when(localUserService.authenticate("x@local.dz", "bad")).thenThrow(new BadCredentialsException("Identifiant ou mot de passe incorrect."));

        ResponseEntity<?> res = controller.login(new LocalLoginRequest("x@local.dz", "bad"));
        assertEquals(HttpStatus.UNAUTHORIZED, res.getStatusCode());
    }

    @Test
    void login_whenDisabled_shouldReturn403() {
        when(localUserService.authenticate("x@local.dz", "ok")).thenThrow(new DisabledException("Compte désactivé"));

        ResponseEntity<?> res = controller.login(new LocalLoginRequest("x@local.dz", "ok"));
        assertEquals(HttpStatus.FORBIDDEN, res.getStatusCode());
    }

    @Test
    void changePassword_authenticated_shouldIssueFreshJwtWithClearedFlag() {
        Jwt jwt = Jwt.withTokenValue("old-token")
                .header("alg", "HS256")
                .claim("sub", "u-1")
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));

        LocalUser updated = LocalUser.builder()
                .id("u-1")
                .username("collab@local.dz")
                .email("collab@local.dz")
                .roles("USER,COLLABORATOR")
                .mustChangePassword(false)
                .enabled(true)
                .build();
        when(localUserService.changePassword("u-1", "Temp1234!", "NewPass2026!")).thenReturn(updated);

        ResponseEntity<?> res = controller.changePassword(new ChangePasswordRequest("Temp1234!", "NewPass2026!"));
        assertEquals(HttpStatus.OK, res.getStatusCode());
        LocalLoginResponse body = assertInstanceOf(LocalLoginResponse.class, res.getBody());
        assertFalse(body.isMustChangePassword());
        assertNotNull(body.getAccessToken());
    }
}
