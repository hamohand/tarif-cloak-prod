package com.muhend.backend.payment.controller;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.muhend.backend.organization.model.BillingPeriod;
import com.muhend.backend.payment.config.ChargilyConfig;
import com.muhend.backend.payment.model.Payment;
import com.muhend.backend.payment.service.OnlinePaymentFulfillmentService;
import com.muhend.backend.payment.service.OnlinePaymentFulfillmentService.FailedPaymentCommand;
import com.muhend.backend.payment.service.OnlinePaymentFulfillmentService.SuccessfulPaymentCommand;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;

/**
 * Controller pour recevoir les webhooks Chargily Pay v2.
 * Route : POST /webhooks/chargily (public via SecurityConfig /webhooks/**).
 *
 * La sécurité est assurée par vérification HMAC-SHA256 de la signature.
 * Le traitement est atomique et idempotent via OnlinePaymentFulfillmentService.
 */
@RestController
@RequestMapping("/webhooks/chargily")
@RequiredArgsConstructor
@Slf4j
public class ChargilyWebhookController {

    private static final String PROVIDER = "chargily";

    private final ChargilyConfig config;
    private final ObjectMapper objectMapper;
    private final OnlinePaymentFulfillmentService fulfillmentService;

    @PostMapping
    public ResponseEntity<String> handleWebhook(
            @RequestBody String payload,
            @RequestHeader(value = "signature", required = false) String signature) {

        if (!config.isConfigured()) {
            log.error("Chargily non configuré (clé API manquante)");
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body("Chargily not configured");
        }

        if (signature == null || signature.isBlank() || !verifySignature(payload, signature)) {
            log.error("Signature webhook Chargily absente ou invalide");
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body("Invalid signature");
        }

        try {
            Map<String, Object> event = objectMapper.readValue(
                    payload, new TypeReference<Map<String, Object>>() {});

            String type = asString(event.get("type"));
            String eventId = asString(event.get("id"));

            log.info("Webhook Chargily reçu: type={}, id={}", type, eventId);

            @SuppressWarnings("unchecked")
            Map<String, Object> data = (Map<String, Object>) event.get("data");
            if (data == null) {
                log.warn("Payload webhook Chargily sans objet data (type={}, id={})", type, eventId);
                return ResponseEntity.ok("ok");
            }

            switch (type != null ? type : "") {
                case "checkout.paid"     -> handlePaid(eventId, type, data);
                case "checkout.failed"   -> handleFailedOrCanceled(eventId, type, data, Payment.PaymentStatus.FAILED,
                        "Échec paiement Chargily", "Paiement échoué ou refusé");
                case "checkout.canceled" -> handleFailedOrCanceled(eventId, type, data, Payment.PaymentStatus.CANCELED,
                        "Paiement Chargily annulé", null);
                default -> log.debug("Événement Chargily non géré: {}", type);
            }

        } catch (Exception e) {
            log.error("Erreur lors du traitement du webhook Chargily", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body("Error processing webhook");
        }

        return ResponseEntity.ok("ok");
    }

    private void handlePaid(String eventId, String eventType, Map<String, Object> data) {
        String checkoutId = asString(data.get("id"));
        BigDecimal amount = parseAmount(data.get("amount"));
        String currency = config.getCurrency() != null && !config.getCurrency().isBlank()
                ? config.getCurrency().toUpperCase(Locale.ROOT)
                : "DZD";
        String paymentMethod = asString(data.get("payment_method"));

        Map<String, String> metadata = extractMetadata(data.get("metadata"));
        if (metadata.isEmpty()) {
            log.warn("Pas de metadata dans checkout.paid: checkoutId={}", checkoutId);
            return;
        }

        Long organizationId = parseLongSafe(metadata.get("organization_id"));
        if (organizationId == null) {
            log.warn("organization_id manquant ou invalide dans metadata Chargily: checkoutId={}", checkoutId);
            return;
        }

        Long invoiceId = parseLongSafe(metadata.get("invoice_id"));
        Long planId = parseLongSafe(metadata.get("pricing_plan_id"));
        BillingPeriod billingPeriod = parseBillingPeriod(metadata.get("billing_period"));
        String effectiveEventId = (eventId != null && !eventId.isBlank())
                ? eventId
                : (checkoutId != null ? checkoutId + ":paid" : null);

        fulfillmentService.fulfillSuccessfulPayment(
                SuccessfulPaymentCommand.builder()
                        .provider(PROVIDER)
                        .eventId(effectiveEventId)
                        .eventType(eventType != null ? eventType : "checkout.paid")
                        .providerPaymentId(checkoutId)
                        .organizationId(organizationId)
                        .pricingPlanId(planId)
                        .billingPeriod(billingPeriod)
                        .invoiceId(invoiceId)
                        .amount(amount)
                        .currency(currency)
                        .paymentMethod(paymentMethod != null ? paymentMethod : "chargily")
                        .description("Paiement Chargily"
                                + (planId != null ? " — " + billingPeriod.getFrenchLabel() : "")
                                + (invoiceId != null ? " — Facture #" + invoiceId : ""))
                        .build()
        );
    }

    private void handleFailedOrCanceled(
            String eventId,
            String eventType,
            Map<String, Object> data,
            Payment.PaymentStatus status,
            String description,
            String failureReason) {
        String checkoutId = asString(data.get("id"));
        BigDecimal amount = parseAmount(data.get("amount"));
        String currency = config.getCurrency() != null && !config.getCurrency().isBlank()
                ? config.getCurrency().toUpperCase(Locale.ROOT)
                : "DZD";

        Map<String, String> metadata = extractMetadata(data.get("metadata"));
        Long organizationId = parseLongSafe(metadata.get("organization_id"));
        String effectiveEventId = (eventId != null && !eventId.isBlank())
                ? eventId
                : (checkoutId != null ? checkoutId + ":" + status.name().toLowerCase(Locale.ROOT) : null);

        fulfillmentService.recordFailedOrCanceledPayment(
                FailedPaymentCommand.builder()
                        .provider(PROVIDER)
                        .eventId(effectiveEventId)
                        .eventType(eventType)
                        .providerPaymentId(checkoutId)
                        .organizationId(organizationId)
                        .amount(amount)
                        .currency(currency)
                        .status(status)
                        .description(description)
                        .failureReason(failureReason)
                        .build()
        );
    }

    /**
     * Vérifie la signature HMAC-SHA256 du webhook Chargily.
     * Utilise webhookSecret s'il est renseigné, sinon secretKey (standard Chargily Pay v2).
     */
    boolean verifySignature(String payload, String receivedSignature) {
        try {
            String signingSecret = (config.getWebhookSecret() != null && !config.getWebhookSecret().isBlank())
                    ? config.getWebhookSecret().trim()
                    : config.getSecretKey();
            if (signingSecret == null || signingSecret.isBlank() || receivedSignature == null) {
                return false;
            }
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(signingSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] hash = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            String computed = HexFormat.of().formatHex(hash);
            String normalizedReceived = receivedSignature.trim().toLowerCase(Locale.ROOT);
            return MessageDigest.isEqual(
                    computed.getBytes(StandardCharsets.UTF_8),
                    normalizedReceived.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            log.error("Erreur lors de la vérification de signature Chargily", e);
            return false;
        }
    }

    private Map<String, String> extractMetadata(Object raw) {
        Map<String, String> result = new HashMap<>();
        if (raw instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) {
                    result.put(String.valueOf(entry.getKey()), String.valueOf(entry.getValue()));
                }
            }
        }
        return result;
    }

    private BigDecimal parseAmount(Object rawAmount) {
        if (rawAmount instanceof Number num) {
            return BigDecimal.valueOf(num.doubleValue());
        }
        if (rawAmount instanceof String str && !str.isBlank()) {
            try {
                return new BigDecimal(str.trim());
            } catch (NumberFormatException ignored) {
                return BigDecimal.ZERO;
            }
        }
        return BigDecimal.ZERO;
    }

    private BillingPeriod parseBillingPeriod(String raw) {
        if (raw == null || raw.isBlank()) {
            return BillingPeriod.MONTHLY;
        }
        try {
            return BillingPeriod.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            log.warn("billing_period inconnu '{}', repli MONTHLY", raw);
            return BillingPeriod.MONTHLY;
        }
    }

    private Long parseLongSafe(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private String asString(Object value) {
        return value != null ? String.valueOf(value) : null;
    }
}
