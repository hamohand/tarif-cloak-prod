package com.muhend.backend.payment.service;

import com.muhend.backend.invoice.dto.InvoiceDto;
import com.muhend.backend.invoice.model.Invoice;
import com.muhend.backend.invoice.service.InvoiceService;
import com.muhend.backend.organization.dto.OrganizationDto;
import com.muhend.backend.organization.model.BillingPeriod;
import com.muhend.backend.organization.service.OrganizationService;
import com.muhend.backend.payment.config.ChargilyConfig;
import com.muhend.backend.payment.dto.CheckoutSessionResponse;
import com.muhend.backend.payment.dto.CreateCheckoutSessionRequest;
import com.muhend.backend.pricing.dto.PricingPlanDto;
import com.muhend.backend.pricing.service.PricingPlanService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ChargilyServiceTest {

    @Mock private PricingPlanService pricingPlanService;
    @Mock private OrganizationService organizationService;
    @Mock private InvoiceService invoiceService;
    @Mock private RestTemplate restTemplate;

    private ChargilyConfig config;
    private ChargilyService chargilyService;

    @BeforeEach
    void setUp() {
        config = new ChargilyConfig();
        ReflectionTestUtils.setField(config, "secretKey", "test_sk_chargily");
        ReflectionTestUtils.setField(config, "apiUrl", "https://pay.chargily.net/test/api/v2");
        ReflectionTestUtils.setField(config, "currency", "dzd");
        chargilyService = new ChargilyService(config, pricingPlanService, organizationService, invoiceService, restTemplate);
        ReflectionTestUtils.setField(chargilyService, "baseUrl", "https://tarif.enclume-numerique.com");
    }

    @Test
    @SuppressWarnings("unchecked")
    void createCheckoutSession_monthlyAndAnnual_usesCorrectPricesAndMetadata() {
        PricingPlanDto plan = new PricingPlanDto();
        plan.setId(10L);
        plan.setName("Pro / Transit");
        plan.setCurrency("DZD");
        plan.setPricePerMonth(new BigDecimal("9900.00"));
        plan.setPricePerYear(new BigDecimal("99000.00"));

        OrganizationDto org = new OrganizationDto();
        org.setId(5L);
        org.setName("Import DZ");

        when(pricingPlanService.getPricingPlanById(10L)).thenReturn(plan);
        when(organizationService.getOrganizationById(5L)).thenReturn(org);
        when(restTemplate.exchange(
                eq("https://pay.chargily.net/test/api/v2/checkouts"),
                eq(HttpMethod.POST),
                any(HttpEntity.class),
                any(ParameterizedTypeReference.class)))
                .thenReturn(ResponseEntity.ok(Map.of(
                        "id", "01JCHECKOUT",
                        "checkout_url", "https://pay.chargily.net/test/checkouts/01JCHECKOUT")));

        CreateCheckoutSessionRequest annualReq = new CreateCheckoutSessionRequest();
        annualReq.setPricingPlanId(10L);
        annualReq.setBillingPeriod(BillingPeriod.ANNUAL);

        CheckoutSessionResponse resp = chargilyService.createCheckoutSession(5L, annualReq);
        assertEquals("01JCHECKOUT", resp.getSessionId());
        assertEquals("https://pay.chargily.net/test/checkouts/01JCHECKOUT", resp.getUrl());

        ArgumentCaptor<HttpEntity<Map<String, Object>>> captor = ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).exchange(
                eq("https://pay.chargily.net/test/api/v2/checkouts"),
                eq(HttpMethod.POST),
                captor.capture(),
                any(ParameterizedTypeReference.class));

        Map<String, Object> sentBody = captor.getValue().getBody();
        assertNotNull(sentBody);
        assertEquals(99000L, sentBody.get("amount"));
        assertEquals("https://tarif.enclume-numerique.com/payment/success?provider=chargily", sentBody.get("success_url"));
        assertEquals("https://tarif.enclume-numerique.com/payment/cancel?provider=chargily", sentBody.get("failure_url"));

        Map<String, Object> metadata = (Map<String, Object>) sentBody.get("metadata");
        assertEquals("5", metadata.get("organization_id"));
        assertEquals("10", metadata.get("pricing_plan_id"));
        assertEquals("ANNUAL", metadata.get("billing_period"));
    }

    @Test
    void createCheckoutSession_rejectsNonDzdAndMissingAnnualPriceAndExternalRedirect() {
        PricingPlanDto eurPlan = new PricingPlanDto();
        eurPlan.setId(20L);
        eurPlan.setCurrency("EUR");
        eurPlan.setPricePerMonth(new BigDecimal("29.00"));
        when(pricingPlanService.getPricingPlanById(20L)).thenReturn(eurPlan);
        when(organizationService.getOrganizationById(5L)).thenReturn(new OrganizationDto());

        CreateCheckoutSessionRequest eurReq = new CreateCheckoutSessionRequest(20L, BillingPeriod.MONTHLY, null, null, null);
        assertThrows(IllegalArgumentException.class, () -> chargilyService.createCheckoutSession(5L, eurReq));

        PricingPlanDto noAnnualPlan = new PricingPlanDto();
        noAnnualPlan.setId(11L);
        noAnnualPlan.setCurrency("DZD");
        noAnnualPlan.setPricePerMonth(new BigDecimal("3900.00"));
        noAnnualPlan.setPricePerYear(null);
        when(pricingPlanService.getPricingPlanById(11L)).thenReturn(noAnnualPlan);

        CreateCheckoutSessionRequest annualReq = new CreateCheckoutSessionRequest(11L, BillingPeriod.ANNUAL, null, null, null);
        assertThrows(IllegalArgumentException.class, () -> chargilyService.createCheckoutSession(5L, annualReq));

        CreateCheckoutSessionRequest openRedirectReq = new CreateCheckoutSessionRequest(
                11L, BillingPeriod.MONTHLY, null, "https://evil.example/steal", null);
        assertThrows(IllegalArgumentException.class, () -> chargilyService.createCheckoutSession(5L, openRedirectReq));
    }

    @Test
    @SuppressWarnings("unchecked")
    void createInvoiceCheckoutSession_createsCheckoutAndRejectsPaidOrForeignInvoice() {
        InvoiceDto invoice = new InvoiceDto();
        invoice.setId(77L);
        invoice.setOrganizationId(5L);
        invoice.setInvoiceNumber("INV-202611-005");
        invoice.setStatus(Invoice.InvoiceStatus.PENDING);
        invoice.setTotalAmount(new BigDecimal("9900.00"));

        when(invoiceService.getInvoiceById(77L)).thenReturn(invoice);
        when(restTemplate.exchange(
                eq("https://pay.chargily.net/test/api/v2/checkouts"),
                eq(HttpMethod.POST),
                any(HttpEntity.class),
                any(ParameterizedTypeReference.class)))
                .thenReturn(ResponseEntity.ok(Map.of(
                        "id", "01JINV",
                        "checkout_url", "https://pay.chargily.net/test/checkouts/01JINV")));

        CheckoutSessionResponse resp = chargilyService.createInvoiceCheckoutSession(5L, 77L, null, null);
        assertEquals("01JINV", resp.getSessionId());

        assertThrows(IllegalArgumentException.class,
                () -> chargilyService.createInvoiceCheckoutSession(99L, 77L, null, null));

        invoice.setStatus(Invoice.InvoiceStatus.PAID);
        assertThrows(IllegalStateException.class,
                () -> chargilyService.createInvoiceCheckoutSession(5L, 77L, null, null));
    }
}
