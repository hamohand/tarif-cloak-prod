package com.muhend.backend.payment.service;

import com.muhend.backend.invoice.model.Invoice;
import com.muhend.backend.invoice.service.InvoiceService;
import com.muhend.backend.organization.model.BillingPeriod;
import com.muhend.backend.organization.service.OrganizationService;
import com.muhend.backend.payment.config.ChargilyConfig;
import com.muhend.backend.payment.dto.CheckoutSessionResponse;
import com.muhend.backend.payment.dto.CreateCheckoutSessionRequest;
import com.muhend.backend.pricing.service.PricingPlanService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.Map;

/**
 * Service pour créer des sessions de paiement via Chargily Pay v2.
 * Supporte CIB (SATIM) et EDAHABIA (Algérie Poste) — devise DZD uniquement.
 *
 * Paiements ponctuels pour 1 mois (MONTHLY) ou 1 an (ANNUAL), sans reconduction automatique.
 */
@Service
@Slf4j
public class ChargilyService {

    private static final String DEFAULT_SUCCESS_PATH = "/payment/success?provider=chargily";
    private static final String DEFAULT_CANCEL_PATH = "/payment/cancel?provider=chargily";

    private final ChargilyConfig config;
    private final PricingPlanService pricingPlanService;
    private final OrganizationService organizationService;
    private final InvoiceService invoiceService;
    private final RestTemplate restTemplate;

    @Value("${app.base-url:https://tarif.enclume-numerique.com}")
    private String baseUrl = "https://tarif.enclume-numerique.com";

    @Autowired
    public ChargilyService(
            ChargilyConfig config,
            PricingPlanService pricingPlanService,
            OrganizationService organizationService,
            InvoiceService invoiceService) {
        this(config, pricingPlanService, organizationService, invoiceService, createDefaultRestTemplate());
    }

    ChargilyService(
            ChargilyConfig config,
            PricingPlanService pricingPlanService,
            OrganizationService organizationService,
            InvoiceService invoiceService,
            RestTemplate restTemplate) {
        this.config = config;
        this.pricingPlanService = pricingPlanService;
        this.organizationService = organizationService;
        this.invoiceService = invoiceService;
        this.restTemplate = restTemplate;

        if (config.isConfigured()) {
            log.info("Chargily Pay initialisé avec succès");
        } else {
            log.warn("Chargily Pay n'est pas configuré. La clé API est manquante.");
        }
    }

