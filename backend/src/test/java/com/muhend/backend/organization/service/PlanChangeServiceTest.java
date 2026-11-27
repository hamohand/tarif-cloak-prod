package com.muhend.backend.organization.service;

import com.muhend.backend.alert.repository.QuotaAlertRepository;
import com.muhend.backend.email.service.EmailService;
import com.muhend.backend.internal.dto.QuotaCheckResponse;
import com.muhend.backend.invoice.service.InvoiceService;
import com.muhend.backend.license.dto.LicenseStatusDto;
import com.muhend.backend.license.service.LicenseService;
import com.muhend.backend.organization.dto.OrganizationDto;
import com.muhend.backend.organization.dto.OrganizationMapper;
import com.muhend.backend.organization.model.BillingPeriod;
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
import org.springframework.test.util.ReflectionTestUtils;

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
    @Mock private LicenseService licenseService;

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
    void testCanOrganizationMakeRequests_LicenseValidUnlimited_ShouldAllow() {
        organization.setEnabled(true);
        ReflectionTestUtils.setField(planChangeService, "licenseEnabled", true);
        ReflectionTestUtils.setField(planChangeService, "licenseService", licenseService);
        when(licenseService.getCurrentStatus()).thenReturn(
                LicenseStatusDto.builder().valid(true).state("VALID").monthlyQuota(null).build()
        );

        assertTrue(planChangeService.canOrganizationMakeRequests(organization));
    }

    @Test
    void testCanOrganizationMakeRequests_LicenseQuotaExceeded_ShouldBlock() {
        organization.setEnabled(true);
        ReflectionTestUtils.setField(planChangeService, "licenseEnabled", true);
        ReflectionTestUtils.setField(planChangeService, "licenseService", licenseService);
        when(licenseService.getCurrentStatus()).thenReturn(
                LicenseStatusDto.builder().valid(true).state("VALID").monthlyQuota(100).build()
        );
        when(usageLogRepository.findByOrganizationIdAndTimestampBetween(eq(1L), any(), any())).thenReturn(java.util.List.of());
        when(organizationMapper.computeCredits(any())).thenReturn(100L);

        assertFalse(planChangeService.canOrganizationMakeRequests(organization));
    }

    @Test
    void testCanOrganizationMakeRequests_LicenseExpired_ShouldBlock() {
        organization.setEnabled(true);
        ReflectionTestUtils.setField(planChangeService, "licenseEnabled", true);
        ReflectionTestUtils.setField(planChangeService, "licenseService", licenseService);
        when(licenseService.getCurrentStatus()).thenReturn(
                LicenseStatusDto.builder().valid(false).state("EXPIRED").build()
        );

        assertFalse(planChangeService.canOrganizationMakeRequests(organization));
    }

    @Test
    void testCheckOrganizationQuota_PackAllowsExactRemainingAndBlocksOverdraft() {
        organization.setEnabled(true);
        ReflectionTestUtils.setField(planChangeService, "licenseEnabled", true);
        ReflectionTestUtils.setField(planChangeService, "licenseService", licenseService);
        when(licenseService.getCurrentStatus()).thenAnswer(inv -> LicenseStatusDto.builder()
                .valid(true)
                .state("VALID")
                .totalQuota(10)
                .quotaMode("PACK")
                .packStartedAt(java.time.LocalDateTime.of(2026, 11, 1, 0, 0))
                .build());
        when(usageLogRepository.findByOrganizationIdAndTimestampBetween(eq(1L), any(), any()))
                .thenReturn(java.util.List.of());
        when(organizationMapper.computeCredits(any())).thenReturn(8L);

        QuotaCheckResponse okForTwo = planChangeService.checkOrganizationQuota(organization, 2);
        assertTrue(okForTwo.isCanSearch());
        assertEquals("PACK", okForTwo.getQuotaMode());
        assertEquals(10, okForTwo.getTotalQuota());
        assertEquals(2, okForTwo.getCreditsRemaining());

        QuotaCheckResponse blockedForThree = planChangeService.checkOrganizationQuota(organization, 3);
        assertFalse(blockedForThree.isCanSearch());
        assertFalse(blockedForThree.isQuotaOk());
        assertEquals(2, blockedForThree.getCreditsRemaining());
        assertTrue(blockedForThree.getMessage().contains("insuffisant"));
    }

    @Test
    void testCheckOrganizationQuota_PackExhausted_ShouldBlockAndSetZeroRemaining() {
        organization.setEnabled(true);
        ReflectionTestUtils.setField(planChangeService, "licenseEnabled", true);
        ReflectionTestUtils.setField(planChangeService, "licenseService", licenseService);
        LicenseStatusDto status = LicenseStatusDto.builder()
                .valid(true)
                .state("VALID")
                .totalQuota(10)
                .quotaMode("PACK")
                .packStartedAt(java.time.LocalDateTime.of(2026, 11, 1, 0, 0))
                .build();
        when(licenseService.getCurrentStatus()).thenReturn(status);
        when(usageLogRepository.findByOrganizationIdAndTimestampBetween(eq(1L), any(), any()))
                .thenReturn(java.util.List.of());
        when(organizationMapper.computeCredits(any())).thenReturn(10L);

        QuotaCheckResponse res = planChangeService.checkOrganizationQuota(organization, 1);
        assertFalse(res.isCanSearch());
        assertEquals(0, res.getCreditsRemaining());
        assertTrue(res.getMessage().contains("épuisé"));

        planChangeService.enrichLicenseWithUsage(status, 1L);
        assertEquals(10L, status.getCreditsUsed());
        assertEquals(0L, status.getCreditsRemaining());
        assertTrue(Boolean.TRUE.equals(status.getQuotaExhausted()));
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

    @Test
    void testActivatePlan_AnnualWithExplicitFirstDay_ShouldComputeOneYearRangeAndSendEmail() {
        organization.setEmail("client@acme.fr");
        PricingPlanDto plan = new PricingPlanDto();
        plan.setId(5L);
        plan.setName("Pro");
        plan.setPricePerMonth(BigDecimal.valueOf(49));
        plan.setPricePerYear(BigDecimal.valueOf(490));
        plan.setMonthlyQuota(2000);

        when(organizationRepository.findById(1L)).thenReturn(Optional.of(organization));
        when(pricingPlanService.getPricingPlanById(5L)).thenReturn(plan);
        when(organizationRepository.save(any(Organization.class))).thenAnswer(inv -> inv.getArgument(0));
        when(organizationMapper.toDtoWithUserCount(any(Organization.class))).thenAnswer(inv -> {
            Organization saved = inv.getArgument(0);
            OrganizationDto dto = new OrganizationDto();
            dto.setId(saved.getId());
            dto.setBillingPeriod(saved.getBillingPeriod());
            dto.setSubscriptionStartDate(saved.getSubscriptionStartDate());
            dto.setSubscriptionEndDate(saved.getSubscriptionEndDate());
            return dto;
        });

        LocalDate start = LocalDate.of(2026, 3, 1);
        OrganizationDto result = planChangeService.activatePlan(1L, 5L, BillingPeriod.ANNUAL, start, false, "TCI-2026-0009");

        assertEquals(BillingPeriod.ANNUAL, result.getBillingPeriod());
        assertEquals(LocalDate.of(2026, 3, 1), result.getSubscriptionStartDate());
        assertEquals(LocalDate.of(2027, 2, 28), result.getSubscriptionEndDate());
        assertEquals(LocalDate.of(2026, 3, 1), organization.getMonthlyPlanStartDate());
        assertEquals(LocalDate.of(2026, 3, 31), organization.getMonthlyPlanEndDate());
        assertEquals(2000, organization.getMonthlyQuota());
        verify(emailService).sendPlanActivatedEmail(
                eq("client@acme.fr"),
                eq("Test Organization"),
                eq("Pro"),
                eq(BillingPeriod.ANNUAL),
                eq(LocalDate.of(2026, 3, 1)),
                eq(LocalDate.of(2027, 2, 28)),
                eq(2000),
                eq("TCI-2026-0009"));
    }

    @Test
    void testCanOrganizationMakeRequests_WhenSubscriptionExpired_ShouldBlock() {
        organization.setEnabled(true);
        organization.setBillingPeriod(BillingPeriod.MONTHLY);
        organization.setSubscriptionStartDate(LocalDate.now().minusMonths(1).minusDays(2));
        organization.setSubscriptionEndDate(LocalDate.now().minusDays(1));
        organization.setMonthlyPlanStartDate(organization.getSubscriptionStartDate());
        organization.setMonthlyPlanEndDate(organization.getSubscriptionEndDate());

        assertFalse(planChangeService.canOrganizationMakeRequests(organization));
    }

    @Test
    void testCanOrganizationMakeRequests_AnnualPlanInMonth2_ShouldAdvanceSubCycleAndAllow() {
        LocalDate start = LocalDate.now().minusMonths(1);
        LocalDate annualEnd = start.plusYears(1).minusDays(1);
        organization.setEnabled(true);
        organization.setBillingPeriod(BillingPeriod.ANNUAL);
        organization.setSubscriptionStartDate(start);
        organization.setSubscriptionEndDate(annualEnd);
        organization.setMonthlyPlanStartDate(start);
        organization.setMonthlyPlanEndDate(LocalDate.now().minusDays(1));
        organization.setMonthlyQuota(500);

        when(organizationRepository.save(any(Organization.class))).thenAnswer(inv -> inv.getArgument(0));
        when(usageLogRepository.findByOrganizationIdAndTimestampBetween(eq(1L), any(), any())).thenReturn(List.of());
        when(organizationMapper.computeCredits(any())).thenReturn(10L);

        assertTrue(planChangeService.canOrganizationMakeRequests(organization));
        assertFalse(organization.getMonthlyPlanEndDate().isBefore(LocalDate.now()));
        verify(quotaAlertRepository).deleteByOrganizationId(1L);
    }
}
