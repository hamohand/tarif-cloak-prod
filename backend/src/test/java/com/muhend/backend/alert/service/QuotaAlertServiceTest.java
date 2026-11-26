package com.muhend.backend.alert.service;

import com.muhend.backend.alert.model.QuotaAlert;
import com.muhend.backend.alert.repository.QuotaAlertRepository;
import com.muhend.backend.organization.dto.OrganizationDto;
import com.muhend.backend.organization.service.OrganizationService;
import com.muhend.backend.organization.service.QuotaService;
import com.muhend.backend.usage.repository.UsageLogRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class QuotaAlertServiceTest {

    @Mock
    private QuotaAlertRepository quotaAlertRepository;

    @Mock
    private OrganizationService organizationService;

    @Mock
    private QuotaService quotaService;

    @Mock
    private UsageLogRepository usageLogRepository;

    @InjectMocks
    private QuotaAlertService quotaAlertService;

    private OrganizationDto organization;

    @BeforeEach
    void setUp() {
        organization = new OrganizationDto();
        organization.setId(1L);
        organization.setName("Test Org");
        organization.setPricingPlanId(5L);
        organization.setMonthlyPlanStartDate(LocalDate.now().minusDays(5));
        organization.setMonthlyPlanEndDate(LocalDate.now().plusDays(25));
    }

    @Test
    void testCheckOrganizationQuota_UsesOrganizationMonthlyQuotaInsteadOfPlanQuota() {
        organization.setMonthlyQuota(500);
        when(organizationService.getOrganizationById(1L)).thenReturn(organization);
        when(quotaService.computeOrganizationCredits(eq(1L), any(LocalDateTime.class), any(LocalDateTime.class)))
                .thenReturn(250L);

        quotaAlertService.checkOrganizationQuota(1L);

        verify(quotaAlertRepository, never()).save(any());
    }

    @Test
    void testCheckOrganizationQuota_CreatesWarningAlertUsingOrganizationMonthlyQuota() {
        organization.setMonthlyQuota(500);
        when(organizationService.getOrganizationById(1L)).thenReturn(organization);
        when(quotaService.computeOrganizationCredits(eq(1L), any(LocalDateTime.class), any(LocalDateTime.class)))
                .thenReturn(450L);
        when(quotaAlertRepository.findByOrganizationIdAndIsReadFalseOrderByCreatedAtDesc(1L))
                .thenReturn(List.of());

        quotaAlertService.checkOrganizationQuota(1L);

        ArgumentCaptor<QuotaAlert> captor = ArgumentCaptor.forClass(QuotaAlert.class);
        verify(quotaAlertRepository).save(captor.capture());
        assertEquals(QuotaAlert.AlertType.WARNING, captor.getValue().getAlertType());
        assertEquals(500, captor.getValue().getMonthlyQuota());
        assertEquals(450L, captor.getValue().getCurrentUsage());
    }
}
