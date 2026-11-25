package com.muhend.backend.auth.local;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LocalUserServiceTest {

    @Mock
    private LocalUserRepository repository;

    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder();
    private LocalUserService service;

    @BeforeEach
    void setUp() {
        service = new LocalUserService(repository, passwordEncoder);
    }

    @Test
    void createUser_shouldHashPasswordAndNormalizeEmail() {
        when(repository.existsByEmailIgnoreCase("ali@cabinet.dz")).thenReturn(false);
        when(repository.existsByUsernameIgnoreCase("ali@cabinet.dz")).thenReturn(false);
        when(repository.save(any(LocalUser.class))).thenAnswer(inv -> inv.getArgument(0));

        LocalUser created = service.createUser(
                "Ali@Cabinet.DZ",
                "Ali@Cabinet.DZ",
                "TempPass1!",
                "Ali",
                "Ben",
                true,
                true,
                List.of("USER", "COLLABORATOR")
        );

        assertEquals("ali@cabinet.dz", created.getEmail());
        assertEquals("ali@cabinet.dz", created.getUsername());
        assertTrue(passwordEncoder.matches("TempPass1!", created.getPasswordHash()));
        assertTrue(created.isMustChangePassword());
        assertEquals(List.of("USER", "COLLABORATOR"), created.getRoleList());
    }

    @Test
    void authenticate_withValidCredentials_shouldReturnUser() {
        LocalUser user = LocalUser.builder()
                .id("id-1")
                .username("ali@cabinet.dz")
                .email("ali@cabinet.dz")
                .passwordHash(passwordEncoder.encode("Secret2026!"))
                .roles("USER,COLLABORATOR")
                .enabled(true)
                .build();
        when(repository.findByEmailIgnoreCase("ali@cabinet.dz")).thenReturn(Optional.of(user));

        LocalUser authenticated = service.authenticate("ali@cabinet.dz", "Secret2026!");
        assertEquals("id-1", authenticated.getId());
    }

    @Test
    void authenticate_withWrongPassword_shouldThrowBadCredentials() {
        LocalUser user = LocalUser.builder()
                .id("id-1")
                .username("ali@cabinet.dz")
                .email("ali@cabinet.dz")
                .passwordHash(passwordEncoder.encode("Secret2026!"))
                .roles("USER")
                .enabled(true)
                .build();
        when(repository.findByEmailIgnoreCase("ali@cabinet.dz")).thenReturn(Optional.of(user));

        assertThrows(BadCredentialsException.class, () -> service.authenticate("ali@cabinet.dz", "WrongPass"));
    }

    @Test
    void authenticate_whenDisabled_shouldThrowDisabledException() {
        LocalUser user = LocalUser.builder()
                .id("id-1")
                .username("ali@cabinet.dz")
                .email("ali@cabinet.dz")
                .passwordHash(passwordEncoder.encode("Secret2026!"))
                .roles("USER")
                .enabled(false)
                .build();
        when(repository.findByEmailIgnoreCase("ali@cabinet.dz")).thenReturn(Optional.of(user));

        assertThrows(DisabledException.class, () -> service.authenticate("ali@cabinet.dz", "Secret2026!"));
    }

    @Test
    void changePassword_shouldClearMustChangeFlagAndEncodeNewPassword() {
        LocalUser user = LocalUser.builder()
                .id("id-1")
                .username("ali@cabinet.dz")
                .email("ali@cabinet.dz")
                .passwordHash(passwordEncoder.encode("TempPass1!"))
                .roles("USER")
                .mustChangePassword(true)
                .enabled(true)
                .build();
        when(repository.findById("id-1")).thenReturn(Optional.of(user));
        when(repository.save(any(LocalUser.class))).thenAnswer(inv -> inv.getArgument(0));

        LocalUser updated = service.changePassword("id-1", "TempPass1!", "NewStrongPass2026!");

        assertFalse(updated.isMustChangePassword());
        assertTrue(passwordEncoder.matches("NewStrongPass2026!", updated.getPasswordHash()));
    }
}
