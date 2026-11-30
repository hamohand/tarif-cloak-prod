package com.muhend.backend.payment.service;

import com.muhend.backend.invoice.service.InvoiceService;
import com.muhend.backend.organization.model.BillingPeriod;
import com.muhend.backend.organization.repository.OrganizationRepository;
import com.muhend.backend.organization.service.OrganizationService;
import com.muhend.backend.payment.config.StripeConfig;
import com.muhend.backend.payment.dto.CreateCheckoutSessionRequest;
import com.muhend.backend.payment.repository.SubscriptionRepository;
import com.muhend.backend.pricing.dto.PricingPlanDto;
import com.muhend.backend.pricing.service.PricingPlanService;
import com.stripe.param.checkout.SessionCreateParams;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(MockitoExtension.class)
class StripeServiceTest {

    @Mock private PricingPlanService pricingPlanService;
    @Mock private OrganizationService organizationService;
    @Mock private OrganizationRepository organizationRepository;
    @Mock private SubscriptionRepository subscriptionRepository;
    @Mock private InvoiceService invoiceService;

    private StripeConfig stripeConfig;
    private StripeService stripeService;

    @BeforeEach
    void setUp() {
        stripeConfig = new StripeConfig();
        ReflectionTestUtils.setField(stripeConfig, "secretKey", "sk_test_123");
        ReflectionTestUtils.setField(stripeConfig, "publishableKey", "pk_test_123");
        ReflectionTestUtils.setField(stripeConfig, "webhookSecret", "whsec_test_123");
        ReflectionTestUtils.setField(stripeConfig, "currency", "EUR");
        stripeService = new StripeService(
                stripeConfig, pricingPlanService, organizationService,
                organizationRepository, subscriptionRepository, invoiceService);
        ReflectionTestUtils.setField(stripeService, "baseUrl", "https://tarif.enclume-numerique.com");
    }

    @Test
    void buildCheckoutSessionParams_usesModePaymentForMonthlyAndAnnualWithMetadata() {
        PricingPlanDto euPlan = new PricingPlanDto();
        euPlan.setId(20L);
        euPlan.setName("Essentiel");
        euPlan.setDescription("PME & importateurs");
        euPlan.setCurrency("EUR");
        euPlan.setPricePerMonth(new BigDecimal("29.00"));
        euPlan.setPricePerYear(new BigDecimal("290.00"));

        CreateCheckoutSessionRequest monthlyReq = new CreateCheckoutSessionRequest(
                20L, BillingPeriod.MONTHLY, null, null, null);
        SessionCreateParams monthlyParams = stripeService.buildCheckoutSessionParams(3L, "cus_123", euPlan, monthlyReq);

        assertEquals(SessionCreateParams.Mode.PAYMENT, monthlyParams.getMode());
        assertEquals("cus_123", monthlyParams.getCustomer());
        assertEquals(
                "https://tarif.enclume-numerique.com/payment/success?provider=stripe&session_id={CHECKOUT_SESSION_ID}",
                monthlyParams.getSuccessUrl());
        assertEquals("https://tarif.enclume-numerique.com/payment/cancel?provider=stripe", monthlyParams.getCancelUrl());
        assertEquals(2900L, monthlyParams.getLineItems().get(0).getPriceData().getUnitAmount());
        assertEquals("eur", monthlyParams.getLineItems().get(0).getPriceData().getCurrency());
        assertEquals("MONTHLY", monthlyParams.getMetadata().get("billing_period"));
        assertEquals("tci_checkout", monthlyParams.getMetadata().get("checkout_origin"));
        assertEquals("tci_checkout", monthlyParams.getPaymentIntentData().getMetadata().get("checkout_origin"));

        CreateCheckoutSessionRequest annualReq = new CreateCheckoutSessionRequest(
                20L, BillingPeriod.ANNUAL, null, null, null);
        SessionCreateParams annualParams = stripeService.buildCheckoutSessionParams(3L, "cus_123", euPlan, annualReq);
        assertEquals(SessionCreateParams.Mode.PAYMENT, annualParams.getMode());
        assertEquals(29000L, annualParams.getLineItems().get(0).getPriceData().getUnitAmount());
        assertEquals("ANNUAL", annualParams.getMetadata().get("billing_period"));
        assertEquals("Essentiel (1 an)", annualParams.getLineItems().get(0).getPriceData().getProductData().getName());
    }

    @Test
    void buildCheckoutSessionParams_rejectsDzdAndExternalRedirect() {
        PricingPlanDto dzPlan = new PricingPlanDto();
        dzPlan.setId(10L);
        dzPlan.setName("Essentiel DZ");
        dzPlan.setCurrency("DZD");
        dzPlan.setPricePerMonth(new BigDecimal("3900.00"));

        CreateCheckoutSessionRequest req = new CreateCheckoutSessionRequest(10L, BillingPeriod.MONTHLY, null, null, null);
        assertThrows(IllegalArgumentException.class,
                () -> stripeService.buildCheckoutSessionParams(3L, "cus_123", dzPlan, req));

        PricingPlanDto euPlan = new PricingPlanDto();
        euPlan.setId(20L);
        euPlan.setName("Essentiel");
        euPlan.setCurrency("EUR");
        euPlan.setPricePerMonth(new BigDecimal("29.00"));

        CreateCheckoutSessionRequest badUrlReq = new CreateCheckoutSessionRequest(
                20L, BillingPeriod.MONTHLY, null, "https://phishing.example/ok", null);
        assertThrows(IllegalArgumentException.class,
                () -> stripeService.buildCheckoutSessionParams(3L, "cus_123", euPlan, badUrlReq));
    }

    @Test
    void stripeConfig_requiresWebhookSecretToBeConfigured() {
        StripeConfig incomplete = new StripeConfig();
        ReflectionTestUtils.setField(incomplete, "secretKey", "sk_test_123");
        ReflectionTestUtils.setField(incomplete, "publishableKey", "pk_test_123");
        ReflectionTestUtils.setField(incomplete, "webhookSecret", "");
        assertFalse(incomplete.isConfigured());

        ReflectionTestUtils.setField(incomplete, "webhookSecret", "whsec_test_123");
        assertTrue(incomplete.isConfigured());
    }
}
