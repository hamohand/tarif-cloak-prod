package com.muhend.backend.organization.service;

import com.muhend.backend.alert.repository.QuotaAlertRepository;
import com.muhend.backend.email.service.EmailService;
import com.muhend.backend.invoice.service.InvoiceService;
import com.muhend.backend.organization.dto.OrganizationDto;
import com.muhend.backend.organization.dto.OrganizationMapper;
import com.muhend.backend.organization.model.Organization;
import com.muhend.backend.organization.repository.OrganizationRepository;
import com.muhend.backend.organization.repository.OrganizationUserRepository;
import com.muhend.backend.pricing.dto.PricingPlanDto;
import com.muhend.backend.pricing.service.PricingPlanService;
import com.muhend.backend.usage.repository.UsageLogRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PlanChangeServiceTest {

    @Mock private OrganizationRepository organizationRepository;
    @Mock private OrganizationUserRepository organizationUserRepository;
    @Mock private UsageLogRepository usageLogRepository;
    @Mock private PricingPlanService pricingPlanService;
    @Mock private EmailService emailService;
    @Mock private InvoiceService invoiceService;
    @Mock private QuotaService quotaService;
    @Mock private CollaboratorService collaboratorService;
    @Mock private QuotaAlertRepository quotaAlertRepository;
    @Mock private OrganizationMapper organizationMapper;

    @InjectMocks
    private PlanChangeService planChangeService;

    private Organization organization;

    @BeforeEach
    void setUp() {
        organization = new Organization();
        organization.setId(1L);
        organization.setName("Test Organization");
        organization.setMonthlyQuota(100);
    }

    @Test
    void testResetPlan_WhenOrganizationExists_ShouldResetCycleAndClearLogs() {
        when(organizationRepository.findById(1L)).thenReturn(Optional.of(organization));
        when(organizationRepository.save(any(Organization.class))).thenAnswer(i -> i.getArgument(0));
        when(usageLogRepository.deleteByOrganizationId(1L)).thenReturn(5);
        when(quotaAlertRepository.deleteByOrganizationId(1L)).thenReturn(2);
        OrganizationDto dto = new OrganizationDto();
        dto.setMonthlyQuota(100);
        when(organizationMapper.toDtoWithUserCount(any(Organization.class))).thenReturn(dto);

        LocalDate today = LocalDate.now();
        OrganizationDto result = planChangeService.resetPlan(1L);

        // Cycle remis à aujourd'hui
        assertEquals(today, organization.getMonthlyPlanStartDate());
        assertEquals(today.plusDays(30), organization.getMonthlyPlanEndDate());

        // Essai réactivé
        assertFalse(organization.getTrialPermanentlyExpired());
        assertNotNull(organization.getTrialExpiresAt());
        assertEquals(1, organization.getTrialRenewCount());

        // Logs et alertes effacés
        verify(usageLogRepository).deleteByOrganizationId(1L);
        verify(quotaAlertRepository).deleteByOrganizationId(1L);

        // Sauvegarde et réactivation des collaborateurs
        verify(organizationRepository).save(organization);
        verify(collaboratorService).reactivateAllCollaborators(organization);
        verify(organizationMapper).toDtoWithUserCount(organization);

        // Un second renouvellement doit incrémenter le compteur
        planChangeService.resetPlan(1L);
        assertEquals(2, organization.getTrialRenewCount());

        assertNotNull(result);
    }

    @Test
    void testResetPlan_WithTrialPlanDays_ShouldUsePlanDuration() {
        organization.setPricingPlanId(10L);
        PricingPlanDto trialPlan = new PricingPlanDto();
        trialPlan.setId(10L);
        trialPlan.setPricePerMonth(BigDecimal.ZERO);
        trialPlan.setTrialPeriodDays(14);

        when(organizationRepository.findById(1L)).thenReturn(Optional.of(organization));
        when(pricingPlanService.getPricingPlanById(10L)).thenReturn(trialPlan);
        when(organizationRepository.save(any(Organization.class))).thenAnswer(i -> i.getArgument(0));
        when(organizationMapper.toDtoWithUserCount(any(Organization.class))).thenReturn(new OrganizationDto());

        LocalDate today = LocalDate.now();
        planChangeService.resetPlan(1L);

        assertEquals(today, organization.getMonthlyPlanStartDate());
        assertEquals(today.plusDays(14), organization.getMonthlyPlanEndDate());
        assertEquals(1, organization.getTrialRenewCount());
    }

    @Test
    void testResetPlan_WithPaidPlan_ShouldThrowIllegalStateException() {
        organization.setPricingPlanId(20L);
        PricingPlanDto paidPlan = new PricingPlanDto();
        paidPlan.setId(20L);
        paidPlan.setPricePerMonth(BigDecimal.valueOf(29));

        when(organizationRepository.findById(1L)).thenReturn(Optional.of(organization));
        when(pricingPlanService.getPricingPlanById(20L)).thenReturn(paidPlan);

        assertThrows(IllegalStateException.class, () -> planChangeService.resetPlan(1L));
        verify(organizationRepository, never()).save(any());
        verify(usageLogRepository, never()).deleteByOrganizationId(any());
    }

    @Test
    void testResetPlan_WhenOrganizationNotFound_ShouldThrowException() {
        when(organizationRepository.findById(1L)).thenReturn(Optional.empty());

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class, () ->
                planChangeService.resetPlan(1L));

        assertTrue(exception.getMessage().contains("Organisation non trouvée"));
        verify(organizationRepository, never()).save(any());
        verify(usageLogRepository, never()).deleteByOrganizationId(any());
        verify(collaboratorService, never()).reactivateAllCollaborators(any());
    }

    @Test
    void testCanOrganizationMakeRequests_CustomQuotaHigherThanPlan_ShouldAllow() {
        organization.setEnabled(true);
        organization.setPricingPlanId(5L);
        organization.setMonthlyQuota(500);
        when(usageLogRepository.findByOrganizationIdAndTimestampBetween(eq(1L), any(), any())).thenReturn(List.of());
        when(organizationMapper.computeCredits(any())).thenReturn(300L);

        assertTrue(planChangeService.canOrganizationMakeRequests(organization));
    }

    @Test
    void testCanOrganizationMakeRequests_CustomQuotaNullUnlimited_ShouldAllow() {
        organization.setEnabled(true);
        organization.setPricingPlanId(5L);
        organization.setMonthlyQuota(null);

        assertTrue(planChangeService.canOrganizationMakeRequests(organization));
    }

    @Test
    void testCanOrganizationMakeRequests_CustomQuotaLowerThanPlan_ShouldBlock() {
        organization.setEnabled(true);
        organization.setPricingPlanId(5L);
        organization.setMonthlyQuota(50);
        when(usageLogRepository.findByOrganizationIdAndTimestampBetween(eq(1L), any(), any())).thenReturn(List.of());
        when(organizationMapper.computeCredits(any())).thenReturn(50L);

        assertFalse(planChangeService.canOrganizationMakeRequests(organization));
    }

    @Test
    void testIsTrialExpired_WhenDateExpiredEvenWithRemainingQuota_ShouldReturnTrue() {
        organization.setTrialExpiresAt(LocalDateTime.now().minusDays(1));
        organization.setMonthlyQuota(500);

        assertTrue(planChangeService.isTrialExpired(organization));
        verify(organizationRepository, never()).save(any());
    }

    @Test
    void testIsTrialExpired_WhenQuotaIncreasedAboveUsageAndDateFuture_ShouldReactivateAndReturnFalse() {
        organization.setTrialExpiresAt(LocalDateTime.now().plusDays(10));
        organization.setTrialPermanentlyExpired(true);
        organization.setMonthlyQuota(500);
        when(usageLogRepository.findByOrganizationIdAndTimestampBetween(eq(1L), any(), any())).thenReturn(List.of());
        when(organizationMapper.computeCredits(any())).thenReturn(200L);

        assertFalse(planChangeService.isTrialExpired(organization));
        assertFalse(organization.getTrialPermanentlyExpired());
        verify(organizationRepository).save(organization);
    }
}
