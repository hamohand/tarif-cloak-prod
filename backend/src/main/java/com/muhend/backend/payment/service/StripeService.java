package com.muhend.backend.payment.service;

import com.muhend.backend.invoice.dto.InvoiceDto;
import com.muhend.backend.invoice.service.InvoiceService;
import com.muhend.backend.organization.model.BillingPeriod;
import com.muhend.backend.organization.model.Organization;
import com.muhend.backend.organization.repository.OrganizationRepository;
import com.muhend.backend.organization.service.OrganizationService;
import com.muhend.backend.payment.config.StripeConfig;
import com.muhend.backend.payment.dto.CheckoutSessionResponse;
import com.muhend.backend.payment.dto.CreateCheckoutSessionRequest;
import com.muhend.backend.payment.repository.SubscriptionRepository;
import com.muhend.backend.pricing.dto.PricingPlanDto;
import com.muhend.backend.pricing.service.PricingPlanService;
import com.stripe.Stripe;
import com.stripe.exception.StripeException;
import com.stripe.model.Customer;
import com.stripe.model.checkout.Session;
import com.stripe.param.CustomerCreateParams;
import com.stripe.param.checkout.SessionCreateParams;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;

/**
 * Service pour gérer les interactions avec Stripe.
 * Fonctionne en paiement ponctuel (Mode.PAYMENT) pour 1 mois ou 1 an, sans reconduction automatique.
 */
@Service
@Slf4j
public class StripeService {

    private static final String DEFAULT_SUCCESS_PATH = "/payment/success?provider=stripe&session_id={CHECKOUT_SESSION_ID}";
    private static final String DEFAULT_CANCEL_PATH = "/payment/cancel?provider=stripe";

    private final StripeConfig stripeConfig;
    private final PricingPlanService pricingPlanService;
    private final OrganizationService organizationService;
    private final OrganizationRepository organizationRepository;
    private final SubscriptionRepository subscriptionRepository;
    private final InvoiceService invoiceService;

    @Value("${app.base-url:https://tarif.enclume-numerique.com}")
    private String baseUrl = "https://tarif.enclume-numerique.com";

    public StripeService(
            StripeConfig stripeConfig,
            PricingPlanService pricingPlanService,
            OrganizationService organizationService,
            OrganizationRepository organizationRepository,
            SubscriptionRepository subscriptionRepository,
            InvoiceService invoiceService) {
        this.stripeConfig = stripeConfig;
        this.pricingPlanService = pricingPlanService;
        this.organizationService = organizationService;
        this.organizationRepository = organizationRepository;
        this.subscriptionRepository = subscriptionRepository;
        this.invoiceService = invoiceService;

        // Initialiser Stripe avec la clé secrète
        if (stripeConfig.isConfigured()) {
            Stripe.apiKey = stripeConfig.getSecretKey();
            log.info("Stripe initialisé avec succès");
        } else {
            log.warn("Stripe n'est pas configuré. Les clés API sont manquantes.");
        }
    }

    /**
     * Crée une session de checkout Stripe ponctuelle (1 mois ou 1 an) pour un plan tarifaire.
     */
    public CheckoutSessionResponse createCheckoutSession(
            Long organizationId,
            CreateCheckoutSessionRequest request) throws StripeException {

        if (!stripeConfig.isConfigured()) {
            throw new IllegalStateException("Stripe n'est pas configuré. Veuillez configurer les clés API.");
        }

        PricingPlanDto pricingPlan = pricingPlanService.getPricingPlanById(request.getPricingPlanId());
        var organization = organizationService.getOrganizationById(organizationId);
        String customerId = getOrCreateStripeCustomer(organizationId, organization.getEmail(), organization.getName());

        SessionCreateParams params = buildCheckoutSessionParams(organizationId, customerId, pricingPlan, request);
        Session session = Session.create(params);

        log.info("Session de checkout Stripe créée: sessionId={}, organizationId={}, pricingPlanId={}, period={}",
                session.getId(), organizationId, request.getPricingPlanId(),
                request.getBillingPeriod() != null ? request.getBillingPeriod() : BillingPeriod.MONTHLY);

        return new CheckoutSessionResponse(
                session.getId(),
                session.getUrl(),
                stripeConfig.getPublishableKey()
        );
    }

