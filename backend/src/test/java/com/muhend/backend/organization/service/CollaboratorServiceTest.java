package com.muhend.backend.organization.service;

import com.muhend.backend.auth.service.AccountLifecycleService;
import com.muhend.backend.auth.service.KeycloakAdminService;
import com.muhend.backend.organization.dto.OrganizationMapper;
import com.muhend.backend.organization.model.Organization;
import com.muhend.backend.organization.model.OrganizationUser;
import com.muhend.backend.organization.repository.OrganizationRepository;
import com.muhend.backend.organization.repository.OrganizationUserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CollaboratorServiceTest {

    @Mock private OrganizationRepository organizationRepository;
    @Mock private OrganizationUserRepository organizationUserRepository;
    @Mock private KeycloakAdminService keycloakAdminService;
    @Mock private OrganizationMapper organizationMapper;
    @Mock private AccountLifecycleService accountLifecycleService;

    @InjectMocks
    private CollaboratorService collaboratorService;

    private Organization organization;

    @BeforeEach
    void setUp() {
        organization = new Organization();
        organization.setId(1L);
        organization.setName("Org A");
        organization.setKeycloakUserId("owner");
    }

    @Test
    void deleteCollaborator_removesMembership_andMarksAccountDesactive_withoutDisablingKeycloakAccount() {
        when(organizationUserRepository.existsByOrganizationIdAndKeycloakUserId(1L, "collab")).thenReturn(true);
        when(organizationRepository.findById(1L)).thenReturn(Optional.of(organization));

        collaboratorService.deleteCollaborator(1L, "collab");

        verify(organizationUserRepository).deleteByOrganizationIdAndKeycloakUserId(1L, "collab");
        verify(accountLifecycleService).markAsDeactivated("collab");
        verify(keycloakAdminService, never()).disableUser(any());
    }

    @Test
    void deleteCollaborator_refusesOwner() {
        when(organizationUserRepository.existsByOrganizationIdAndKeycloakUserId(1L, "owner")).thenReturn(true);
        when(organizationRepository.findById(1L)).thenReturn(Optional.of(organization));

        assertThrows(IllegalArgumentException.class, () -> collaboratorService.deleteCollaborator(1L, "owner"));
        verify(accountLifecycleService, never()).markAsDeactivated(any());
    }

    @Test
    void addUserToOrganization_refusesAccountAlreadyInAnotherOrganization() {
        Organization other = new Organization();
        other.setId(2L);
        OrganizationUser membership = new OrganizationUser();
        membership.setOrganization(other);
        membership.setKeycloakUserId("u1");

        when(organizationRepository.findById(1L)).thenReturn(Optional.of(organization));
        when(organizationUserRepository.existsByOrganizationIdAndKeycloakUserId(1L, "u1")).thenReturn(false);
        when(organizationUserRepository.findByKeycloakUserId("u1")).thenReturn(List.of(membership));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> collaboratorService.addUserToOrganization(1L, "u1"));
        assertTrue(ex.getMessage().contains("une seule organisation"));
        verify(organizationUserRepository, never()).save(any());
    }

    @Test
    void removeUserFromOrganization_marksOrphanAccountDesactive() {
        when(organizationUserRepository.existsByOrganizationIdAndKeycloakUserId(1L, "u1")).thenReturn(true);
        when(organizationUserRepository.findByKeycloakUserId("u1")).thenReturn(List.of());
        when(organizationRepository.findByKeycloakUserId("u1")).thenReturn(Optional.empty());

        collaboratorService.removeUserFromOrganization(1L, "u1");

        verify(accountLifecycleService).markAsDeactivated("u1");
    }

    @Test
    void removeUserFromOrganization_doesNotMarkOwner() {
        when(organizationUserRepository.existsByOrganizationIdAndKeycloakUserId(1L, "owner")).thenReturn(true);
        when(organizationUserRepository.findByKeycloakUserId("owner")).thenReturn(List.of());
        when(organizationRepository.findByKeycloakUserId("owner")).thenReturn(Optional.of(organization));

        collaboratorService.removeUserFromOrganization(1L, "owner");

        verify(accountLifecycleService, never()).markAsDeactivated(any());
    }
}
