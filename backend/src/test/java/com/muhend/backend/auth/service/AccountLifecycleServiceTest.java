package com.muhend.backend.auth.service;

import com.muhend.backend.config.Roles;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AccountLifecycleServiceTest {

    @Mock
    private KeycloakAdminService keycloakAdminService;

    @InjectMocks
    private AccountLifecycleService accountLifecycleService;

    @Test
    void markAsDeactivated_removesOrganizationAndCollaborator_andAddsDesactive() {
        when(keycloakAdminService.getRealmRoleNames("u1"))
                .thenReturn(List.of(Roles.USER, Roles.COLLABORATOR, Roles.ORGANIZATION));

        boolean marked = accountLifecycleService.markAsDeactivated("u1");

        assertTrue(marked);
        verify(keycloakAdminService).removeRealmRoles("u1", List.of(Roles.ORGANIZATION, Roles.COLLABORATOR));
        verify(keycloakAdminService).assignRealmRoles("u1", List.of(Roles.USER, Roles.DESACTIVE));
        verify(keycloakAdminService, never()).disableUser(any());
    }

    @Test
    void markAsDeactivated_ignoresAdminAccounts() {
        when(keycloakAdminService.getRealmRoleNames("admin"))
                .thenReturn(List.of(Roles.USER, Roles.COLLABORATOR, Roles.ADMIN));

        boolean marked = accountLifecycleService.markAsDeactivated("admin");

        assertFalse(marked);
        verify(keycloakAdminService, never()).removeRealmRoles(any(), anyList());
        verify(keycloakAdminService, never()).assignRealmRoles(any(), anyList());
    }

    @Test
    void reactivate_asCollaborator_removesDesactive_andAssignsCollaboratorRoles() {
        accountLifecycleService.reactivate("u1", false);

        verify(keycloakAdminService).removeRealmRoles("u1", List.of(Roles.DESACTIVE));
        verify(keycloakAdminService).assignRealmRoles("u1", Roles.COLLABORATOR_ROLES);
        verify(keycloakAdminService).enableUser("u1");
    }

    @Test
    void reactivate_asOwner_assignsOrganizationRole() {
        accountLifecycleService.reactivate("u1", true);

        verify(keycloakAdminService).assignRealmRoles("u1", Roles.ORGANIZATION_OWNER_ROLES);
    }

    @Test
    void isDeactivated_readsRealmRoles() {
        when(keycloakAdminService.getRealmRoleNames("u1")).thenReturn(List.of(Roles.USER, Roles.DESACTIVE));
        when(keycloakAdminService.getRealmRoleNames("u2")).thenReturn(List.of(Roles.USER, Roles.COLLABORATOR));

        assertTrue(accountLifecycleService.isDeactivated("u1"));
        assertFalse(accountLifecycleService.isDeactivated("u2"));
    }
}
