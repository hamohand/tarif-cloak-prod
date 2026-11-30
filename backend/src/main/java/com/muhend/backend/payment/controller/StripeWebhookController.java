package com.muhend.backend.payment.controller;

import com.muhend.backend.invoice.model.Invoice;
import com.muhend.backend.invoice.repository.InvoiceRepository;
import com.muhend.backend.organization.model.BillingPeriod;
import com.muhend.backend.organization.model.Organization;
import com.muhend.backend.organization.repository.OrganizationRepository;
import com.muhend.backend.payment.config.StripeConfig;
import com.muhend.backend.payment.model.Payment;
import com.muhend.backend.payment.model.Subscription;
import com.muhend.backend.payment.repository.PaymentRepository;
import com.muhend.backend.payment.repository.SubscriptionRepository;
import com.muhend.backend.payment.service.OnlinePaymentFulfillmentService;
import com.muhend.backend.payment.service.OnlinePaymentFulfillmentService.FailedPaymentCommand;
import com.muhend.backend.payment.service.OnlinePaymentFulfillmentService.SuccessfulPaymentCommand;
import com.stripe.exception.EventDataObjectDeserializationException;
import com.stripe.exception.SignatureVerificationException;
import com.stripe.model.Event;
import com.stripe.model.EventDataObjectDeserializer;
import com.stripe.model.PaymentIntent;
import com.stripe.model.StripeObject;
import com.stripe.model.checkout.Session;
import com.stripe.net.Webhook;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Locale;
import java.util.Map;

/**
 * Controller pour gérer les webhooks Stripe.
 * Les paiements de forfaits 1 mois / 1 an et les règlements de factures passent par
 * {@code checkout.session.completed} (Mode.PAYMENT) via {@link OnlinePaymentFulfillmentService}.
 */
@RestController
@RequestMapping("/webhooks/stripe")
@Slf4j
public class StripeWebhookController {

    private static final String PROVIDER = "stripe";

    private final StripeConfig stripeConfig;
    private final SubscriptionRepository subscriptionRepository;
    private final PaymentRepository paymentRepository;
    private final InvoiceRepository invoiceRepository;
    private final OrganizationRepository organizationRepository;
    private final OnlinePaymentFulfillmentService fulfillmentService;

    public StripeWebhookController(
            StripeConfig stripeConfig,
            SubscriptionRepository subscriptionRepository,
            PaymentRepository paymentRepository,
            InvoiceRepository invoiceRepository,
            OrganizationRepository organizationRepository,
            OnlinePaymentFulfillmentService fulfillmentService) {
        this.stripeConfig = stripeConfig;
        this.subscriptionRepository = subscriptionRepository;
        this.paymentRepository = paymentRepository;
        this.invoiceRepository = invoiceRepository;
        this.organizationRepository = organizationRepository;
        this.fulfillmentService = fulfillmentService;
    }