    /**
     * Construit les paramètres Stripe Checkout en Mode.PAYMENT pour un plan (1 mois ou 1 an).
     */
    SessionCreateParams buildCheckoutSessionParams(
            Long organizationId,
            String customerId,
            PricingPlanDto pricingPlan,
            CreateCheckoutSessionRequest request) {

        BillingPeriod effectivePeriod = request.getBillingPeriod() != null
                ? request.getBillingPeriod()
                : BillingPeriod.MONTHLY;
        BigDecimal selectedPrice = effectivePeriod == BillingPeriod.ANNUAL
                ? pricingPlan.getPricePerYear()
                : pricingPlan.getPricePerMonth();

        if (selectedPrice == null || selectedPrice.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException(effectivePeriod == BillingPeriod.ANNUAL
                    ? "Ce plan n'a pas de tarif annuel valide pour le paiement en ligne."
                    : "Ce plan n'a pas de tarif mensuel valide pour le paiement en ligne.");
        }

        String planCurrency = pricingPlan.getCurrency() != null && !pricingPlan.getCurrency().isBlank()
                ? pricingPlan.getCurrency().trim().toLowerCase(Locale.ROOT)
                : stripeConfig.getCurrency().toLowerCase(Locale.ROOT);
        if ("dzd".equalsIgnoreCase(planCurrency)) {
            throw new IllegalArgumentException("Les plans en DZD relèvent du paiement local Chargily / virement.");
        }

        long amountInCents = selectedPrice.multiply(BigDecimal.valueOf(100))
                .setScale(0, RoundingMode.HALF_UP)
                .longValueExact();

        String successUrl = PaymentRedirectUrlResolver.resolveRedirectUrl(
                request.getSuccessUrl(), baseUrl, DEFAULT_SUCCESS_PATH);
        String cancelUrl = PaymentRedirectUrlResolver.resolveRedirectUrl(
                request.getCancelUrl(), baseUrl, DEFAULT_CANCEL_PATH);

        SessionCreateParams.Builder sessionParamsBuilder = SessionCreateParams.builder()
                .setMode(SessionCreateParams.Mode.PAYMENT)
                .setCustomer(customerId)
                .setSuccessUrl(successUrl)
                .setCancelUrl(cancelUrl);

        SessionCreateParams.PaymentIntentData.Builder piBuilder = SessionCreateParams.PaymentIntentData.builder()
                .putMetadata("checkout_origin", "tci_checkout")
                .putMetadata("organization_id", organizationId.toString())
                .putMetadata("pricing_plan_id", pricingPlan.getId().toString())
                .putMetadata("billing_period", effectivePeriod.name());

        sessionParamsBuilder.putMetadata("checkout_origin", "tci_checkout");
        sessionParamsBuilder.putMetadata("organization_id", organizationId.toString());
        sessionParamsBuilder.putMetadata("pricing_plan_id", pricingPlan.getId().toString());
        sessionParamsBuilder.putMetadata("billing_period", effectivePeriod.name());

        if (request.getInvoiceId() != null) {
            sessionParamsBuilder.putMetadata("invoice_id", request.getInvoiceId().toString());
            piBuilder.putMetadata("invoice_id", request.getInvoiceId().toString());
        }

        sessionParamsBuilder.setPaymentIntentData(piBuilder.build());

        String productName = pricingPlan.getName() + " (" + effectivePeriod.getFrenchLabel() + ")";
        SessionCreateParams.LineItem.PriceData.ProductData.Builder productBuilder =
                SessionCreateParams.LineItem.PriceData.ProductData.builder()
                        .setName(productName);
        if (pricingPlan.getDescription() != null && !pricingPlan.getDescription().isBlank()) {
            productBuilder.setDescription(pricingPlan.getDescription());
        }

        SessionCreateParams.LineItem.PriceData priceData = SessionCreateParams.LineItem.PriceData.builder()
                .setCurrency(planCurrency)
                .setUnitAmount(amountInCents)
                .setProductData(productBuilder.build())
                .build();

        SessionCreateParams.LineItem lineItem = SessionCreateParams.LineItem.builder()
                .setPriceData(priceData)
                .setQuantity(1L)
                .build();

        sessionParamsBuilder.addLineItem(lineItem);
        return sessionParamsBuilder.build();
    }

