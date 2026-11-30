package com.muhend.backend.payment.controller;

import com.muhend.backend.organization.dto.OrganizationDto;
import com.muhend.backend.organization.model.BillingPeriod;
import com.muhend.backend.organization.service.OrganizationService;
import com.muhend.backend.organization.service.PlanChangeService;
import com.muhend.backend.payment.config.BankTransferConfig;
import com.muhend.backend.payment.config.ChargilyConfig;
import com.muhend.backend.payment.config.StripeConfig;
import com.muhend.backend.payment.dto.CheckoutSessionResponse;
import com.muhend.backend.payment.dto.CreateCheckoutSessionRequest;
import com.muhend.backend.payment.dto.PayInvoiceRequest;
import com.muhend.backend.payment.dto.PaymentDto;
import com.muhend.backend.payment.model.Payment;
import com.muhend.backend.payment.service.ChargilyService;
import com.muhend.backend.payment.service.PaymentService;
import com.muhend.backend.payment.service.StripeService;
import com.muhend.backend.pricing.dto.PricingPlanDto;
import com.muhend.backend.pricing.service.PricingPlanService;
import com.stripe.exception.StripeException;
import com.stripe.model.checkout.Session;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Controller pour gérer les paiements avec routage dynamique Chargily (DZD) / Stripe (EUR).
 */
@RestController
@RequestMapping("/payments")
@Slf4j
@Tag(name = "Payments", description = "Gestion des paiements")
public class PaymentController {

    private final StripeService stripeService;
    private final ChargilyService chargilyService;
    private final PaymentService paymentService;
    private final OrganizationService organizationService;
    private final PricingPlanService pricingPlanService;
    private final StripeConfig stripeConfig;
    private final ChargilyConfig chargilyConfig;
    private final BankTransferConfig bankTransferConfig;
    private final PlanChangeService planChangeService;

    @Value("${payment.provider:stripe}")
    private String paymentProvider = "stripe";

    @Autowired
    public PaymentController(
            StripeService stripeService,
            ChargilyService chargilyService,
            PaymentService paymentService,
            OrganizationService organizationService,
            PricingPlanService pricingPlanService,
            StripeConfig stripeConfig,
            ChargilyConfig chargilyConfig,
            BankTransferConfig bankTransferConfig,
            PlanChangeService planChangeService) {
        this.stripeService = stripeService;
        this.chargilyService = chargilyService;
        this.paymentService = paymentService;
        this.organizationService = organizationService;
        this.pricingPlanService = pricingPlanService;
        this.stripeConfig = stripeConfig;
        this.chargilyConfig = chargilyConfig;
        this.bankTransferConfig = bankTransferConfig;
        this.planChangeService = planChangeService;
    }

    public PaymentController(
            StripeService stripeService,
            ChargilyService chargilyService,
            PaymentService paymentService,
            OrganizationService organizationService,
            PricingPlanService pricingPlanService,
            StripeConfig stripeConfig,
            ChargilyConfig chargilyConfig,
            BankTransferConfig bankTransferConfig) {
        this(stripeService, chargilyService, paymentService, organizationService,
                pricingPlanService, stripeConfig, chargilyConfig, bankTransferConfig, null);
    }

    public PaymentController(
            StripeService stripeService,
            ChargilyService chargilyService,
            PaymentService paymentService,
            OrganizationService organizationService,
            PricingPlanService pricingPlanService,
            StripeConfig stripeConfig,
            ChargilyConfig chargilyConfig) {
        this(stripeService, chargilyService, paymentService, organizationService,
                pricingPlanService, stripeConfig, chargilyConfig, new BankTransferConfig(), null);
    }

    @GetMapping("/providers-status")
    @Operation(
            summary = "Statut des passerelles de paiement",
            description = "Indique quelles passerelles de paiement en ligne (Chargily DZD, Stripe EUR) sont configurées."
    )
    public ResponseEntity<Map<String, Boolean>> getProvidersStatus() {
        return ResponseEntity.ok(Map.of(
                "chargilyConfigured", chargilyConfig.isConfigured(),
                "stripeConfigured", stripeConfig.isConfigured()
        ));
    }

