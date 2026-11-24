package com.muhend.backend.auth.service;

import com.muhend.backend.auth.dto.UserRegistrationRequest;
import com.muhend.backend.auth.model.PendingRegistration;
import com.muhend.backend.auth.repository.PendingRegistrationRepository;
import com.muhend.backend.config.Roles;
import com.muhend.backend.email.service.EmailService;
import com.muhend.backend.organization.dto.CreateCollaboratorRequest;
import com.muhend.backend.organization.dto.OrganizationDto;
import com.muhend.backend.organization.model.Organization;
import com.muhend.backend.organization.model.OrganizationUser;
import com.muhend.backend.organization.repository.OrganizationRepository;
import com.muhend.backend.organization.repository.OrganizationUserRepository;
import com.muhend.backend.organization.service.CollaboratorService;
import com.muhend.backend.organization.service.OrganizationService;
import com.muhend.backend.pricing.service.PricingPlanService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PendingRegistrationServiceTest {

    @Mock private PendingRegistrationRepository pendingRegistrationRepository;
    @Mock private OrganizationRepository organizationRepository;
    @Mock private OrganizationService organizationService;
    @Mock private CollaboratorService collaboratorService;
    @Mock private KeycloakAdminService keycloakAdminService;
    @Mock private EmailService emailService;
    @Mock private PricingPlanService pricingPlanService;
    @Mock private OrganizationUserRepository organizationUserRepository;
    @Mock private AccountLifecycleService accountLifecycleService;

    @InjectMocks
    private PendingRegistrationService service;

    private Organization organization;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "tokenExpirationHours", 24);
        ReflectionTestUtils.setField(service, "frontendUrl", "https://tarif.test");
        organization = new Organization();
        organization.setId(1L);
        organization.setName("Org A");
        organization.setEmail("org-a@test.com");
        organization.setAddress("1 rue A");
        organization.setCountry("DZ");
        organization.setPhone("+213000000");
        organization.setKeycloakUserId("owner-a");
    }

    private CreateCollaboratorRequest invitation(String email) {
        return new CreateCollaboratorRequest(email, "Ali", "Ben");
    }

    // ------------------------------------------------------------------ invitations

    @Test
    void invite_emailOfActiveAccountInAnotherOrganization_isRefused_andAccountIsNotDisabled() {
        when(organizationRepository.findByKeycloakUserId("owner-a")).thenReturn(Optional.of(organization));
        when(keycloakAdminService.getUserIdByEmail("collab@test.com")).thenReturn("collab-b");
        when(accountLifecycleService.isDeactivated("collab-b")).thenReturn(false);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> service.inviteCollaborator("owner-a", invitation("Collab@Test.com")));

        assertTrue(ex.getMessage().contains("une seule organisation"));
        verify(keycloakAdminService, never()).disableUser(any());
        verify(pendingRegistrationRepository, never()).save(any());
    }

    @Test
    void invite_emailOfDesactiveAccount_createsReactivationInvitation() {
        when(organizationRepository.findByKeycloakUserId("owner-a")).thenReturn(Optional.of(organization));
        when(keycloakAdminService.getUserIdByEmail("old@test.com")).thenReturn("old-id");
        when(accountLifecycleService.isDeactivated("old-id")).thenReturn(true);
        when(organizationUserRepository.findByKeycloakUserId("old-id")).thenReturn(List.of());
        when(organizationRepository.findByKeycloakUserId("old-id")).thenReturn(Optional.empty());
        when(pendingRegistrationRepository.save(any())).thenAnswer(i -> i.getArgument(0));

        PendingRegistration pending = service.inviteCollaborator("owner-a", invitation("old@test.com"));

        assertEquals("old-id", pending.getExistingKeycloakUserId());
        assertEquals("old@test.com", pending.getUsername());
        verify(emailService).sendAccountReactivationInvitationEmail(eq("old@test.com"), eq("Ali"), eq("Org A"), anyString());
        verify(emailService, never()).sendCollaboratorInvitationEmail(any(), any(), any(), any(), any(), any(), any(), any());
        verify(keycloakAdminService, never()).disableUser(any());
    }

    @Test
    void invite_newEmail_usesEmailAsUsername_andSendsClassicInvitation() {
        when(organizationRepository.findByKeycloakUserId("owner-a")).thenReturn(Optional.of(organization));
        when(keycloakAdminService.getUserIdByEmail("new@test.com")).thenReturn(null);
        when(keycloakAdminService.getUserIdByUsername("new@test.com")).thenReturn(null);
        when(pendingRegistrationRepository.save(any())).thenAnswer(i -> i.getArgument(0));

        PendingRegistration pending = service.inviteCollaborator("owner-a", invitation("new@test.com"));

        assertNull(pending.getExistingKeycloakUserId());
        assertEquals("new@test.com", pending.getUsername());
        verify(emailService).sendCollaboratorInvitationEmail(eq("new@test.com"), any(), any(), eq("new@test.com"),
                eq("Org A"), eq("org-a@test.com"), anyString(), anyString());
    }

    // ------------------------------------------------------------------ confirmations

    private PendingRegistration pendingFor(String existingId, String orgEmail) {
        PendingRegistration p = new PendingRegistration();
        p.setUsername("old@test.com");
        p.setEmail("old@test.com");
        p.setPassword("12345678");
        p.setOrganizationName("Org");
        p.setOrganizationEmail(orgEmail);
        p.setOrganizationAddress("1 rue");
        p.setOrganizationCountry("DZ");
        p.setOrganizationPhone("+213000000");
        p.setOrganizationPassword("NouveauMdp123");
        p.setConfirmationToken("tok");
        p.setExpiresAt(LocalDateTime.now().plusHours(1));
        p.setConfirmed(false);
        p.setExistingKeycloakUserId(existingId);
        return p;
    }

    @Test
    void confirmInvitation_ofDesactiveAccount_attachesAndReactivates_withoutCreatingAccount() {
        PendingRegistration pending = pendingFor("old-id", "org-a@test.com");
        when(pendingRegistrationRepository.findByConfirmationToken("tok")).thenReturn(Optional.of(pending));
        when(organizationRepository.findByEmail("org-a@test.com")).thenReturn(Optional.of(organization));
        when(accountLifecycleService.isDeactivated("old-id")).thenReturn(true);
        when(organizationUserRepository.findByKeycloakUserId("old-id")).thenReturn(List.of());
        when(organizationRepository.findByKeycloakUserId("old-id")).thenReturn(Optional.empty());

        service.confirmRegistration("tok", null);

        verify(collaboratorService).addUserToOrganization(1L, "old-id");
        verify(accountLifecycleService).reactivate("old-id", false);
        verify(keycloakAdminService, never()).createUser(any(), any(), any(), any(), any(), anyBoolean(), anyBoolean(), any(), any());
        verify(keycloakAdminService, never()).resetPassword(any(), any());
        assertTrue(pending.getConfirmed());
    }

    @Test
    void confirmInvitation_refusedIfAccountJoinedAnotherOrganizationMeanwhile() {
        PendingRegistration pending = pendingFor("old-id", "org-a@test.com");
        OrganizationUser elsewhere = new OrganizationUser();
        when(pendingRegistrationRepository.findByConfirmationToken("tok")).thenReturn(Optional.of(pending));
        when(organizationRepository.findByEmail("org-a@test.com")).thenReturn(Optional.of(organization));
        when(accountLifecycleService.isDeactivated("old-id")).thenReturn(true);
        when(organizationUserRepository.findByKeycloakUserId("old-id")).thenReturn(List.of(elsewhere));

        assertThrows(RuntimeException.class, () -> service.confirmRegistration("tok", null));
        verify(accountLifecycleService, never()).reactivate(any(), anyBoolean());
    }

    // ------------------------------------------------------------------ inscription publique

    private UserRegistrationRequest registration(String orgEmail) {
        UserRegistrationRequest r = new UserRegistrationRequest();
        r.setUsername(orgEmail);
        r.setEmail(orgEmail);
        r.setPassword("NouveauMdp123");
        r.setOrganizationName("Nouvelle Org");
        r.setOrganizationEmail(orgEmail);
        r.setOrganizationAddress("2 rue B");
        r.setOrganizationCountry("dz");
        r.setOrganizationPhone("+213111111");
        r.setOrganizationPassword("NouveauMdp123");
        r.setPricingPlanId(3L);
        return r;
    }

    @Test
    void register_withEmailOfActiveAccount_isRefused() {
        when(organizationRepository.existsByEmail("busy@test.com")).thenReturn(false);
        when(keycloakAdminService.getUserIdByEmail("busy@test.com")).thenReturn("busy-id");
        when(accountLifecycleService.isDeactivated("busy-id")).thenReturn(false);

        assertThrows(IllegalArgumentException.class, () -> service.createPendingRegistration(registration("busy@test.com")));
        verify(pendingRegistrationRepository, never()).save(any());
    }

    @Test
    void register_withEmailOfDesactiveAccount_isAccepted_andConfirmationReusesAccountAsOwner() {
        when(organizationRepository.existsByEmail("old@test.com")).thenReturn(false);
        when(keycloakAdminService.getUserIdByEmail("old@test.com")).thenReturn("old-id");
        when(accountLifecycleService.isDeactivated("old-id")).thenReturn(true);
        when(organizationUserRepository.findByKeycloakUserId("old-id")).thenReturn(List.of());
        when(organizationRepository.findByKeycloakUserId("old-id")).thenReturn(Optional.empty());
        when(pendingRegistrationRepository.save(any())).thenAnswer(i -> i.getArgument(0));

        PendingRegistration pending = service.createPendingRegistration(registration("old@test.com"));
        assertEquals("old-id", pending.getExistingKeycloakUserId());

        // Confirmation (lien email)
        when(pendingRegistrationRepository.findByConfirmationToken(pending.getConfirmationToken()))
                .thenReturn(Optional.of(pending));
        when(organizationRepository.findByEmail("old@test.com")).thenReturn(Optional.empty());
        OrganizationDto created = new OrganizationDto();
        created.setId(42L);
        created.setName("Nouvelle Org");
        when(organizationService.createOrganization(any())).thenReturn(created);

        service.confirmRegistration(pending.getConfirmationToken(), null);

        verify(collaboratorService).addUserToOrganization(42L, "old-id");
        verify(keycloakAdminService).resetPassword("old-id", "NouveauMdp123");
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, List<String>>> attrs = ArgumentCaptor.forClass(Map.class);
        verify(keycloakAdminService).updateUserAttributes(eq("old-id"), attrs.capture());
        assertEquals(List.of(Roles.ORGANIZATION), attrs.getValue().get("account_type"));
        verify(accountLifecycleService).reactivate("old-id", true);
        verify(keycloakAdminService, never()).createUser(any(), any(), any(), any(), any(), anyBoolean(), anyBoolean(), any(), any());
    }
}
