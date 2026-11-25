package com.muhend.backend.auth.local;

import com.fasterxml.jackson.annotation.JsonAlias;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * Endpoints d'authentification locale HS256 (actifs uniquement lorsque {@code auth.mode=local}).
 * <p>
 * {@code /auth/local/login} est public (Order 1 de {@code SecurityConfig}).
 * {@code /user/local/**} est protégé par JWT Bearer (Order 2 de {@code SecurityConfig}).
 */
@RestController
@ConditionalOnProperty(name = "auth.mode", havingValue = "local")
@RequiredArgsConstructor
@Slf4j
public class LocalAuthController {

    private final LocalUserService localUserService;
    private final LocalJwtService localJwtService;

    @PostMapping("/auth/local/login")
    public ResponseEntity<?> login(@Valid @RequestBody LocalLoginRequest request) {
        try {
            LocalUser user = localUserService.authenticate(request.getIdentifier(), request.getPassword());
            return ResponseEntity.ok(buildLoginResponse(user));
        } catch (BadCredentialsException e) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "INVALID_CREDENTIALS", "message", e.getMessage()));
        } catch (DisabledException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", "ACCOUNT_DISABLED", "message", e.getMessage()));
        }
    }

    @PostMapping("/user/local/change-password")
    public ResponseEntity<?> changePassword(@Valid @RequestBody ChangePasswordRequest request) {
        String userId = getCurrentUserId();
        if (userId == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "AUTH_REQUIRED", "message", "Authentification requise."));
        }
        try {
            LocalUser updated = localUserService.changePassword(
                    userId, request.getCurrentPassword(), request.getNewPassword());
            return ResponseEntity.ok(buildLoginResponse(updated));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "INVALID_PASSWORD_CHANGE", "message", e.getMessage()));
        }
    }

    @GetMapping("/user/local/me")
    public ResponseEntity<?> me() {
        String userId = getCurrentUserId();
        if (userId == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "AUTH_REQUIRED", "message", "Authentification requise."));
        }
        return localUserService.findById(userId)
                .<ResponseEntity<?>>map(user -> ResponseEntity.ok(toUserSummary(user)))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND)
                        .body(Map.of("error", "USER_NOT_FOUND", "message", "Utilisateur local introuvable.")));
    }

    private LocalLoginResponse buildLoginResponse(LocalUser user) {
        String token = localJwtService.generateToken(user);
        return LocalLoginResponse.builder()
                .accessToken(token)
                .tokenType("Bearer")
                .expiresIn(localJwtService.getExpirationSeconds())
                .mustChangePassword(user.isMustChangePassword())
                .user(toUserSummary(user))
                .build();
    }

    private LocalUserSummary toUserSummary(LocalUser user) {
        return LocalUserSummary.builder()
                .id(user.getId())
                .username(user.getUsername())
                .email(user.getEmail())
                .firstName(user.getFirstName())
                .lastName(user.getLastName())
                .roles(user.getRoleList())
                .mustChangePassword(user.isMustChangePassword())
                .enabled(user.isEnabled())
                .build();
    }

    private String getCurrentUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof Jwt jwt) {
            return jwt.getClaimAsString("sub");
        }
        return null;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class LocalLoginRequest {
        @NotBlank(message = "L'identifiant ou l'email est obligatoire")
        @JsonAlias({"email", "username"})
        private String identifier;

        @NotBlank(message = "Le mot de passe est obligatoire")
        private String password;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ChangePasswordRequest {
        @NotBlank(message = "Le mot de passe actuel est obligatoire")
        private String currentPassword;

        @NotBlank(message = "Le nouveau mot de passe est obligatoire")
        @Size(min = 8, max = 128, message = "Le nouveau mot de passe doit contenir entre 8 et 128 caractères")
        private String newPassword;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class LocalLoginResponse {
        private String accessToken;
        private String tokenType;
        private long expiresIn;
        private boolean mustChangePassword;
        private LocalUserSummary user;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class LocalUserSummary {
        private String id;
        private String username;
        private String email;
        private String firstName;
        private String lastName;
        private List<String> roles;
        private boolean mustChangePassword;
        private boolean enabled;
    }
}