    /**
     * Crée une session de checkout pour payer une facture (paiement ponctuel).
     */
    public CheckoutSessionResponse createInvoiceCheckoutSession(
            Long organizationId,
            Long invoiceId,
            String successUrl,
            String cancelUrl) throws StripeException {

        if (!stripeConfig.isConfigured()) {
            throw new IllegalStateException("Stripe n'est pas configuré. Veuillez configurer les clés API.");
        }

        var organization = organizationService.getOrganizationById(organizationId);
        InvoiceDto invoice = invoiceService.getInvoiceById(invoiceId);

        if (!invoice.getOrganizationId().equals(organizationId)) {
            throw new IllegalArgumentException("La facture n'appartient pas à cette organisation");
        }
        if (invoice.getStatus() == com.muhend.backend.invoice.model.Invoice.InvoiceStatus.PAID) {
            throw new IllegalStateException("Cette facture est déjà payée");
        }
        if (invoice.getTotalAmount() == null || invoice.getTotalAmount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Le montant de la facture doit être positif pour un paiement en ligne.");
        }

        String customerId = getOrCreateStripeCustomer(organizationId, organization.getEmail(), organization.getName());
        SessionCreateParams params = buildInvoiceCheckoutSessionParams(organizationId, customerId, invoice, successUrl, cancelUrl);
        Session session = Session.create(params);

        log.info("Session de checkout Stripe créée pour facture: sessionId={}, organizationId={}, invoiceId={}, amount={}",
                session.getId(), organizationId, invoiceId, invoice.getTotalAmount());

        return new CheckoutSessionResponse(
                session.getId(),
                session.getUrl(),
                stripeConfig.getPublishableKey()
        );
    }

    SessionCreateParams buildInvoiceCheckoutSessionParams(
            Long organizationId,
            String customerId,
            InvoiceDto invoice,
            String successUrl,
            String cancelUrl) {

        long amountInCents = invoice.getTotalAmount().multiply(BigDecimal.valueOf(100))
                .setScale(0, RoundingMode.HALF_UP)
                .longValueExact();

        String resolvedSuccessUrl = PaymentRedirectUrlResolver.resolveRedirectUrl(
                successUrl, baseUrl, DEFAULT_SUCCESS_PATH + "&invoice_id=" + invoice.getId());
        String resolvedCancelUrl = PaymentRedirectUrlResolver.resolveRedirectUrl(
                cancelUrl, baseUrl, DEFAULT_CANCEL_PATH + "&invoice_id=" + invoice.getId());

        return SessionCreateParams.builder()
                .setMode(SessionCreateParams.Mode.PAYMENT)
                .setCustomer(customerId)
                .setSuccessUrl(resolvedSuccessUrl)
                .setCancelUrl(resolvedCancelUrl)
                .putMetadata("checkout_origin", "tci_checkout")
                .putMetadata("organization_id", organizationId.toString())
                .putMetadata("invoice_id", invoice.getId().toString())
                .setPaymentIntentData(
                        SessionCreateParams.PaymentIntentData.builder()
                                .putMetadata("checkout_origin", "tci_checkout")
                                .putMetadata("organization_id", organizationId.toString())
                                .putMetadata("invoice_id", invoice.getId().toString())
                                .build()
                )
                .addLineItem(
                        SessionCreateParams.LineItem.builder()
                                .setPriceData(
                                        SessionCreateParams.LineItem.PriceData.builder()
                                                .setCurrency(stripeConfig.getCurrency().toLowerCase(Locale.ROOT))
                                                .setUnitAmount(amountInCents)
                                                .setProductData(
                                                        SessionCreateParams.LineItem.PriceData.ProductData.builder()
                                                                .setName("Facture " + invoice.getInvoiceNumber())
                                                                .setDescription("Paiement de la facture " + invoice.getInvoiceNumber()
                                                                        + " pour la période du " + invoice.getPeriodStart()
                                                                        + " au " + invoice.getPeriodEnd())
                                                                .build()
                                                )
                                                .build()
                                )
                                .setQuantity(1L)
                                .build()
                )
                .build();
    }

