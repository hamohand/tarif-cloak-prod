package com.muhend.backend.payment.controller;

import com.muhend.backend.invoice.repository.InvoiceRepository;
import com.muhend.backend.organization.model.BillingPeriod;
import com.muhend.backend.organization.repository.OrganizationRepository;
import com.muhend.backend.payment.config.StripeConfig;
import com.muhend.backend.payment.repository.PaymentRepository;
import com.muhend.backend.payment.repository.SubscriptionRepository;
import com.muhend.backend.payment.service.OnlinePaymentFulfillmentService;
import com.muhend.backend.payment.service.OnlinePaymentFulfillmentService.SuccessfulPaymentCommand;
import com.stripe.Stripe;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class StripeWebhookControllerTest {

    private static final String WEBHOOK_SECRET = "whsec_test_stripe_secret";

    @Mock private SubscriptionRepository subscriptionRepository;
    @Mock private PaymentRepository paymentRepository;
    @Mock private InvoiceRepository invoiceRepository;
    @Mock private OrganizationRepository organizationRepository;
    @Mock private OnlinePaymentFulfillmentService fulfillmentService;

    private StripeWebhookController controller;

    @BeforeEach
    void setUp() {
        StripeConfig config = new StripeConfig();
        ReflectionTestUtils.setField(config, "secretKey", "sk_test_123");
        ReflectionTestUtils.setField(config, "publishableKey", "pk_test_123");
        ReflectionTestUtils.setField(config, "webhookSecret", WEBHOOK_SECRET);
        ReflectionTestUtils.setField(config, "currency", "EUR");
        controller = new StripeWebhookController(
                config, subscriptionRepository, paymentRepository,
                invoiceRepository, organizationRepository, fulfillmentService);
    }

    @Test
    void handleWebhook_rejectsMissingOrInvalidSignature() {
        ResponseEntity<String> missing = controller.handleWebhook("{}", null);
        assertEquals(HttpStatus.BAD_REQUEST, missing.getStatusCode());

        ResponseEntity<String> invalid = controller.handleWebhook("{}", "t=123,v1=bad");
        assertEquals(HttpStatus.BAD_REQUEST, invalid.getStatusCode());
        verifyNoInteractions(fulfillmentService);
    }

    @Test
    void handleWebhook_checkoutSessionCompletedPaid_fulfillsPlanAndPeriod() throws Exception {
        String payload = """
                {
                  "id": "evt_stripe_cs_1",
                  "object": "event",
                  "api_version": "%s",
                  "type": "checkout.session.completed",
                  "data": {
                    "object": {
                      "id": "cs_test_annual_1",
                      "object": "checkout.session",
                      "payment_status": "paid",
                      "payment_intent": "pi_test_1",
                      "customer": "cus_test_1",
                      "amount_total": 79000,
                      "currency": "eur",
                      "metadata": {
                        "checkout_origin": "tci_checkout",
                        "organization_id": "9",
                        "pricing_plan_id": "14",
                        "billing_period": "ANNUAL"
                      }
                    }
                  }
                }
                """.formatted(Stripe.API_VERSION);

        String header = buildStripeSignatureHeader(payload, WEBHOOK_SECRET);
        when(fulfillmentService.fulfillSuccessfulPayment(any())).thenReturn(true);

        ResponseEntity<String> resp = controller.handleWebhook(payload, header);
        assertEquals(HttpStatus.OK, resp.getStatusCode());

        ArgumentCaptor<SuccessfulPaymentCommand> captor = ArgumentCaptor.forClass(SuccessfulPaymentCommand.class);
        verify(fulfillmentService).fulfillSuccessfulPayment(captor.capture());

        SuccessfulPaymentCommand cmd = captor.getValue();
        assertEquals("stripe", cmd.getProvider());
        assertEquals("evt_stripe_cs_1", cmd.getEventId());
        assertEquals("cs_test_annual_1", cmd.getProviderPaymentId());
        assertEquals("pi_test_1", cmd.getPaymentIntentId());
        assertEquals(9L, cmd.getOrganizationId());
        assertEquals(14L, cmd.getPricingPlanId());
        assertEquals(BillingPeriod.ANNUAL, cmd.getBillingPeriod());
        assertEquals(new BigDecimal("790.00"), cmd.getAmount());
        assertEquals("EUR", cmd.getCurrency());
    }

    @Test
    void handleWebhook_checkoutSessionCompletedUnpaid_isIgnored() throws Exception {
        String payload = """
                {
                  "id": "evt_stripe_cs_unpaid",
                  "object": "event",
                  "api_version": "%s",
                  "type": "checkout.session.completed",
                  "data": {
                    "object": {
                      "id": "cs_test_unpaid",
                      "object": "checkout.session",
                      "payment_status": "unpaid",
                      "metadata": {
                        "organization_id": "9",
                        "pricing_plan_id": "14"
                      }
                    }
                  }
                }
                """.formatted(Stripe.API_VERSION);

        ResponseEntity<String> resp = controller.handleWebhook(payload, buildStripeSignatureHeader(payload, WEBHOOK_SECRET));
        assertEquals(HttpStatus.OK, resp.getStatusCode());
        verifyNoInteractions(fulfillmentService);
    }

    @Test
    void handleWebhook_paymentIntentSucceededFromTciCheckout_isIgnoredToAvoidDuplicates() throws Exception {
        String payload = """
                {
                  "id": "evt_pi_tci_1",
                  "object": "event",
                  "api_version": "%s",
                  "type": "payment_intent.succeeded",
                  "data": {
                    "object": {
                      "id": "pi_test_1",
                      "object": "payment_intent",
                      "amount": 2900,
                      "currency": "eur",
                      "customer": "cus_test_1",
                      "metadata": {
                        "checkout_origin": "tci_checkout",
                        "organization_id": "9"
                      }
                    }
                  }
                }
                """.formatted(Stripe.API_VERSION);

        ResponseEntity<String> resp = controller.handleWebhook(payload, buildStripeSignatureHeader(payload, WEBHOOK_SECRET));
        assertEquals(HttpStatus.OK, resp.getStatusCode());
        verifyNoInteractions(fulfillmentService);
    }

    private String buildStripeSignatureHeader(String payload, String secret) throws Exception {
        long timestamp = Instant.now().getEpochSecond();
        String signedPayload = timestamp + "." + payload;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String signature = HexFormat.of().formatHex(mac.doFinal(signedPayload.getBytes(StandardCharsets.UTF_8)));
        return "t=" + timestamp + ",v1=" + signature;
    }
}