    @GetMapping("/wire-transfer-info")
    @Operation(
            summary = "Coordonnées bancaires virement (optionnel)",
            description = "Retourne les coordonnées bancaires DZ / UE si configurées via .env (sinon configured=false)."
    )
    public ResponseEntity<Map<String, Object>> getWireTransferInfo() {
        return ResponseEntity.ok(bankTransferConfig != null
                ? bankTransferConfig.toPublicMap()
                : new BankTransferConfig().toPublicMap());
    }

    private boolean isProviderConfigured(String provider) {
        return "chargily".equals(provider) ? chargilyConfig.isConfigured() : stripeConfig.isConfigured();
    }

    /**
     * Détermine la passerelle à utiliser selon la devise/marché du plan ou de l'organisation.
     */
    public String resolvePaymentProvider(Long organizationId, Long pricingPlanId, Long invoiceId) {
        if (pricingPlanId != null) {
            PricingPlanDto plan = pricingPlanService.getPricingPlanById(pricingPlanId);
            if ("DZD".equalsIgnoreCase(plan.getCurrency()) || "DZ".equalsIgnoreCase(plan.getMarketVersion())) {
                return "chargily";
            }
            if ("EUR".equalsIgnoreCase(plan.getCurrency()) || "DEFAULT".equalsIgnoreCase(plan.getMarketVersion())) {
                return "stripe";
            }
        }
        if (organizationId != null) {
            OrganizationDto org = organizationService.getOrganizationById(organizationId);
            if (org != null) {
                if ("DZ".equalsIgnoreCase(org.getMarketVersion()) || "DZ".equalsIgnoreCase(org.getCountry())) {
                    return "chargily";
                }
                if (org.getMarketVersion() != null && !org.getMarketVersion().isBlank()) {
                    return "stripe";
                }
            }
        }
        return paymentProvider != null ? paymentProvider : "stripe";
    }

    private String getCurrentUserId() {
        try {
            Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
            if (authentication != null && authentication.getPrincipal() instanceof Jwt jwt) {
                return jwt.getClaimAsString("sub");
            }
        } catch (Exception e) {
            log.error("Erreur lors de la récupération de l'ID utilisateur", e);
        }
        return null;
    }