    /**
     * Récupère ou crée un client Stripe pour une organisation.
     */
    private String getOrCreateStripeCustomer(Long organizationId, String email, String name) throws StripeException {
        Organization organization = organizationRepository.findById(organizationId)
                .orElseThrow(() -> new IllegalArgumentException("Organisation introuvable: " + organizationId));

        if (organization.getStripeCustomerId() != null && !organization.getStripeCustomerId().isEmpty()) {
            try {
                Customer existingCustomer = Customer.retrieve(organization.getStripeCustomerId());
                log.debug("Client Stripe existant réutilisé: customerId={}, organizationId={}",
                        existingCustomer.getId(), organizationId);
                return existingCustomer.getId();
            } catch (Exception e) {
                log.warn("Le client Stripe {} n'existe plus, création d'un nouveau client",
                        organization.getStripeCustomerId(), e);
            }
        }

        CustomerCreateParams params = CustomerCreateParams.builder()
                .setEmail(email)
                .setName(name)
                .putMetadata("organization_id", organizationId.toString())
                .build();

        Customer customer = Customer.create(params);
        log.info("Client Stripe créé: customerId={}, organizationId={}", customer.getId(), organizationId);

        organization.setStripeCustomerId(customer.getId());
        organizationRepository.save(organization);

        return customer.getId();
    }

    /**
     * Récupère une session de checkout par son ID.
     */
    public Session getCheckoutSession(String sessionId) throws StripeException {
        return Session.retrieve(sessionId);
    }

    /**
     * Annule un abonnement Stripe historique si existant.
     */
    public com.stripe.model.Subscription cancelSubscription(Long subscriptionId, boolean cancelAtPeriodEnd) throws StripeException {
        com.muhend.backend.payment.model.Subscription subscription =
                subscriptionRepository.findById(subscriptionId)
                        .orElseThrow(() -> new IllegalArgumentException("Abonnement introuvable: " + subscriptionId));

        if (subscription.getPaymentProviderSubscriptionId() == null) {
            throw new IllegalStateException("Cet abonnement n'a pas d'ID Stripe associé");
        }

        com.stripe.model.Subscription stripeSubscription =
                com.stripe.model.Subscription.retrieve(subscription.getPaymentProviderSubscriptionId());

        com.stripe.model.Subscription updatedSubscription;
        if (cancelAtPeriodEnd) {
            updatedSubscription = stripeSubscription.update(
                    com.stripe.param.SubscriptionUpdateParams.builder()
                            .setCancelAtPeriodEnd(true)
                            .build()
            );
            log.info("Abonnement Stripe programmé pour annulation à la fin de la période: subscriptionId={}",
                    subscription.getId());
        } else {
            updatedSubscription = stripeSubscription.cancel();
            log.info("Abonnement Stripe annulé immédiatement: subscriptionId={}", subscription.getId());
        }

        subscription.setStatus(mapStripeSubscriptionStatus(updatedSubscription.getStatus()));
        subscription.setCancelAtPeriodEnd(updatedSubscription.getCancelAtPeriodEnd() != null && updatedSubscription.getCancelAtPeriodEnd());
        if (updatedSubscription.getCanceledAt() != null) {
            subscription.setCanceledAt(toLocalDateTime(updatedSubscription.getCanceledAt()));
        }
        subscriptionRepository.save(subscription);

        return updatedSubscription;
    }

    private com.muhend.backend.payment.model.Subscription.SubscriptionStatus mapStripeSubscriptionStatus(String stripeStatus) {
        return switch (stripeStatus) {
            case "trialing" -> com.muhend.backend.payment.model.Subscription.SubscriptionStatus.TRIALING;
            case "active" -> com.muhend.backend.payment.model.Subscription.SubscriptionStatus.ACTIVE;
            case "past_due" -> com.muhend.backend.payment.model.Subscription.SubscriptionStatus.PAST_DUE;
            case "canceled", "unpaid" -> com.muhend.backend.payment.model.Subscription.SubscriptionStatus.CANCELED;
            case "incomplete" -> com.muhend.backend.payment.model.Subscription.SubscriptionStatus.INCOMPLETE;
            case "incomplete_expired" -> com.muhend.backend.payment.model.Subscription.SubscriptionStatus.INCOMPLETE_EXPIRED;
            case "paused" -> com.muhend.backend.payment.model.Subscription.SubscriptionStatus.PAUSED;
            default -> com.muhend.backend.payment.model.Subscription.SubscriptionStatus.UNPAID;
        };
    }

    private java.time.LocalDateTime toLocalDateTime(Long timestamp) {
        if (timestamp == null) {
            return null;
        }
        return java.time.LocalDateTime.ofInstant(
                java.time.Instant.ofEpochSecond(timestamp),
                java.time.ZoneId.systemDefault()
        );
    }
}
