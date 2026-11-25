package com.muhend.backend.auth.local;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.keycloak.representations.idm.UserRepresentation;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Gestion des utilisateurs locaux stockés dans PostgreSQL ({@code local_users}).
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class LocalUserService {

    public static final int MIN_PASSWORD_LENGTH = 8;

    private final LocalUserRepository localUserRepository;
    private final PasswordEncoder passwordEncoder;

    @Transactional
    public LocalUser createUser(
            String username,
            String email,
            String rawPassword,
            String firstName,
            String lastName,
            boolean enabled,
            boolean mustChangePassword,
            List<String> initialRoles) {
        String normalizedEmail = normalizeIdentifier(email);
        String normalizedUsername = normalizeIdentifier(
                (username == null || username.isBlank()) ? normalizedEmail : username);

        if (normalizedEmail == null || normalizedUsername == null) {
            throw new IllegalArgumentException("L'identifiant et l'email sont obligatoires.");
        }
        if (rawPassword == null || rawPassword.isBlank()) {
            throw new IllegalArgumentException("Le mot de passe est obligatoire.");
        }
        if (localUserRepository.existsByEmailIgnoreCase(normalizedEmail)
                || localUserRepository.existsByUsernameIgnoreCase(normalizedUsername)) {
            throw new LocalUserAlreadyExistsException(
                    "Un compte local existe déjà avec cet email ou identifiant.");
        }

        LocalUser user = LocalUser.builder()
                .id(UUID.randomUUID().toString())
                .username(normalizedUsername)
                .email(normalizedEmail)
                .passwordHash(passwordEncoder.encode(rawPassword))
                .firstName(trimToNull(firstName))
                .lastName(trimToNull(lastName))
                .enabled(enabled)
                .mustChangePassword(mustChangePassword)
                .build();

        if (initialRoles != null && !initialRoles.isEmpty()) {
            user.setRoleList(initialRoles);
        } else {
            user.setRoleList(List.of("USER"));
        }

        LocalUser saved = localUserRepository.save(user);
        log.info("Utilisateur local créé: id={}, email={}", saved.getId(), saved.getEmail());
        return saved;
    }

    @Transactional(readOnly = true)
    public LocalUser authenticate(String identifier, String rawPassword) {
        if (identifier == null || identifier.isBlank() || rawPassword == null || rawPassword.isBlank()) {
            throw new BadCredentialsException("Identifiant ou mot de passe incorrect.");
        }
        String trimmed = identifier.trim();
        Optional<LocalUser> userOpt = localUserRepository.findByEmailIgnoreCase(trimmed);
        if (userOpt.isEmpty()) {
            userOpt = localUserRepository.findByUsernameIgnoreCase(trimmed);
        }

        LocalUser user = userOpt.orElseThrow(() ->
                new BadCredentialsException("Identifiant ou mot de passe incorrect."));

        if (!passwordEncoder.matches(rawPassword, user.getPasswordHash())) {
            throw new BadCredentialsException("Identifiant ou mot de passe incorrect.");
        }
        if (!user.isEnabled()) {
            throw new DisabledException("Ce compte a été désactivé par l'administrateur de votre organisation.");
        }
        return user;
    }

    @Transactional
    public LocalUser changePassword(String userId, String currentPassword, String newPassword) {
        if (currentPassword == null || currentPassword.isBlank()) {
            throw new IllegalArgumentException("Le mot de passe actuel est obligatoire.");
        }
        if (newPassword == null || newPassword.length() < MIN_PASSWORD_LENGTH) {
            throw new IllegalArgumentException(
                    "Le nouveau mot de passe doit contenir au moins " + MIN_PASSWORD_LENGTH + " caractères.");
        }

        LocalUser user = requireUser(userId);
        if (!passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
            throw new IllegalArgumentException("Le mot de passe actuel est incorrect.");
        }
        if (passwordEncoder.matches(newPassword, user.getPasswordHash())) {
            throw new IllegalArgumentException("Le nouveau mot de passe doit être différent de l'ancien.");
        }

        user.setPasswordHash(passwordEncoder.encode(newPassword));
        user.setMustChangePassword(false);
        LocalUser saved = localUserRepository.save(user);
        log.info("Mot de passe modifié pour l'utilisateur local {}", userId);
        return saved;
    }

    @Transactional
    public void resetPassword(String userId, String newPassword, boolean temporary) {
        if (newPassword == null || newPassword.isBlank()) {
            throw new IllegalArgumentException("Le mot de passe ne peut pas être vide.");
        }
        LocalUser user = requireUser(userId);
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        user.setMustChangePassword(temporary);
        localUserRepository.save(user);
        log.info("Mot de passe réinitialisé pour l'utilisateur local {} (temporary={})", userId, temporary);
    }

    @Transactional(readOnly = true)
    public Optional<LocalUser> findById(String userId) {
        if (userId == null || userId.isBlank()) {
            return Optional.empty();
        }
        return localUserRepository.findById(userId);
    }

    @Transactional(readOnly = true)
    public Optional<LocalUser> findByUsername(String username) {
        if (username == null || username.isBlank()) {
            return Optional.empty();
        }
        return localUserRepository.findByUsernameIgnoreCase(username.trim());
    }

    @Transactional(readOnly = true)
    public Optional<LocalUser> findByEmail(String email) {
        if (email == null || email.isBlank()) {
            return Optional.empty();
        }
        return localUserRepository.findByEmailIgnoreCase(email.trim());
    }

    @Transactional(readOnly = true)
    public List<String> getUserEmails(List<String> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return List.of();
        }
        return userIds.stream()
                .map(id -> findById(id).map(LocalUser::getEmail).orElse(null))
                .filter(Objects::nonNull)
                .filter(e -> !e.isBlank())
                .toList();
    }

    @Transactional
    public void enableUser(String userId) {
        LocalUser user = requireUser(userId);
        user.setEnabled(true);
        localUserRepository.save(user);
    }

    @Transactional
    public void disableUser(String userId) {
        LocalUser user = requireUser(userId);
        user.setEnabled(false);
        localUserRepository.save(user);
    }

    @Transactional(readOnly = true)
    public boolean isUserEnabled(String userId) {
        return findById(userId).map(LocalUser::isEnabled).orElse(false);
    }

    @Transactional
    public void assignRoles(String userId, List<String> roleNames) {
        if (roleNames == null || roleNames.isEmpty()) {
            return;
        }
        LocalUser user = requireUser(userId);
        Set<String> merged = new LinkedHashSet<>(user.getRoleList());
        for (String r : roleNames) {
            if (r != null && !r.isBlank()) {
                merged.add(r.trim().toUpperCase(Locale.ROOT));
            }
        }
        user.setRoleList(merged);
        localUserRepository.save(user);
    }

    @Transactional
    public void removeRoles(String userId, List<String> roleNames) {
        if (roleNames == null || roleNames.isEmpty()) {
            return;
        }
        LocalUser user = requireUser(userId);
        Set<String> toRemove = roleNames.stream()
                .filter(Objects::nonNull)
                .map(r -> r.trim().toUpperCase(Locale.ROOT))
                .collect(java.util.stream.Collectors.toSet());
        List<String> remaining = new ArrayList<>();
        for (String role : user.getRoleList()) {
            if (!toRemove.contains(role)) {
                remaining.add(role);
            }
        }
        user.setRoleList(remaining);
        localUserRepository.save(user);
    }

    @Transactional(readOnly = true)
    public List<String> getRoles(String userId) {
        return requireUser(userId).getRoleList();
    }

    public UserRepresentation toUserRepresentation(LocalUser user) {
        if (user == null) {
            return null;
        }
        UserRepresentation rep = new UserRepresentation();
        rep.setId(user.getId());
        rep.setUsername(user.getUsername());
        rep.setEmail(user.getEmail());
        rep.setFirstName(user.getFirstName());
        rep.setLastName(user.getLastName());
        rep.setEnabled(user.isEnabled());
        rep.setEmailVerified(true);
        rep.setRequiredActions(user.isMustChangePassword() ? List.of("UPDATE_PASSWORD") : List.of());
        return rep;
    }

    private LocalUser requireUser(String userId) {
        return localUserRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("Utilisateur local introuvable: " + userId));
    }

    private static String normalizeIdentifier(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim().toLowerCase(Locale.ROOT);
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