    private static RestTemplate createDefaultRestTemplate() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(10_000);
        factory.setReadTimeout(20_000);
        return new RestTemplate(factory);
    }

    /**
     * Crée un checkout Chargily pour souscrire ou renouveler un plan tarifaire (1 mois ou 1 an).
     */
    public CheckoutSessionResponse createCheckoutSession(
            Long organizationId,
            CreateCheckoutSessionRequest request) {

        if (!config.isConfigured()) {
            throw new IllegalStateException("Chargily Pay n'est pas configuré. Veuillez configurer la clé API.");
        }

        var plan = pricingPlanService.getPricingPlanById(request.getPricingPlanId());
        var org = organizationService.getOrganizationById(organizationId);

        if (plan.getCurrency() != null && !"DZD".equalsIgnoreCase(plan.getCurrency())) {
            throw new IllegalArgumentException("Chargily Pay accepte uniquement les plans en DZD.");
        }

        BillingPeriod effectivePeriod = request.getBillingPeriod() != null
                ? request.getBillingPeriod()
                : BillingPeriod.MONTHLY;
        BigDecimal selectedPrice = effectivePeriod == BillingPeriod.ANNUAL
                ? plan.getPricePerYear()
                : plan.getPricePerMonth();

        if (selectedPrice == null || selectedPrice.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException(effectivePeriod == BillingPeriod.ANNUAL
                    ? "Ce plan n'a pas de tarif annuel valide."
                    : "Ce plan n'a pas de tarif mensuel valide.");
        }

        long amount = selectedPrice.setScale(0, RoundingMode.HALF_UP).longValueExact();

        String successUrl = PaymentRedirectUrlResolver.resolveRedirectUrl(
                request.getSuccessUrl(), baseUrl, DEFAULT_SUCCESS_PATH);
        String failureUrl = PaymentRedirectUrlResolver.resolveRedirectUrl(
                request.getCancelUrl(), baseUrl, DEFAULT_CANCEL_PATH);

        Map<String, Object> metadata = new HashMap<>();
        metadata.put("organization_id", organizationId.toString());
        metadata.put("pricing_plan_id", request.getPricingPlanId().toString());
        metadata.put("billing_period", effectivePeriod.name());
        if (request.getInvoiceId() != null) {
            metadata.put("invoice_id", request.getInvoiceId().toString());
        }

        Map<String, Object> body = new HashMap<>();
        body.put("amount", amount);
        body.put("currency", config.getCurrency());
        body.put("success_url", successUrl);
        body.put("failure_url", failureUrl);
        body.put("locale", "fr");
        body.put("description", "Abonnement " + plan.getName() + " (" + effectivePeriod.getFrenchLabel() + ") — " + org.getName());
        body.put("metadata", metadata);

        log.info("Création checkout Chargily: organizationId={}, planId={}, period={}, amount={} DZD",
                organizationId, request.getPricingPlanId(), effectivePeriod, amount);

        return doCreateCheckout(body);
    }

    /**
     * Crée un checkout Chargily pour payer une facture existante.
     */
    public CheckoutSessionResponse createInvoiceCheckoutSession(
            Long organizationId,
            Long invoiceId,
            String successUrl,
            String cancelUrl) {

        if (!config.isConfigured()) {
            throw new IllegalStateException("Chargily Pay n'est pas configuré. Veuillez configurer la clé API.");
        }

        var invoice = invoiceService.getInvoiceById(invoiceId);

        if (!invoice.getOrganizationId().equals(organizationId)) {
            throw new IllegalArgumentException("La facture n'appartient pas à cette organisation");
        }
        if (invoice.getStatus() == Invoice.InvoiceStatus.PAID) {
            throw new IllegalStateException("Cette facture est déjà payée");
        }
        if (invoice.getTotalAmount() == null || invoice.getTotalAmount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Le montant de la facture doit être positif pour un paiement en ligne.");
        }

        long amount = invoice.getTotalAmount().setScale(0, RoundingMode.HALF_UP).longValueExact();

        String resolvedSuccessUrl = PaymentRedirectUrlResolver.resolveRedirectUrl(
                successUrl, baseUrl, DEFAULT_SUCCESS_PATH + "&invoice_id=" + invoiceId);
        String resolvedFailureUrl = PaymentRedirectUrlResolver.resolveRedirectUrl(
                cancelUrl, baseUrl, DEFAULT_CANCEL_PATH + "&invoice_id=" + invoiceId);

        Map<String, Object> metadata = new HashMap<>();
        metadata.put("organization_id", organizationId.toString());
        metadata.put("invoice_id", invoiceId.toString());

        Map<String, Object> body = new HashMap<>();
        body.put("amount", amount);
        body.put("currency", config.getCurrency());
        body.put("success_url", resolvedSuccessUrl);
        body.put("failure_url", resolvedFailureUrl);
        body.put("locale", "fr");
        body.put("description", "Facture " + invoice.getInvoiceNumber());
        body.put("metadata", metadata);

        log.info("Création checkout Chargily pour facture: organizationId={}, invoiceId={}, amount={} DZD",
                organizationId, invoiceId, amount);

        return doCreateCheckout(body);
    }

    /**
     * Envoie la requête de création de checkout à l'API Chargily.
     */
    private CheckoutSessionResponse doCreateCheckout(Map<String, Object> body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(config.getSecretKey());
        headers.setContentType(MediaType.APPLICATION_JSON);

        HttpEntity<Map<String, Object>> entity = new HttpEntity<>(body, headers);

        ResponseEntity<Map<String, Object>> response = restTemplate.exchange(
                config.getApiUrl() + "/checkouts",
                HttpMethod.POST,
                entity,
                new org.springframework.core.ParameterizedTypeReference<Map<String, Object>>() {});

        if (response.getBody() == null) {
            throw new IllegalStateException("Réponse vide de l'API Chargily");
        }

        String checkoutId  = (String) response.getBody().get("id");
        String checkoutUrl = (String) response.getBody().get("checkout_url");

        log.info("Checkout Chargily créé: id={}", checkoutId);

        // publishableKey = null (non applicable pour Chargily)
        return new CheckoutSessionResponse(checkoutId, checkoutUrl, null);
    }
}
