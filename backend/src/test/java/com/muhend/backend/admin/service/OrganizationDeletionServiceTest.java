package com.muhend.backend.admin.service;

import com.muhend.backend.alert.repository.QuotaAlertRepository;
import com.muhend.backend.auth.repository.PendingRegistrationRepository;
import com.muhend.backend.auth.service.AccountLifecycleService;
import com.muhend.backend.invoice.repository.InvoiceItemRepository;
import com.muhend.backend.invoice.repository.InvoiceRepository;
import com.muhend.backend.organization.model.Organization;
import com.muhend.backend.organization.model.OrganizationUser;
import com.muhend.backend.organization.repository.OrganizationRepository;
import com.muhend.backend.organization.repository.OrganizationUserRepository;
import com.muhend.backend.payment.repository.PaymentRepository;
import com.muhend.backend.payment.repository.SubscriptionRepository;
import com.muhend.backend.pricing.repository.PricingPlanRepository;
import com.muhend.backend.pricing.repository.QuoteRequestRepository;
import com.muhend.backend.usage.repository.UsageLogRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Hors transaction Spring, les comptes sont traités immédiatement (pas d'afterCommit).
 */
@ExtendWith(MockitoExtension.class)
class OrganizationDeletionServiceTest {

    @Mock private OrganizationRepository organizationRepository;
    @Mock private UsageLogRepository usageLogRepository;
    @Mock private QuotaAlertRepository quotaAlertRepository;
    @Mock private OrganizationUserRepository organizationUserRepository;
    @Mock private QuoteRequestRepository quoteRequestRepository;
    @Mock private InvoiceRepository invoiceRepository;
    @Mock private InvoiceItemRepository invoiceItemRepository;
    @Mock private PaymentRepository paymentRepository;
    @Mock private SubscriptionRepository subscriptionRepository;
    @Mock private PricingPlanRepository pricingPlanRepository;
    @Mock private PendingRegistrationRepository pendingRegistrationRepository;
    @Mock private AccountLifecycleService accountLifecycleService;

    @InjectMocks
    private OrganizationDeletionService organizationDeletionService;

    private Organization organization;

    @BeforeEach
    void setUp() {
        organization = new Organization();
        organization.setId(7L);
        organization.setName("Org à supprimer");
        organization.setEmail("org@test.com");
        organization.setKeycloakUserId("owner");
        when(organizationRepository.findById(7L)).thenReturn(Optional.of(organization));
        when(organizationUserRepository.findByOrganizationId(7L))
                .thenReturn(List.of(membership("owner"), membership("collab1"), membership("collab2")));
    }

    private OrganizationUser membership(String userId) {
        OrganizationUser ou = new OrganizationUser();
        ou.setOrganization(organization);
        ou.setKeycloakUserId(userId);
        return ou;
    }

    @Test
    void deleteOrganization_marksOwnerAndCollaboratorsDesactive_once_andDeletesPendingInvitations() {
        when(accountLifecycleService.markAsDeactivated(anyString())).thenReturn(true);

        OrganizationDeletionService.DeletionResult result = organizationDeletionService.deleteOrganization(7L);

        assertTrue(result.isSuccess());
        verify(accountLifecycleService, times(1)).markAsDeactivated("owner");
        verify(accountLifecycleService).markAsDeactivated("collab1");
        verify(accountLifecycleService).markAsDeactivated("collab2");
        assertEquals(List.of("owner", "collab1", "collab2"), result.getDeactivatedAccounts());
        assertTrue(result.getAccountsNotDeactivated().isEmpty());
        verify(pendingRegistrationRepository).deleteUnconfirmedByOrganizationEmail("org@test.com");
        verify(organizationRepository).delete(organization);
    }

    @Test
    void deleteOrganization_reportsKeycloakFailures_withoutStoppingOtherAccounts() {
        when(accountLifecycleService.markAsDeactivated("owner")).thenReturn(true);
        when(accountLifecycleService.markAsDeactivated("collab1")).thenThrow(new RuntimeException("Keycloak KO"));
        when(accountLifecycleService.markAsDeactivated("collab2")).thenReturn(false); // ADMIN ignoré

        OrganizationDeletionService.DeletionResult result = organizationDeletionService.deleteOrganization(7L);

        assertTrue(result.isSuccess());
        assertEquals(List.of("owner"), result.getDeactivatedAccounts());
        assertEquals(List.of("collab1"), result.getAccountsNotDeactivated());
    }
}