    /**
     * Endpoint public pour recevoir les webhooks Stripe (authentifié par Stripe-Signature).
     */
    @PostMapping
    public ResponseEntity<String> handleWebhook(
            @RequestBody String payload,
            @RequestHeader(value = "Stripe-Signature", required = false) String sigHeader) {

        if (!stripeConfig.isConfigured() || stripeConfig.getWebhookSecret() == null
                || stripeConfig.getWebhookSecret().isBlank()) {
            log.error("Stripe webhook secret n'est pas configuré");
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("Webhook secret not configured");
        }

        if (sigHeader == null || sigHeader.isBlank()) {
            log.error("En-tête Stripe-Signature manquant");
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body("Missing Stripe-Signature header");
        }

        Event event;
        try {
            event = Webhook.constructEvent(payload, sigHeader, stripeConfig.getWebhookSecret());
        } catch (SignatureVerificationException e) {
            log.error("Erreur de vérification de signature du webhook Stripe", e);
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body("Invalid signature");
        } catch (Exception e) {
            log.error("Erreur lors du parsing du webhook Stripe", e);
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body("Error processing webhook");
        }

        log.info("Webhook Stripe reçu: type={}, id={}", event.getType(), event.getId());

        try {
            switch (event.getType()) {
                case "checkout.session.completed":
                    handleCheckoutSessionCompleted(event);
                    break;
                case "checkout.session.expired":
                    handleCheckoutSessionExpired(event);
                    break;
                case "customer.subscription.created":
                case "customer.subscription.updated":
                    handleSubscriptionUpdated(event);
                    break;
                case "customer.subscription.deleted":
                    handleSubscriptionDeleted(event);
                    break;
                case "invoice.payment_succeeded":
                    handleInvoicePaymentSucceeded(event);
                    break;
                case "invoice.payment_failed":
                    handleInvoicePaymentFailed(event);
                    break;
                case "payment_intent.succeeded":
                    handlePaymentIntentSucceeded(event);
                    break;
                case "payment_intent.payment_failed":
                    handlePaymentIntentFailed(event);
                    break;
                default:
                    log.debug("Événement Stripe non géré: {}", event.getType());
            }
        } catch (Exception e) {
            log.error("Erreur lors du traitement de l'événement Stripe: {}", event.getType(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("Error processing event");
        }

        return ResponseEntity.ok("Webhook processed successfully");
    }

    /**
     * Gère l'événement checkout.session.completed (paiement ponctuel 1 mois / 1 an ou facture).
     */
    private void handleCheckoutSessionCompleted(Event event) {
        Session session = deserializeStripeObject(event, Session.class);
        if (session == null) {
            log.warn("Session null dans checkout.session.completed (eventId={})", event.getId());
            return;
        }

        if (!"paid".equalsIgnoreCase(session.getPaymentStatus())) {
            log.info("Session Checkout {} ignorée car payment_status={}",
                    session.getId(), session.getPaymentStatus());
            return;
        }

        Map<String, String> metadata = session.getMetadata();
        if (metadata == null || metadata.isEmpty()) {
            log.warn("Métadonnées manquantes dans checkout.session.completed: sessionId={}", session.getId());
            return;
        }

        Long organizationId = resolveOrganizationId(metadata.get("organization_id"), session.getCustomer());
        if (organizationId == null) {
            log.warn("organization_id introuvable pour checkout.session.completed: sessionId={}", session.getId());
            return;
        }

        Long pricingPlanId = parseLongSafe(metadata.get("pricing_plan_id"));
        Long invoiceId = parseLongSafe(metadata.get("invoice_id"));
        BillingPeriod billingPeriod = parseBillingPeriod(metadata.get("billing_period"));

        BigDecimal amount = session.getAmountTotal() != null
                ? BigDecimal.valueOf(session.getAmountTotal()).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;
        String currency = session.getCurrency() != null && !session.getCurrency().isBlank()
                ? session.getCurrency().toUpperCase(Locale.ROOT)
                : (stripeConfig.getCurrency() != null ? stripeConfig.getCurrency().toUpperCase(Locale.ROOT) : "EUR");

        fulfillmentService.fulfillSuccessfulPayment(
                SuccessfulPaymentCommand.builder()
                        .provider(PROVIDER)
                        .eventId(event.getId())
                        .eventType(event.getType())
                        .providerPaymentId(session.getId())
                        .paymentIntentId(session.getPaymentIntent())
                        .organizationId(organizationId)
                        .pricingPlanId(pricingPlanId)
                        .billingPeriod(billingPeriod)
                        .invoiceId(invoiceId)
                        .amount(amount)
                        .currency(currency)
                        .paymentMethod("card")
                        .description("Paiement Stripe"
                                + (pricingPlanId != null ? " — " + billingPeriod.getFrenchLabel() : "")
                                + (invoiceId != null ? " — Facture #" + invoiceId : ""))
                        .build()
        );
    }

    private void handleCheckoutSessionExpired(Event event) {
        Session session = deserializeStripeObject(event, Session.class);
        if (session == null) {
            return;
        }
        Map<String, String> metadata = session.getMetadata();
        Long organizationId = resolveOrganizationId(
                metadata != null ? metadata.get("organization_id") : null,
                session.getCustomer());
        BigDecimal amount = session.getAmountTotal() != null
                ? BigDecimal.valueOf(session.getAmountTotal()).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;
        String currency = session.getCurrency() != null && !session.getCurrency().isBlank()
                ? session.getCurrency().toUpperCase(Locale.ROOT)
                : "EUR";

        fulfillmentService.recordFailedOrCanceledPayment(
                FailedPaymentCommand.builder()
                        .provider(PROVIDER)
                        .eventId(event.getId())
                        .eventType(event.getType())
                        .providerPaymentId(session.getId())
                        .paymentIntentId(session.getPaymentIntent())
                        .organizationId(organizationId)
                        .amount(amount)
                        .currency(currency)
                        .status(Payment.PaymentStatus.CANCELED)
                        .description("Session Stripe expirée")
                        .build()
        );
    }

    private void handleSubscriptionUpdated(Event event) {
        com.stripe.model.Subscription stripeSubscription =
                deserializeStripeObject(event, com.stripe.model.Subscription.class);
        if (stripeSubscription == null) {
            log.warn("Subscription null dans customer.subscription.updated");
            return;
        }

        Map<String, String> metadata = stripeSubscription.getMetadata();
        String organizationIdStr = metadata != null ? metadata.get("organization_id") : null;
        String pricingPlanIdStr = metadata != null ? metadata.get("pricing_plan_id") : null;

        if (organizationIdStr == null || pricingPlanIdStr == null) {
            log.warn("Métadonnées manquantes dans l'abonnement Stripe: organizationId={}, pricingPlanId={}",
                    organizationIdStr, pricingPlanIdStr);
            return;
        }

        Long organizationId = Long.parseLong(organizationIdStr);
        Long pricingPlanId = Long.parseLong(pricingPlanIdStr);

        Subscription subscription = subscriptionRepository
                .findByPaymentProviderSubscriptionId(stripeSubscription.getId())
                .orElse(null);

        if (subscription == null) {
            subscription = new Subscription();
            subscription.setOrganizationId(organizationId);
            subscription.setPricingPlanId(pricingPlanId);
            subscription.setPaymentProvider(PROVIDER);
            subscription.setPaymentProviderSubscriptionId(stripeSubscription.getId());
            subscription.setPaymentProviderCustomerId(stripeSubscription.getCustomer());
        }

        subscription.setStatus(mapStripeSubscriptionStatus(stripeSubscription.getStatus()));
        subscription.setCurrentPeriodStart(toLocalDateTime(stripeSubscription.getCurrentPeriodStart()));
        subscription.setCurrentPeriodEnd(toLocalDateTime(stripeSubscription.getCurrentPeriodEnd()));

        if (stripeSubscription.getTrialEnd() != null) {
            subscription.setTrialStart(toLocalDateTime(stripeSubscription.getTrialStart()));
            subscription.setTrialEnd(toLocalDateTime(stripeSubscription.getTrialEnd()));
        }

        if (stripeSubscription.getCanceledAt() != null) {
            subscription.setCanceledAt(toLocalDateTime(stripeSubscription.getCanceledAt()));
        }

        subscription.setCancelAtPeriodEnd(Boolean.TRUE.equals(stripeSubscription.getCancelAtPeriodEnd()));
        subscriptionRepository.save(subscription);
    }

    private void handleSubscriptionDeleted(Event event) {
        com.stripe.model.Subscription stripeSubscription =
                deserializeStripeObject(event, com.stripe.model.Subscription.class);
        if (stripeSubscription == null) {
            return;
        }

        subscriptionRepository.findByPaymentProviderSubscriptionId(stripeSubscription.getId())
                .ifPresent(subscription -> {
                    subscription.setStatus(Subscription.SubscriptionStatus.CANCELED);
                    subscription.setCanceledAt(LocalDateTime.now());
                    subscriptionRepository.save(subscription);
                    log.info("Abonnement annulé: id={}", subscription.getId());
                });
    }

    private void handleInvoicePaymentSucceeded(Event event) {
        com.stripe.model.Invoice stripeInvoice =
                deserializeStripeObject(event, com.stripe.model.Invoice.class);
        if (stripeInvoice == null) {
            return;
        }

        String customerId = stripeInvoice.getCustomer();
        Organization organization = organizationRepository.findByStripeCustomerId(customerId).orElse(null);
        if (organization == null) {
            log.warn("Organisation introuvable pour le client Stripe: {}", customerId);
            return;
        }

        String chargeId = stripeInvoice.getCharge();
        Payment payment = (chargeId != null
                ? paymentRepository.findByPaymentProviderPaymentId(chargeId)
                : java.util.Optional.<Payment>empty())
                .orElseGet(() -> {
                    Payment newPayment = new Payment();
                    newPayment.setOrganizationId(organization.getId());
                    newPayment.setPaymentProvider(PROVIDER);
                    newPayment.setCurrency(stripeInvoice.getCurrency() != null
                            ? stripeInvoice.getCurrency().toUpperCase(Locale.ROOT)
                            : "EUR");
                    return newPayment;
                });

        payment.setAmount(BigDecimal.valueOf(stripeInvoice.getAmountPaid()).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP));
        payment.setStatus(Payment.PaymentStatus.SUCCEEDED);
        payment.setPaymentProviderPaymentId(chargeId != null ? chargeId : stripeInvoice.getId());
        payment.setPaymentProviderPaymentIntentId(stripeInvoice.getPaymentIntent() != null ? stripeInvoice.getPaymentIntent() : "");
        payment.setDescription("Paiement d'abonnement - " + stripeInvoice.getNumber());
        payment.setInvoiceUrl(stripeInvoice.getHostedInvoiceUrl());
        payment.setReceiptUrl(stripeInvoice.getHostedInvoiceUrl());
        if (stripeInvoice.getStatusTransitions() != null && stripeInvoice.getStatusTransitions().getPaidAt() != null) {
            payment.setPaidAt(toLocalDateTime(stripeInvoice.getStatusTransitions().getPaidAt()));
        } else {
            payment.setPaidAt(LocalDateTime.now());
        }

        if (stripeInvoice.getSubscription() != null) {
            subscriptionRepository.findByPaymentProviderSubscriptionId(stripeInvoice.getSubscription())
                    .ifPresent(sub -> payment.setSubscriptionId(sub.getId()));
        }

        paymentRepository.save(payment);

        if (stripeInvoice.getMetadata() != null && stripeInvoice.getMetadata().containsKey("invoice_id")) {
            Long invoiceId = parseLongSafe(stripeInvoice.getMetadata().get("invoice_id"));
            if (invoiceId != null) {
                invoiceRepository.findById(invoiceId).ifPresent(invoice -> {
                    invoice.setStatus(Invoice.InvoiceStatus.PAID);
                    invoice.setPaidAt(LocalDateTime.now());
                    invoice.setPaymentId(payment.getId());
                    invoice.setPaymentProvider(PROVIDER);
                    invoice.setPaymentProviderInvoiceId(stripeInvoice.getId());
                    invoiceRepository.save(invoice);
                });
            }
        }
    }

    private void handleInvoicePaymentFailed(Event event) {
        com.stripe.model.Invoice stripeInvoice =
                deserializeStripeObject(event, com.stripe.model.Invoice.class);
        if (stripeInvoice == null) {
            return;
        }

        if (stripeInvoice.getSubscription() != null) {
            subscriptionRepository.findByPaymentProviderSubscriptionId(stripeInvoice.getSubscription())
                    .ifPresent(subscription -> {
                        subscription.setStatus(Subscription.SubscriptionStatus.PAST_DUE);
                        subscriptionRepository.save(subscription);
                    });
        }

        String customerId = stripeInvoice.getCustomer();
        Organization organization = organizationRepository.findByStripeCustomerId(customerId).orElse(null);
        if (organization != null) {
            fulfillmentService.recordFailedOrCanceledPayment(
                    FailedPaymentCommand.builder()
                            .provider(PROVIDER)
                            .eventId(event.getId())
                            .eventType(event.getType())
                            .providerPaymentId(stripeInvoice.getId())
                            .paymentIntentId(stripeInvoice.getPaymentIntent())
                            .organizationId(organization.getId())
                            .amount(BigDecimal.valueOf(stripeInvoice.getAmountDue()).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP))
                            .currency(stripeInvoice.getCurrency() != null
                                    ? stripeInvoice.getCurrency().toUpperCase(Locale.ROOT) : "EUR")
                            .status(Payment.PaymentStatus.FAILED)
                            .description("Échec du paiement - " + stripeInvoice.getNumber())
                            .failureReason("Paiement échoué pour la facture " + stripeInvoice.getNumber())
                            .build()
            );
        }
    }

