package com.muhend.backend.payment.service;

import com.muhend.backend.invoice.dto.InvoiceDto;
import com.muhend.backend.invoice.model.Invoice;
import com.muhend.backend.invoice.repository.InvoiceRepository;
import com.muhend.backend.invoice.service.InvoiceService;
import com.muhend.backend.organization.dto.OrganizationDto;
import com.muhend.backend.organization.model.BillingPeriod;
import com.muhend.backend.organization.model.Organization;
import com.muhend.backend.organization.repository.OrganizationRepository;
import com.muhend.backend.organization.service.PlanChangeService;
import com.muhend.backend.organization.service.QuotaService;
import com.muhend.backend.payment.model.Payment;
import com.muhend.backend.payment.model.ProcessedWebhookEvent;
import com.muhend.backend.payment.repository.PaymentRepository;
import com.muhend.backend.payment.repository.ProcessedWebhookEventRepository;
import com.muhend.backend.pricing.dto.PricingPlanDto;
import com.muhend.backend.pricing.service.PricingPlanService;
import lombok.Builder;
import lombok.RequiredArgsConstructor;
import lombok.Value;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;

/**
 * Service transactionnel unifiant l'enregistrement idempotent des paiements en ligne
 * (Chargily DZD & Stripe EUR), l'activation du forfait (1 mois ou 1 an)
 * et l'acquittement ou création de la facture locale associée.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class OnlinePaymentFulfillmentService {

    private final ProcessedWebhookEventRepository processedWebhookEventRepository;
    private final PaymentRepository paymentRepository;
    private final InvoiceRepository invoiceRepository;
    private final OrganizationRepository organizationRepository;
    private final PricingPlanService pricingPlanService;
    private final PlanChangeService planChangeService;
    private final QuotaService quotaService;
    private final InvoiceService invoiceService;

    @Value
    @Builder
    public static class SuccessfulPaymentCommand {
        String provider;
        String eventId;
        String eventType;
        String providerPaymentId;
        String paymentIntentId;
        Long organizationId;
        Long pricingPlanId;
        BillingPeriod billingPeriod;
        Long invoiceId;
        BigDecimal amount;
        String currency;
        String paymentMethod;
        String description;
        String receiptUrl;
    }

    @Value
    @Builder
    public static class FailedPaymentCommand {
        String provider;
        String eventId;
        String eventType;
        String providerPaymentId;
        String paymentIntentId;
        Long organizationId;
        BigDecimal amount;
        String currency;
        Payment.PaymentStatus status;
        String description;
        String failureReason;
    }

    /**
     * Traite un paiement réussi de façon atomique et idempotente.
     *
     * @return {@code true} si le paiement vient d'être appliqué, {@code false} s'il s'agissait d'un doublon.
     */
    @Transactional
    public boolean fulfillSuccessfulPayment(SuccessfulPaymentCommand cmd) {
        if (cmd.getOrganizationId() == null) {
            log.warn("Impossible d'appliquer un paiement sans organizationId (provider={}, paymentId={})",
                    cmd.getProvider(), cmd.getProviderPaymentId());
            return false;
        }

        if (isDuplicateEvent(cmd.getProvider(), cmd.getEventId())) {
            log.info("Webhook déjà traité ignoré (provider={}, eventId={})", cmd.getProvider(), cmd.getEventId());
            return false;
        }

        if (isAlreadySucceeded(cmd.getProviderPaymentId(), cmd.getPaymentIntentId())) {
            log.info("Paiement déjà enregistré SUCCEEDED (provider={}, paymentId={}, pi={})",
                    cmd.getProvider(), cmd.getProviderPaymentId(), cmd.getPaymentIntentId());
            recordEventMarker(cmd.getProvider(), cmd.getEventId(), cmd.getEventType());
            return false;
        }

        if (!tryClaimEvent(cmd.getProvider(), cmd.getEventId(), cmd.getEventType())) {
            log.info("Doublon concurrent détecté sur webhook (provider={}, eventId={})",
                    cmd.getProvider(), cmd.getEventId());
            return false;
        }

        Payment payment = new Payment();
        payment.setOrganizationId(cmd.getOrganizationId());
        payment.setInvoiceId(cmd.getInvoiceId());
        payment.setAmount(cmd.getAmount() != null ? cmd.getAmount() : BigDecimal.ZERO);
        payment.setCurrency(cmd.getCurrency() != null && !cmd.getCurrency().isBlank()
                ? cmd.getCurrency().toUpperCase() : "EUR");
        payment.setStatus(Payment.PaymentStatus.SUCCEEDED);
        payment.setPaymentProvider(cmd.getProvider());
        payment.setPaymentProviderPaymentId(cmd.getProviderPaymentId());
        payment.setPaymentProviderPaymentIntentId(cmd.getPaymentIntentId());
        payment.setPaymentMethod(cmd.getPaymentMethod());
        payment.setDescription(cmd.getDescription());
        payment.setReceiptUrl(cmd.getReceiptUrl());
        payment.setPaidAt(LocalDateTime.now());
        payment = paymentRepository.save(payment);

        log.info("Paiement en ligne enregistré: id={}, provider={}, orgId={}, amount={} {}",
                payment.getId(), cmd.getProvider(), cmd.getOrganizationId(),
                payment.getAmount(), payment.getCurrency());

        if (cmd.getPricingPlanId() != null) {
            BillingPeriod effectivePeriod = cmd.getBillingPeriod() != null
                    ? cmd.getBillingPeriod()
                    : BillingPeriod.MONTHLY;
            boolean extendFromCurrentEnd = shouldExtendFromCurrentEndDate(
                    cmd.getOrganizationId(), cmd.getPricingPlanId());
            String providerPrefix = "chargily".equalsIgnoreCase(cmd.getProvider()) ? "Chargily " : "Stripe ";
            String paymentReference = providerPrefix
                    + (cmd.getProviderPaymentId() != null ? cmd.getProviderPaymentId() : payment.getId());

            OrganizationDto activatedOrg = planChangeService.activatePlan(
                    cmd.getOrganizationId(),
                    cmd.getPricingPlanId(),
                    effectivePeriod,
                    null,
                    extendFromCurrentEnd,
                    paymentReference);

            if (cmd.getInvoiceId() == null) {
                try {
                    PricingPlanDto planDto = pricingPlanService.getPricingPlanById(cmd.getPricingPlanId());
                    InvoiceDto generatedInvoice = invoiceService.generatePaidSubscriptionInvoice(
                            cmd.getOrganizationId(),
                            planDto,
                            effectivePeriod,
                            activatedOrg != null ? activatedOrg.getSubscriptionStartDate() : LocalDate.now(),
                            activatedOrg != null ? activatedOrg.getSubscriptionEndDate() : null,
                            payment.getAmount(),
                            cmd.getProvider(),
                            cmd.getProviderPaymentId(),
                            cmd.getPaymentIntentId(),
                            payment.getId());
                    if (generatedInvoice != null && generatedInvoice.getId() != null) {
                        payment.setInvoiceId(generatedInvoice.getId());
                        paymentRepository.save(payment);
                    }
                } catch (Exception e) {
                    log.error("Erreur lors de la création de la facture acquittée (paiement {} conservé): {}",
                            payment.getId(), e.getMessage(), e);
                }
            }
        }

        if (cmd.getInvoiceId() != null) {
            final Long paymentId = payment.getId();
            invoiceRepository.findById(cmd.getInvoiceId()).ifPresent(invoice -> {
                if (!cmd.getOrganizationId().equals(invoice.getOrganizationId())) {
                    log.warn("Facture {} ignorée car elle n'appartient pas à l'organisation {}",
                            cmd.getInvoiceId(), cmd.getOrganizationId());
                    return;
                }
                invoice.setStatus(Invoice.InvoiceStatus.PAID);
                if (invoice.getPaidAt() == null) {
                    invoice.setPaidAt(LocalDateTime.now());
                }
                invoice.setPaymentId(paymentId);
                invoice.setPaymentProvider(cmd.getProvider());
                invoice.setPaymentProviderInvoiceId(cmd.getProviderPaymentId());
                if (cmd.getPaymentIntentId() != null) {
                    invoice.setPaymentIntentId(cmd.getPaymentIntentId());
                }
                invoiceRepository.save(invoice);
                log.info("Facture locale {} marquée PAID (paiement {})", invoice.getId(), paymentId);
            });
        }

        return true;
    }

    /**
     * Enregistre un échec ou une annulation de paiement de façon idempotente.
     */
    @Transactional
    public boolean recordFailedOrCanceledPayment(FailedPaymentCommand cmd) {
        if (isDuplicateEvent(cmd.getProvider(), cmd.getEventId())) {
            log.info("Webhook échec/annulation déjà traité ignoré (provider={}, eventId={})",
                    cmd.getProvider(), cmd.getEventId());
            return false;
        }
        if (!tryClaimEvent(cmd.getProvider(), cmd.getEventId(), cmd.getEventType())) {
            return false;
        }
        if (cmd.getOrganizationId() == null) {
            log.warn("Événement paiement {} sans organizationId (provider={}, paymentId={})",
                    cmd.getStatus(), cmd.getProvider(), cmd.getProviderPaymentId());
            return false;
        }

        Payment payment = new Payment();
        payment.setOrganizationId(cmd.getOrganizationId());
        payment.setAmount(cmd.getAmount() != null ? cmd.getAmount() : BigDecimal.ZERO);
        payment.setCurrency(cmd.getCurrency() != null && !cmd.getCurrency().isBlank()
                ? cmd.getCurrency().toUpperCase() : "EUR");
        payment.setStatus(cmd.getStatus() != null ? cmd.getStatus() : Payment.PaymentStatus.FAILED);
        payment.setPaymentProvider(cmd.getProvider());
        payment.setPaymentProviderPaymentId(cmd.getProviderPaymentId());
        payment.setPaymentProviderPaymentIntentId(cmd.getPaymentIntentId());
        payment.setDescription(cmd.getDescription());
        payment.setFailureReason(cmd.getFailureReason());
        paymentRepository.save(payment);

        log.info("Événement paiement {} enregistré: id={}, provider={}, orgId={}",
                payment.getStatus(), payment.getId(), cmd.getProvider(), cmd.getOrganizationId());
        return true;
    }

    private boolean shouldExtendFromCurrentEndDate(Long organizationId, Long targetPlanId) {
        Optional<Organization> orgOpt = organizationRepository.findById(organizationId);
        if (orgOpt.isEmpty()) {
            return false;
        }
        Organization org = orgOpt.get();
        if (!targetPlanId.equals(org.getPricingPlanId())) {
            return false;
        }
        LocalDate currentEnd = org.getSubscriptionEndDate() != null
                ? org.getSubscriptionEndDate()
                : org.getMonthlyPlanEndDate();
        if (currentEnd == null || currentEnd.isBefore(LocalDate.now())) {
            return false;
        }
        try {
            return quotaService.checkQuotaWithResult(organizationId).isQuotaOk();
        } catch (Exception e) {
            log.debug("Impossible de vérifier le quota pour prolongation anticipée org {}: {}",
                    organizationId, e.getMessage());
            return false;
        }
    }

    private boolean isDuplicateEvent(String provider, String eventId) {
        return hasText(provider) && hasText(eventId)
                && processedWebhookEventRepository.existsByProviderAndEventId(provider, eventId);
    }

    private boolean isAlreadySucceeded(String providerPaymentId, String paymentIntentId) {
        if (hasText(providerPaymentId)) {
            Optional<Payment> byProviderId = paymentRepository.findByPaymentProviderPaymentId(providerPaymentId);
            if (byProviderId.isPresent() && byProviderId.get().getStatus() == Payment.PaymentStatus.SUCCEEDED) {
                return true;
            }
        }
        if (hasText(paymentIntentId)) {
            Optional<Payment> byPi = paymentRepository.findByPaymentProviderPaymentIntentId(paymentIntentId);
            if (byPi.isPresent() && byPi.get().getStatus() == Payment.PaymentStatus.SUCCEEDED) {
                return true;
            }
        }
        return false;
    }

    private boolean tryClaimEvent(String provider, String eventId, String eventType) {
        if (!hasText(provider) || !hasText(eventId)) {
            return true;
        }
        try {
            processedWebhookEventRepository.save(new ProcessedWebhookEvent(
                    provider,
                    eventId,
                    hasText(eventType) ? eventType : "unknown"));
            return true;
        } catch (DataIntegrityViolationException e) {
            return false;
        }
    }

    private void recordEventMarker(String provider, String eventId, String eventType) {
        if (hasText(provider) && hasText(eventId)
                && !processedWebhookEventRepository.existsByProviderAndEventId(provider, eventId)) {
            try {
                processedWebhookEventRepository.save(new ProcessedWebhookEvent(
                        provider,
                        eventId,
                        hasText(eventType) ? eventType : "duplicate_skipped"));
            } catch (DataIntegrityViolationException ignored) {
                // Déjà enregistré par une transaction concurrente
            }
        }
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
