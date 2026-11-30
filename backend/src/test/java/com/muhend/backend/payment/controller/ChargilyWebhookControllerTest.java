package com.muhend.backend.payment.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.muhend.backend.organization.model.BillingPeriod;
import com.muhend.backend.payment.config.ChargilyConfig;
import com.muhend.backend.payment.model.Payment;
import com.muhend.backend.payment.service.OnlinePaymentFulfillmentService;
import com.muhend.backend.payment.service.OnlinePaymentFulfillmentService.FailedPaymentCommand;
import com.muhend.backend.payment.service.OnlinePaymentFulfillmentService.SuccessfulPaymentCommand;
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
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ChargilyWebhookControllerTest {

    @Mock private OnlinePaymentFulfillmentService fulfillmentService;

    private ChargilyConfig config;
    private ChargilyWebhookController controller;

    @BeforeEach
    void setUp() {
        config = new ChargilyConfig();
        ReflectionTestUtils.setField(config, "secretKey", "test_sk_chargily_secret");
        ReflectionTestUtils.setField(config, "webhookSecret", "");
        ReflectionTestUtils.setField(config, "currency", "dzd");
        controller = new ChargilyWebhookController(config, new ObjectMapper(), fulfillmentService);
    }

    @Test
    void handleWebhook_rejectsMissingOrInvalidSignature() {
        String payload = "{\"id\":\"evt_1\",\"type\":\"checkout.paid\",\"data\":{\"id\":\"chk_1\"}}";

        ResponseEntity<String> missingResp = controller.handleWebhook(payload, null);
        assertEquals(HttpStatus.BAD_REQUEST, missingResp.getStatusCode());

        ResponseEntity<String> invalidResp = controller.handleWebhook(payload, "deadbeef");
        assertEquals(HttpStatus.BAD_REQUEST, invalidResp.getStatusCode());

        verifyNoInteractions(fulfillmentService);
    }

    @Test
    void handleWebhook_validCheckoutPaidAnnual_forwardsToFulfillment() throws Exception {
        String payload = """
                {
                  "id": "evt_chargily_99",
                  "type": "checkout.paid",
                  "data": {
                    "id": "01JCHK99",
                    "amount": 99000,
                    "payment_method": "edahabia",
                    "metadata": {
                      "organization_id": "12",
                      "pricing_plan_id": "8",
                      "billing_period": "ANNUAL"
                    }
                  }
                }
                """;
        String sig = hmacSha256(payload, "test_sk_chargily_secret");
        when(fulfillmentService.fulfillSuccessfulPayment(any())).thenReturn(true);

        ResponseEntity<String> resp = controller.handleWebhook(payload, sig);
        assertEquals(HttpStatus.OK, resp.getStatusCode());

        ArgumentCaptor<SuccessfulPaymentCommand> captor = ArgumentCaptor.forClass(SuccessfulPaymentCommand.class);
        verify(fulfillmentService).fulfillSuccessfulPayment(captor.capture());

        SuccessfulPaymentCommand cmd = captor.getValue();
        assertEquals("chargily", cmd.getProvider());
        assertEquals("evt_chargily_99", cmd.getEventId());
        assertEquals("01JCHK99", cmd.getProviderPaymentId());
        assertEquals(12L, cmd.getOrganizationId());
        assertEquals(8L, cmd.getPricingPlanId());
        assertEquals(BillingPeriod.ANNUAL, cmd.getBillingPeriod());
        assertEquals(0, new BigDecimal("99000").compareTo(cmd.getAmount()));
        assertEquals("DZD", cmd.getCurrency());
        assertEquals("edahabia", cmd.getPaymentMethod());
    }

    @Test
    void handleWebhook_usesDistinctWebhookSecretWhenConfiguredAndHandlesFailed() throws Exception {
        ReflectionTestUtils.setField(config, "webhookSecret", "custom_wh_secret");
        String payload = """
                {
                  "id": "evt_fail_1",
                  "type": "checkout.failed",
                  "data": {
                    "id": "01JFAIL1",
                    "amount": 3900,
                    "metadata": {
                      "organization_id": "4"
                    }
                  }
                }
                """;
        String sigWithApiSecret = hmacSha256(payload, "test_sk_chargily_secret");
        assertEquals(HttpStatus.BAD_REQUEST, controller.handleWebhook(payload, sigWithApiSecret).getStatusCode());

        String sigWithWebhookSecret = hmacSha256(payload, "custom_wh_secret");
        when(fulfillmentService.recordFailedOrCanceledPayment(any())).thenReturn(true);
        assertEquals(HttpStatus.OK, controller.handleWebhook(payload, sigWithWebhookSecret).getStatusCode());

        ArgumentCaptor<FailedPaymentCommand> captor = ArgumentCaptor.forClass(FailedPaymentCommand.class);
        verify(fulfillmentService).recordFailedOrCanceledPayment(captor.capture());
        assertEquals(Payment.PaymentStatus.FAILED, captor.getValue().getStatus());
        assertEquals(4L, captor.getValue().getOrganizationId());
    }

    private String hmacSha256(String payload, String secret) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
    }
}
