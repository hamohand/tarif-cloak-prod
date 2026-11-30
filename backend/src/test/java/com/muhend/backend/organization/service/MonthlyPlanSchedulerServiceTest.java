package com.muhend.backend.organization.service;

import com.muhend.backend.email.service.EmailService;
import com.muhend.backend.invoice.service.InvoiceService;
import com.muhend.backend.organization.model.BillingPeriod;
import com.muhend.backend.organization.model.Organization;
import com.muhend.backend.organization.repository.OrganizationRepository;
import com.muhend.backend.pricing.dto.PricingPlanDto;
import com.muhend.backend.pricing.service.PricingPlanService;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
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
    @Mock private EmailService emailService;

    @InjectMocks
    private MonthlyPlanSchedulerService schedulerService;

    @BeforeEach
    void setUp() {
        lenient().when(organizationRepository.findByPendingMonthlyPlanChangeDateLessThanEqual(any())).thenReturn(List.of());
        lenient().when(organizationRepository.findByPendingPayPerRequestPlanIdIsNotNull()).thenReturn(List.of());
        lenient().when(organizationRepository.findByTrialExpiresAtBeforeAndTrialPermanentlyExpiredFalse(any(LocalDateTime.class)))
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

    @Test
    void sendSubscriptionExpirationReminders_sendsJ7AndJ2IdempotentlyAndSkipsTrial() {
        LocalDate today = LocalDate.now();
        LocalDate in7Days = today.plusDays(7);
        LocalDate in2Days = today.plusDays(2);

        PricingPlanDto paidPlan = new PricingPlanDto();
        paidPlan.setId(5L);
        paidPlan.setName("Pro / Transit");
        paidPlan.setPricePerMonth(BigDecimal.valueOf(79));

        PricingPlanDto trialPlan = new PricingPlanDto();
        trialPlan.setId(1L);
        trialPlan.setName("Essai gratuit");
        trialPlan.setPricePerMonth(BigDecimal.ZERO);
        trialPlan.setTrialPeriodDays(30);

        Organization orgJ7 = new Organization();
        orgJ7.setId(101L);
        orgJ7.setName("Org J7");
        orgJ7.setEmail("j7@example.com");
        orgJ7.setEnabled(true);
        orgJ7.setPricingPlanId(5L);
        orgJ7.setBillingPeriod(BillingPeriod.MONTHLY);
        orgJ7.setSubscriptionEndDate(in7Days);

        Organization orgJ2AlreadySent = new Organization();
        orgJ2AlreadySent.setId(102L);
        orgJ2AlreadySent.setName("Org J2 Sent");
        orgJ2AlreadySent.setEmail("j2sent@example.com");
        orgJ2AlreadySent.setEnabled(true);
        orgJ2AlreadySent.setPricingPlanId(5L);
        orgJ2AlreadySent.setBillingPeriod(BillingPeriod.ANNUAL);
        orgJ2AlreadySent.setSubscriptionEndDate(in2Days);
        orgJ2AlreadySent.setExpirationReminder2dSentFor(in2Days);

        Organization orgJ2 = new Organization();
        orgJ2.setId(103L);
        orgJ2.setName("Org J2");
        orgJ2.setEmail("j2@example.com");
        orgJ2.setEnabled(true);
        orgJ2.setPricingPlanId(5L);
        orgJ2.setBillingPeriod(BillingPeriod.ANNUAL);
        orgJ2.setSubscriptionEndDate(in2Days);

        Organization orgTrial = new Organization();
        orgTrial.setId(104L);
        orgTrial.setName("Org Trial");
        orgTrial.setEmail("trial@example.com");
        orgTrial.setEnabled(true);
        orgTrial.setPricingPlanId(1L);
        orgTrial.setMonthlyPlanEndDate(in7Days);

        when(pricingPlanService.getPricingPlanById(5L)).thenReturn(paidPlan);
        when(pricingPlanService.getPricingPlanById(1L)).thenReturn(trialPlan);
        when(organizationRepository.findEnabledWithEffectiveEndDateIn(List.of(in7Days, in2Days)))
                .thenReturn(List.of(orgJ7, orgJ2AlreadySent, orgJ2, orgTrial));

        schedulerService.sendSubscriptionExpirationReminders();

        verify(emailService).sendSubscriptionExpirationReminderEmail(
                "j7@example.com", "Org J7", "Pro / Transit", BillingPeriod.MONTHLY, in7Days, 7);
        verify(emailService).sendSubscriptionExpirationReminderEmail(
                "j2@example.com", "Org J2", "Pro / Transit", BillingPeriod.ANNUAL, in2Days, 2);
        verify(emailService, never()).sendSubscriptionExpirationReminderEmail(
                eq("j2sent@example.com"), any(), any(), any(), any(), anyInt());
        verify(emailService, never()).sendSubscriptionExpirationReminderEmail(
                eq("trial@example.com"), any(), any(), any(), any(), anyInt());
        assertEquals(in7Days, orgJ7.getExpirationReminder7dSentFor());
        assertEquals(in2Days, orgJ2.getExpirationReminder2dSentFor());
    }
}
