package com.muhend.backend.organization.service;

import com.muhend.backend.invoice.service.InvoiceService;
import com.muhend.backend.organization.model.BillingPeriod;
import com.muhend.backend.organization.model.Organization;
import com.muhend.backend.organization.repository.OrganizationRepository;
import com.muhend.backend.pricing.service.PricingPlanService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class MonthlyPlanSchedulerServiceTest {

    @Mock private OrganizationRepository organizationRepository;
    @Mock private PricingPlanService pricingPlanService;
    @Mock private InvoiceService invoiceService;
    @Mock private QuotaService quotaService;
    @Mock private PlanChangeService planChangeService;

    @InjectMocks
    private MonthlyPlanSchedulerService schedulerService;

    @BeforeEach
    void setUp() {
        when(organizationRepository.findByPendingMonthlyPlanChangeDateLessThanEqual(any())).thenReturn(List.of());
        when(organizationRepository.findByPendingPayPerRequestPlanIdIsNotNull()).thenReturn(List.of());
        when(organizationRepository.findByTrialExpiresAtBeforeAndTrialPermanentlyExpiredFalse(any(LocalDateTime.class)))
                .thenReturn(List.of());
    }

    @Test
    void expiredMonthlyPlan_shouldNotAutoRenew() {
        LocalDate today = LocalDate.now();
        Organization monthlyOrg = new Organization();
        monthlyOrg.setId(10L);
        monthlyOrg.setPricingPlanId(2L);
        monthlyOrg.setBillingPeriod(BillingPeriod.MONTHLY);
        monthlyOrg.setSubscriptionStartDate(today.minusMonths(1));
        monthlyOrg.setSubscriptionEndDate(today.minusDays(1));
        monthlyOrg.setMonthlyPlanStartDate(today.minusMonths(1));
        monthlyOrg.setMonthlyPlanEndDate(today.minusDays(1));

        when(organizationRepository.findByMonthlyPlanEndDateLessThan(today)).thenReturn(List.of(monthlyOrg));

        schedulerService.processMonthlyPlanCycles();

        verify(planChangeService, never()).initializeMonthlyPlanCycle(any(), any());
        verify(planChangeService, never()).advanceActiveSubscriptionCycleIfNeeded(any(), any());
    }

    @Test
    void activeAnnualPlanWithEndedMonthlyWindow_shouldAdvanceSubCycle() {
        LocalDate today = LocalDate.now();
        Organization annualOrg = new Organization();
        annualOrg.setId(20L);
        annualOrg.setPricingPlanId(3L);
        annualOrg.setBillingPeriod(BillingPeriod.ANNUAL);
        annualOrg.setSubscriptionStartDate(today.minusMonths(1));
        annualOrg.setSubscriptionEndDate(today.plusMonths(11).minusDays(1));
        annualOrg.setMonthlyPlanStartDate(today.minusMonths(1));
        annualOrg.setMonthlyPlanEndDate(today.minusDays(1));

        when(organizationRepository.findByMonthlyPlanEndDateLessThan(today)).thenReturn(List.of(annualOrg));
        when(planChangeService.advanceActiveSubscriptionCycleIfNeeded(annualOrg, today)).thenReturn(true);

        schedulerService.processMonthlyPlanCycles();

        verify(planChangeService).advanceActiveSubscriptionCycleIfNeeded(eq(annualOrg), eq(today));
    }

    @Test
    void expiredAnnualPlan_shouldNotAutoRenew() {
        LocalDate today = LocalDate.now();
        Organization expiredAnnual = new Organization();
        expiredAnnual.setId(30L);
        expiredAnnual.setPricingPlanId(3L);
        expiredAnnual.setBillingPeriod(BillingPeriod.ANNUAL);
        expiredAnnual.setSubscriptionStartDate(today.minusYears(1));
        expiredAnnual.setSubscriptionEndDate(today.minusDays(1));
        expiredAnnual.setMonthlyPlanStartDate(today.minusMonths(1));
        expiredAnnual.setMonthlyPlanEndDate(today.minusDays(1));

        when(organizationRepository.findByMonthlyPlanEndDateLessThan(today)).thenReturn(List.of(expiredAnnual));

        schedulerService.processMonthlyPlanCycles();

        verify(planChangeService, never()).advanceActiveSubscriptionCycleIfNeeded(any(), any());
        verify(planChangeService, never()).initializeMonthlyPlanCycle(any(), any());
    }
}
