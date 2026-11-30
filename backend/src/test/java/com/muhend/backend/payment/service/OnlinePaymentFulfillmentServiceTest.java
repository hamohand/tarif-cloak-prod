package com.muhend.backend.payment.service;

import com.muhend.backend.invoice.dto.InvoiceDto;
import com.muhend.backend.invoice.model.Invoice;
import com.muhend.backend.invoice.repository.InvoiceRepository;
import com.muhend.backend.invoice.service.InvoiceService;
import com.muhend.backend.organization.dto.OrganizationDto;
import com.muhend.backend.organization.dto.QuotaCheckResult;
import com.muhend.backend.organization.model.BillingPeriod;
import com.muhend.backend.organization.model.Organization;
import com.muhend.backend.organization.repository.OrganizationRepository;
import com.muhend.backend.organization.service.PlanChangeService;
import com.muhend.backend.organization.service.QuotaService;
import com.muhend.backend.payment.model.Payment;
import com.muhend.backend.payment.model.ProcessedWebhookEvent;
import com.muhend.backend.payment.repository.PaymentRepository;
import com.muhend.backend.payment.repository.ProcessedWebhookEventRepository;
import com.muhend.backend.payment.service.OnlinePaymentFulfillmentService.SuccessfulPaymentCommand;
import com.muhend.backend.pricing.dto.PricingPlanDto;
import com.muhend.backend.pricing.service.PricingPlanService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OnlinePaymentFulfillmentServiceTest {

    @Mock private ProcessedWebhookEventRepository processedWebhookEventRepository;
    @Mock private PaymentRepository paymentRepository;
    @Mock private InvoiceRepository invoiceRepository;
    @Mock private OrganizationRepository organizationRepository;
    @Mock private PricingPlanService pricingPlanService;
    @Mock private PlanChangeService planChangeService;
    @Mock private QuotaService quotaService;
    @Mock private InvoiceService invoiceService;

    @InjectMocks
    private OnlinePaymentFulfillmentService fulfillmentService;

    @Test
    void fulfillSuccessfulPayment_ignoresDuplicateWebhookEvent() {
        when(processedWebhookEventRepository.existsByProviderAndEventId("stripe", "evt_dup"))
                .thenReturn(true);

        boolean processed = fulfillmentService.fulfillSuccessfulPayment(
                SuccessfulPaymentCommand.builder()
                        .provider("stripe")
                        .eventId("evt_dup")
                        .eventType("checkout.session.completed")
                        .providerPaymentId("cs_1")
                        .organizationId(1L)
                        .pricingPlanId(20L)
                        .billingPeriod(BillingPeriod.ANNUAL)
                        .amount(new BigDecimal("290.00"))
                        .currency("EUR")
                        .build());

        assertFalse(processed);
        verifyNoInteractions(paymentRepository, planChangeService, invoiceService);
    }

    @Test
    void fulfillSuccessfulPayment_annualSamePlanWithRemainingQuota_extendsAndGeneratesPaidInvoice() {
        LocalDate currentEnd = LocalDate.now().plusDays(5);
        Organization existingOrg = new Organization();
        existingOrg.setId(1L);
        existingOrg.setPricingPlanId(20L);
        existingOrg.setSubscriptionEndDate(currentEnd);

        OrganizationDto activatedDto = new OrganizationDto();
        activatedDto.setId(1L);
        activatedDto.setSubscriptionStartDate(currentEnd.plusDays(1));
        activatedDto.setSubscriptionEndDate(currentEnd.plusYears(1));

        PricingPlanDto planDto = new PricingPlanDto();
        planDto.setId(20L);
        planDto.setName("Essentiel");
        planDto.setCurrency("EUR");

        InvoiceDto generatedInvoice = new InvoiceDto();
        generatedInvoice.setId(99L);

        when(processedWebhookEventRepository.existsByProviderAndEventId("stripe", "evt_1")).thenReturn(false);
        when(paymentRepository.findByPaymentProviderPaymentId("cs_annual")).thenReturn(Optional.empty());
        when(paymentRepository.findByPaymentProviderPaymentIntentId("pi_annual")).thenReturn(Optional.empty());
        when(processedWebhookEventRepository.save(any(ProcessedWebhookEvent.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(paymentRepository.save(any(Payment.class))).thenAnswer(inv -> {
            Payment p = inv.getArgument(0);
            if (p.getId() == null) {
                p.setId(55L);
            }
            return p;
        });
        when(organizationRepository.findById(1L)).thenReturn(Optional.of(existingOrg));
        when(quotaService.checkQuotaWithResult(1L))
                .thenReturn(new QuotaCheckResult(true, false, null, 0L, 1500));
        when(planChangeService.activatePlan(
                eq(1L), eq(20L), eq(BillingPeriod.ANNUAL), isNull(), eq(true), eq("Stripe cs_annual")))
                .thenReturn(activatedDto);
        when(pricingPlanService.getPricingPlanById(20L)).thenReturn(planDto);
        when(invoiceService.generatePaidSubscriptionInvoice(
                eq(1L), eq(planDto), eq(BillingPeriod.ANNUAL),
                eq(currentEnd.plusDays(1)), eq(currentEnd.plusYears(1)),
                eq(new BigDecimal("290.00")), eq("stripe"), eq("cs_annual"), eq("pi_annual"), eq(55L)))
                .thenReturn(generatedInvoice);

        boolean processed = fulfillmentService.fulfillSuccessfulPayment(
                SuccessfulPaymentCommand.builder()
                        .provider("stripe")
                        .eventId("evt_1")
                        .eventType("checkout.session.completed")
                        .providerPaymentId("cs_annual")
                        .paymentIntentId("pi_annual")
                        .organizationId(1L)
                        .pricingPlanId(20L)
                        .billingPeriod(BillingPeriod.ANNUAL)
                        .amount(new BigDecimal("290.00"))
                        .currency("EUR")
                        .paymentMethod("card")
                        .description("Paiement Stripe — 1 an")
                        .build());

        assertTrue(processed);
        ArgumentCaptor<Payment> savedPaymentCaptor = ArgumentCaptor.forClass(Payment.class);
        verify(paymentRepository, times(2)).save(savedPaymentCaptor.capture());
        assertEquals(99L, savedPaymentCaptor.getValue().getInvoiceId());
    }

    @Test
    void fulfillSuccessfulPayment_withInvoiceId_marksExistingInvoicePaidWithoutGeneratingNewOne() {
        Invoice pendingInvoice = new Invoice();
        pendingInvoice.setId(44L);
        pendingInvoice.setOrganizationId(7L);
        pendingInvoice.setStatus(Invoice.InvoiceStatus.PENDING);

        when(processedWebhookEventRepository.existsByProviderAndEventId("chargily", "evt_ch_1")).thenReturn(false);
        when(paymentRepository.findByPaymentProviderPaymentId("chk_44")).thenReturn(Optional.empty());
        when(processedWebhookEventRepository.save(any(ProcessedWebhookEvent.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(paymentRepository.save(any(Payment.class))).thenAnswer(inv -> {
            Payment p = inv.getArgument(0);
            p.setId(88L);
            return p;
        });
        when(invoiceRepository.findById(44L)).thenReturn(Optional.of(pendingInvoice));

        boolean processed = fulfillmentService.fulfillSuccessfulPayment(
                SuccessfulPaymentCommand.builder()
                        .provider("chargily")
                        .eventId("evt_ch_1")
                        .eventType("checkout.paid")
                        .providerPaymentId("chk_44")
                        .organizationId(7L)
                        .invoiceId(44L)
                        .amount(new BigDecimal("9900"))
                        .currency("DZD")
                        .build());

        assertTrue(processed);
        assertEquals(Invoice.InvoiceStatus.PAID, pendingInvoice.getStatus());
        assertEquals(88L, pendingInvoice.getPaymentId());
        assertEquals("chargily", pendingInvoice.getPaymentProvider());
        verify(invoiceRepository).save(pendingInvoice);
        verifyNoInteractions(planChangeService, invoiceService);
    }
}