    /**
     * Crée une session de checkout pour un plan tarifaire (Stripe ou Chargily selon la devise/marché).
     */
    @PostMapping("/checkout")
    @PreAuthorize("hasRole('ORGANIZATION')")
    @Operation(
            summary = "Créer une session de checkout",
            description = "Crée une session de checkout pour souscrire à un plan tarifaire 1 mois ou 1 an (Stripe ou Chargily).",
            security = @SecurityRequirement(name = "bearerAuth")
    )
    public ResponseEntity<CheckoutSessionResponse> createCheckoutSession(
            @Valid @RequestBody CreateCheckoutSessionRequest request) {
        try {
            String userId = getCurrentUserId();
            if (userId == null) {
                return ResponseEntity.badRequest().build();
            }

            Long organizationId = organizationService.getOrganizationIdByUserId(userId);
            if (organizationId == null) {
                return ResponseEntity.badRequest().build();
            }

            String resolvedProvider = resolvePaymentProvider(organizationId, request.getPricingPlanId(), request.getInvoiceId());
            log.info("Routage checkout: organizationId={}, planId={}, period={}, provider={}",
                    organizationId, request.getPricingPlanId(), request.getBillingPeriod(), resolvedProvider);

            if (!isProviderConfigured(resolvedProvider)) {
                BillingPeriod period = request.getBillingPeriod() != null
                        ? request.getBillingPeriod()
                        : BillingPeriod.MONTHLY;
                String msg = "stripe".equals(resolvedProvider)
                        ? "Règlement par virement bancaire (€) — envoyez la demande pré-remplie pour activer votre forfait."
                        : "Règlement par virement bancaire (DA) — envoyez la demande pré-remplie pour activer votre forfait.";
                return ResponseEntity.ok(new CheckoutSessionResponse(
                        "manual_transfer_plan_" + request.getPricingPlanId(),
                        "/organization/quote-requests?mode=virement&planId=" + request.getPricingPlanId()
                                + "&period=" + period.name(),
                        null,
                        true,
                        msg
                ));
            }

            CheckoutSessionResponse response = "chargily".equals(resolvedProvider)
                    ? chargilyService.createCheckoutSession(organizationId, request)
                    : stripeService.createCheckoutSession(organizationId, request);
            return ResponseEntity.ok(response);

        } catch (StripeException e) {
            log.error("Erreur Stripe lors de la création du checkout", e);
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Erreur lors de l'initialisation du paiement Stripe", e);
        } catch (IllegalArgumentException e) {
            log.error("Erreur de validation lors de la création du checkout: {}", e.getMessage());
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        } catch (IllegalStateException e) {
            log.error("Provider de paiement non configuré: {}", e.getMessage());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage(), e);
        }
    }

    /**
     * Récupère tous les paiements de l'organisation de l'utilisateur connecté.
     */
    @GetMapping("/my-payments")
    @PreAuthorize("hasRole('ORGANIZATION')")
    @Operation(
            summary = "Récupérer mes paiements",
            description = "Retourne tous les paiements de l'organisation de l'utilisateur connecté.",
            security = @SecurityRequirement(name = "bearerAuth")
    )
    public ResponseEntity<List<PaymentDto>> getMyPayments() {
        String userId = getCurrentUserId();
        if (userId == null) {
            return ResponseEntity.badRequest().build();
        }

        Long organizationId = organizationService.getOrganizationIdByUserId(userId);
        if (organizationId == null) {
            return ResponseEntity.ok(List.of());
        }

        List<PaymentDto> payments = paymentService.getPaymentsByOrganization(organizationId);
        return ResponseEntity.ok(payments);
    }

    /**
     * Récupère un paiement par son ID (pour l'utilisateur connecté).
     */
    @GetMapping("/my-payments/{id}")
    @PreAuthorize("hasRole('ORGANIZATION')")
    @Operation(
            summary = "Récupérer un de mes paiements",
            description = "Retourne un paiement spécifique de l'organisation de l'utilisateur connecté.",
            security = @SecurityRequirement(name = "bearerAuth")
    )
    public ResponseEntity<PaymentDto> getMyPayment(@PathVariable Long id) {
        String userId = getCurrentUserId();
        if (userId == null) {
            return ResponseEntity.badRequest().build();
        }

        Long organizationId = organizationService.getOrganizationIdByUserId(userId);
        if (organizationId == null) {
            return ResponseEntity.notFound().build();
        }

        PaymentDto payment = paymentService.getPaymentById(id);
        if (!payment.getOrganizationId().equals(organizationId)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }

        return ResponseEntity.ok(payment);
    }

    /**
     * Retourne l'état consolidé du dernier paiement et de l'abonnement actif de l'organisation
     * pour la page de retour /payment/success (Chargily et Stripe).
     */
    @GetMapping("/confirmation-status")
    @PreAuthorize("hasRole('ORGANIZATION')")
    @Operation(
            summary = "État de confirmation après paiement",
            description = "Vérifie si le paiement et l'activation du forfait ont bien été enregistrés pour l'organisation.",
            security = @SecurityRequirement(name = "bearerAuth")
    )
    public ResponseEntity<Map<String, Object>> getConfirmationStatus(
            @RequestParam(value = "sessionId", required = false) String sessionId) {
        String userId = getCurrentUserId();
        if (userId == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        Long organizationId = organizationService.getOrganizationIdByUserId(userId);
        if (organizationId == null) {
            return ResponseEntity.notFound().build();
        }

        OrganizationDto org = organizationService.getOrganizationById(organizationId);
        List<PaymentDto> orgPayments = paymentService.getPaymentsByOrganization(organizationId);

        PaymentDto matchedPayment = null;
        if (sessionId != null && !sessionId.isBlank()) {
            matchedPayment = orgPayments.stream()
                    .filter(p -> sessionId.equals(p.getPaymentProviderPaymentId()))
                    .findFirst()
                    .orElse(null);
        }
        if (matchedPayment == null && !orgPayments.isEmpty()) {
            LocalDateTime cutoff = LocalDateTime.now().minusMinutes(15);
            matchedPayment = orgPayments.stream()
                    .filter(p -> p.getStatus() == Payment.PaymentStatus.SUCCEEDED)
                    .filter(p -> p.getPaidAt() != null && p.getPaidAt().isAfter(cutoff))
                    .findFirst()
                    .orElse(orgPayments.stream()
                            .filter(p -> p.getStatus() == Payment.PaymentStatus.SUCCEEDED)
                            .findFirst()
                            .orElse(null));
        }

        boolean paymentConfirmed;
        if (sessionId != null && !sessionId.isBlank()) {
            paymentConfirmed = matchedPayment != null
                    && sessionId.equals(matchedPayment.getPaymentProviderPaymentId())
                    && matchedPayment.getStatus() == Payment.PaymentStatus.SUCCEEDED;
        } else {
            LocalDateTime cutoff = LocalDateTime.now().minusMinutes(15);
            boolean recentPayment = matchedPayment != null
                    && matchedPayment.getStatus() == Payment.PaymentStatus.SUCCEEDED
                    && matchedPayment.getPaidAt() != null
                    && matchedPayment.getPaidAt().isAfter(cutoff);
            boolean activePaidPlan = Boolean.TRUE.equals(org.getIsPaidPlan())
                    && org.getSubscriptionEndDate() != null
                    && !org.getSubscriptionEndDate().isBefore(java.time.LocalDate.now());
            paymentConfirmed = recentPayment || activePaidPlan;
        }

        boolean canMakeRequests = planChangeService != null
                && planChangeService.canOrganizationMakeRequests(organizationId);

        Map<String, Object> body = new HashMap<>();
        body.put("organizationId", org.getId());
        body.put("organizationName", org.getName());
        body.put("pricingPlanId", org.getPricingPlanId());
        body.put("pricingPlanName", org.getPricingPlanName());
        body.put("billingPeriod", org.getBillingPeriod() != null ? org.getBillingPeriod().name() : null);
        body.put("subscriptionStartDate", org.getSubscriptionStartDate());
        body.put("subscriptionEndDate", org.getSubscriptionEndDate());
        body.put("monthlyQuota", org.getMonthlyQuota());
        body.put("canMakeRequests", canMakeRequests);
        body.put("paymentConfirmed", paymentConfirmed);

        if (matchedPayment != null) {
            Map<String, Object> latest = new HashMap<>();
            latest.put("id", matchedPayment.getId());
            latest.put("provider", matchedPayment.getPaymentProvider());
            latest.put("amount", matchedPayment.getAmount());
            latest.put("currency", matchedPayment.getCurrency());
            latest.put("status", matchedPayment.getStatus() != null ? matchedPayment.getStatus().name() : null);
            latest.put("paidAt", matchedPayment.getPaidAt());
            latest.put("invoiceId", matchedPayment.getInvoiceId());
            latest.put("providerPaymentId", matchedPayment.getPaymentProviderPaymentId());
            body.put("latestPayment", latest);
        }

        return ResponseEntity.ok(body);
    }

    /**
     * Récupère le statut d'une session de checkout Stripe (vérifie l'appartenance à l'organisation).
     */
    @GetMapping("/checkout-session/{sessionId}")
    @PreAuthorize("hasRole('ORGANIZATION')")
    @Operation(
            summary = "Récupérer le statut d'une session de checkout",
            description = "Récupère les informations d'une session de checkout Stripe (non disponible pour Chargily).",
            security = @SecurityRequirement(name = "bearerAuth")
    )
    public ResponseEntity<Map<String, Object>> getCheckoutSessionStatus(@PathVariable String sessionId) {
        if (sessionId == null || !sessionId.startsWith("cs_")) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("error", "Session non gérée par Stripe (paiement Chargily ou identifiant invalide)"));
        }
        try {
            String userId = getCurrentUserId();
            Long organizationId = userId != null ? organizationService.getOrganizationIdByUserId(userId) : null;
            if (organizationId == null) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
            }

            Session session = stripeService.getCheckoutSession(sessionId);
            String sessionOrgId = session.getMetadata() != null ? session.getMetadata().get("organization_id") : null;
            if (sessionOrgId == null || !sessionOrgId.equals(organizationId.toString())) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
            }

            Map<String, Object> response = Map.of(
                    "id", session.getId(),
                    "status", session.getStatus(),
                    "paymentStatus", session.getPaymentStatus(),
                    "customerId", session.getCustomer() != null ? session.getCustomer() : "",
                    "subscriptionId", session.getSubscription() != null ? session.getSubscription() : ""
            );

            return ResponseEntity.ok(response);

        } catch (StripeException e) {
            log.error("Erreur lors de la récupération de la session de checkout", e);
            return ResponseEntity.internalServerError().build();
        }
    }

    /**
     * Crée une session de checkout pour payer une facture.
     */
    @PostMapping("/invoices/{invoiceId}/checkout")
    @PreAuthorize("hasRole('ORGANIZATION')")
    @Operation(
            summary = "Payer une facture",
            description = "Crée une session de checkout Stripe ou Chargily pour payer une facture spécifique.",
            security = @SecurityRequirement(name = "bearerAuth")
    )
    public ResponseEntity<CheckoutSessionResponse> payInvoice(
            @PathVariable Long invoiceId,
            @Valid @RequestBody(required = false) PayInvoiceRequest request) {
        try {
            String userId = getCurrentUserId();
            if (userId == null) {
                return ResponseEntity.badRequest().build();
            }

            Long organizationId = organizationService.getOrganizationIdByUserId(userId);
            if (organizationId == null) {
                return ResponseEntity.badRequest().build();
            }

            String successUrl = request != null && request.getSuccessUrl() != null
                    ? request.getSuccessUrl() : null;
            String cancelUrl = request != null && request.getCancelUrl() != null
                    ? request.getCancelUrl() : null;

            String resolvedProvider = resolvePaymentProvider(organizationId, null, invoiceId);
            if (!isProviderConfigured(resolvedProvider)) {
                String msg = "stripe".equals(resolvedProvider)
                        ? "Règlement par virement bancaire (€) — contactez-nous via le formulaire pré-rempli pour recevoir le RIB / IBAN."
                        : "Règlement par virement bancaire (DA) — contactez-nous via le formulaire pré-rempli pour recevoir nos coordonnées.";
                return ResponseEntity.ok(new CheckoutSessionResponse(
                        "manual_invoice_" + invoiceId,
                        "/organization/quote-requests?mode=invoice&invoiceId=" + invoiceId,
                        null,
                        true,
                        msg
                ));
            }
            CheckoutSessionResponse response = "chargily".equals(resolvedProvider)
                    ? chargilyService.createInvoiceCheckoutSession(organizationId, invoiceId, successUrl, cancelUrl)
                    : stripeService.createInvoiceCheckoutSession(organizationId, invoiceId, successUrl, cancelUrl);
            return ResponseEntity.ok(response);

        } catch (StripeException e) {
            log.error("Erreur Stripe lors du paiement de la facture", e);
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Erreur lors de l'initialisation du paiement Stripe", e);
        } catch (IllegalArgumentException e) {
            log.error("Erreur de validation lors du paiement de la facture: {}", e.getMessage());
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        } catch (IllegalStateException e) {
            log.error("Erreur d'état ou provider non configuré pour la facture: {}", e.getMessage());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage(), e);
        }
    }
}