    /**
     * Gère payment_intent.succeeded uniquement pour les PaymentIntents hors Checkout TCI
     * (car les paiements issus de Stripe Checkout sont traités de façon idempotente dans checkout.session.completed).
     */
    private void handlePaymentIntentSucceeded(Event event) {
        PaymentIntent paymentIntent = deserializeStripeObject(event, PaymentIntent.class);
        if (paymentIntent == null) {
            return;
        }

        Map<String, String> metadata = paymentIntent.getMetadata();
        if (metadata != null && "tci_checkout".equals(metadata.get("checkout_origin"))) {
            log.debug("payment_intent.succeeded {} issu de TCI Checkout ignoré (géré par checkout.session.completed)",
                    paymentIntent.getId());
            return;
        }

        if (paymentRepository.findByPaymentProviderPaymentIntentId(paymentIntent.getId()).isPresent()) {
            log.debug("payment_intent.succeeded {} déjà enregistré", paymentIntent.getId());
            return;
        }

        Long organizationId = resolveOrganizationId(
                metadata != null ? metadata.get("organization_id") : null,
                paymentIntent.getCustomer());
        if (organizationId == null) {
            log.warn("Organisation introuvable pour payment_intent.succeeded: {}", paymentIntent.getId());
            return;
        }

        fulfillmentService.fulfillSuccessfulPayment(
                SuccessfulPaymentCommand.builder()
                        .provider(PROVIDER)
                        .eventId(event.getId())
                        .eventType(event.getType())
                        .providerPaymentId(paymentIntent.getId())
                        .paymentIntentId(paymentIntent.getId())
                        .organizationId(organizationId)
                        .pricingPlanId(metadata != null ? parseLongSafe(metadata.get("pricing_plan_id")) : null)
                        .billingPeriod(parseBillingPeriod(metadata != null ? metadata.get("billing_period") : null))
                        .invoiceId(metadata != null ? parseLongSafe(metadata.get("invoice_id")) : null)
                        .amount(BigDecimal.valueOf(paymentIntent.getAmount()).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP))
                        .currency(paymentIntent.getCurrency() != null
                                ? paymentIntent.getCurrency().toUpperCase(Locale.ROOT) : "EUR")
                        .paymentMethod(paymentIntent.getPaymentMethod() != null ? paymentIntent.getPaymentMethod() : "card")
                        .description(paymentIntent.getDescription() != null ? paymentIntent.getDescription() : "Paiement ponctuel")
                        .build()
        );
    }

    private void handlePaymentIntentFailed(Event event) {
        PaymentIntent paymentIntent = deserializeStripeObject(event, PaymentIntent.class);
        if (paymentIntent == null) {
            return;
        }

        Map<String, String> metadata = paymentIntent.getMetadata();
        Long organizationId = resolveOrganizationId(
                metadata != null ? metadata.get("organization_id") : null,
                paymentIntent.getCustomer());
        if (organizationId == null) {
            return;
        }

        fulfillmentService.recordFailedOrCanceledPayment(
                FailedPaymentCommand.builder()
                        .provider(PROVIDER)
                        .eventId(event.getId())
                        .eventType(event.getType())
                        .providerPaymentId(paymentIntent.getId())
                        .paymentIntentId(paymentIntent.getId())
                        .organizationId(organizationId)
                        .amount(BigDecimal.valueOf(paymentIntent.getAmount()).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP))
                        .currency(paymentIntent.getCurrency() != null
                                ? paymentIntent.getCurrency().toUpperCase(Locale.ROOT) : "EUR")
                        .status(Payment.PaymentStatus.FAILED)
                        .description("Échec du paiement")
                        .failureReason(paymentIntent.getLastPaymentError() != null
                                ? paymentIntent.getLastPaymentError().getMessage()
                                : "Paiement échoué")
                        .build()
        );
    }

    private <T extends StripeObject> T deserializeStripeObject(Event event, Class<T> targetClass) {
        EventDataObjectDeserializer deserializer = event.getDataObjectDeserializer();
        StripeObject obj = deserializer.getObject().orElse(null);
        if (obj == null) {
            try {
                obj = deserializer.deserializeUnsafe();
            } catch (EventDataObjectDeserializationException e) {
                log.warn("Impossible de désérialiser l'objet Stripe ({}): {}",
                        targetClass.getSimpleName(), e.getMessage());
                return null;
            }
        }
        return targetClass.isInstance(obj) ? targetClass.cast(obj) : null;
    }

    private Long resolveOrganizationId(String rawOrgId, String stripeCustomerId) {
        Long parsed = parseLongSafe(rawOrgId);
        if (parsed != null) {
            return parsed;
        }
        if (stripeCustomerId != null && !stripeCustomerId.isBlank()) {
            return organizationRepository.findByStripeCustomerId(stripeCustomerId)
                    .map(Organization::getId)
                    .orElse(null);
        }
        return null;
    }

    private BillingPeriod parseBillingPeriod(String raw) {
        if (raw == null || raw.isBlank()) {
            return BillingPeriod.MONTHLY;
        }
        try {
            return BillingPeriod.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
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

    private Subscription.SubscriptionStatus mapStripeSubscriptionStatus(String stripeStatus) {
        return switch (stripeStatus) {
            case "trialing" -> Subscription.SubscriptionStatus.TRIALING;
            case "active" -> Subscription.SubscriptionStatus.ACTIVE;
            case "past_due" -> Subscription.SubscriptionStatus.PAST_DUE;
            case "canceled", "unpaid" -> Subscription.SubscriptionStatus.CANCELED;
            case "incomplete" -> Subscription.SubscriptionStatus.INCOMPLETE;
            case "incomplete_expired" -> Subscription.SubscriptionStatus.INCOMPLETE_EXPIRED;
            case "paused" -> Subscription.SubscriptionStatus.PAUSED;
            default -> Subscription.SubscriptionStatus.UNPAID;
        };
    }

    private LocalDateTime toLocalDateTime(Long timestamp) {
        if (timestamp == null) {
            return null;
        }
        return LocalDateTime.ofInstant(Instant.ofEpochSecond(timestamp), ZoneId.systemDefault());
    }
}
