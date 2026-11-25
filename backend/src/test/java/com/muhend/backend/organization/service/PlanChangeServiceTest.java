package com.muhend.backend.organization.service;

import com.muhend.backend.alert.repository.QuotaAlertRepository;
import com.muhend.backend.email.service.EmailService;
import com.muhend.backend.internal.dto.QuotaCheckResponse;
import com.muhend.backend.invoice.service.InvoiceService;
import com.muhend.backend.license.dto.LicenseStatusDto;
import com.muhend.backend.license.service.LicenseService;
import com.muhend.backend.organization.dto.OrganizationDto;
import com.muhend.backend.organization.dto.OrganizationMapper;
import com.muhend.backend.organization.model.Organization;
import com.muhend.backend.organization.repository.OrganizationRepository;
import com.muhend.backend.organization.repository.OrganizationUserRepository;
import com.muhend.backend.pricing.service.PricingPlanService;
import com.muhend.backend.usage.repository.UsageLogRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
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
        OrganizationDto dto = new OrganizationDto();
        dto.setMonthlyQuota(100);
        when(organizationMapper.toDto(any(Organization.class))).thenReturn(dto);

        LocalDate today = LocalDate.now();
        OrganizationDto result = planChangeService.resetPlan(1L);

        // Cycle remis à aujourd'hui
        assertEquals(today, organization.getMonthlyPlanStartDate());
        assertEquals(today.plusDays(30), organization.getMonthlyPlanEndDate());

        // Essai réactivé
        assertFalse(organization.getTrialPermanentlyExpired());
        assertNotNull(organization.getTrialExpiresAt());

        // Logs effacés
        verify(usageLogRepository).deleteByOrganizationId(1L);

        // Sauvegarde et réactivation des collaborateurs
        verify(organizationRepository).save(organization);
        verify(collaboratorService).reactivateAllCollaborators(organization);

        assertNotNull(result);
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
}
