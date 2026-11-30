package com.muhend.backend.organization.service;

import com.muhend.backend.email.service.EmailService;
import com.muhend.backend.invoice.service.InvoiceService;
import com.muhend.backend.organization.dto.QuotaCheckResult;
import com.muhend.backend.organization.model.BillingPeriod;
import com.muhend.backend.organization.model.Organization;
import com.muhend.backend.organization.repository.OrganizationRepository;
import com.muhend.backend.pricing.dto.PricingPlanDto;
import com.muhend.backend.pricing.service.PricingPlanService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Service pour gérer les cycles mensuels des plans tarifaires.
 * S'exécute quotidiennement pour :
 * 1. Appliquer les changements de plan mensuel en attente
 * 2. Reconduire automatiquement les plans mensuels expirés
 */
@Service
@Slf4j
public class MonthlyPlanSchedulerService {
    
    private final OrganizationRepository organizationRepository;
    private final PricingPlanService pricingPlanService;
    private final InvoiceService invoiceService;
    private final QuotaService quotaService;
    private final PlanChangeService planChangeService;
    private final EmailService emailService;

    @Autowired
    public MonthlyPlanSchedulerService(
            OrganizationRepository organizationRepository,
            PricingPlanService pricingPlanService,
            InvoiceService invoiceService,
            QuotaService quotaService,
            PlanChangeService planChangeService,
            EmailService emailService) {
        this.organizationRepository = organizationRepository;
        this.pricingPlanService = pricingPlanService;
        this.invoiceService = invoiceService;
        this.quotaService = quotaService;
        this.planChangeService = planChangeService;
        this.emailService = emailService;
    }

    public MonthlyPlanSchedulerService(
            OrganizationRepository organizationRepository,
            PricingPlanService pricingPlanService,
            InvoiceService invoiceService,
            QuotaService quotaService,
            PlanChangeService planChangeService) {
        this(organizationRepository, pricingPlanService, invoiceService, quotaService, planChangeService, null);
    }
    
    /**
     * S'exécute tous les jours à minuit pour :
     * 1. Appliquer les changements de plan mensuel en attente
     * 2. Reconduire automatiquement les plans mensuels expirés
     */
    @Scheduled(cron = "0 0 0 * * ?") // Tous les jours à minuit
    @Transactional
    public void processMonthlyPlanCycles() {
        LocalDate today = LocalDate.now();
        log.info("🔄 Traitement des cycles mensuels des plans tarifaires pour la date: {}", today);
        
        // 1. Appliquer les changements de plan en attente
        List<Organization> orgsWithPendingChanges = organizationRepository
            .findByPendingMonthlyPlanChangeDateLessThanEqual(today);
        
        log.info("📋 Organisations avec changement de plan en attente: {}", orgsWithPendingChanges.size());
        
        for (Organization org : orgsWithPendingChanges) {
            if (org.getPendingMonthlyPlanId() != null) {
                try {
                    PricingPlanDto newPlan = pricingPlanService.getPricingPlanById(org.getPendingMonthlyPlanId());
                    applyPendingPlanChange(org, newPlan);
                    log.info("✅ Changement de plan appliqué pour l'organisation {}: nouveau plan {}", 
                            org.getId(), newPlan.getName());
                } catch (Exception e) {
                    log.error("❌ Erreur lors de l'application du changement de plan pour l'organisation {}: {}", 
                            org.getId(), e.getMessage(), e);
                }
            }
        }
        
        // 2. Avancer les sous-cycles mensuels des abonnements annuels actifs (sans reconduction automatique à expiration)
        List<Organization> orgsWithEndedMonthlyWindow = organizationRepository
            .findByMonthlyPlanEndDateLessThan(today)
            .stream()
            .filter(org -> org.getPricingPlanId() != null
                    && org.getPendingMonthlyPlanId() == null
                    && org.getMonthlyPlanEndDate() != null)
            .collect(Collectors.toList());

        log.info("📋 Organisations avec fenêtre mensuelle terminée à vérifier: {}", orgsWithEndedMonthlyWindow.size());

        for (Organization org : orgsWithEndedMonthlyWindow) {
            try {
                boolean hasRemainingSubscriptionWindow = org.getSubscriptionStartDate() != null
                        && org.getSubscriptionEndDate() != null
                        && !today.isAfter(org.getSubscriptionEndDate());
                if (hasRemainingSubscriptionWindow
                        && (org.getBillingPeriod() == BillingPeriod.ANNUAL || !today.isBefore(org.getSubscriptionStartDate()))) {
                    boolean advanced = planChangeService.advanceActiveSubscriptionCycleIfNeeded(org, today);
                    if (advanced) {
                        log.info("✅ Sous-cycle mensuel avancé pour l'organisation {} (abonnement {} actif jusqu'au {})",
                                org.getId(), org.getBillingPeriod(), org.getSubscriptionEndDate());
                    }
                } else {
                    log.debug("Abonnement expiré pour l'organisation {} (fin le {}) — aucune reconduction automatique",
                            org.getId(),
                            org.getSubscriptionEndDate() != null ? org.getSubscriptionEndDate() : org.getMonthlyPlanEndDate());
                }
            } catch (Exception e) {
                log.error("❌ Erreur lors du traitement du cycle mensuel pour l'organisation {}: {}",
                        org.getId(), e.getMessage(), e);
            }
        }
        
        // 3. Appliquer les changements vers Pay-per-Request en attente (si quota dépassé OU date d'effet arrivée)
        List<Organization> orgsWithPendingPayPerRequest = organizationRepository
            .findByPendingPayPerRequestPlanIdIsNotNull();
        
        log.info("📋 Organisations avec changement vers Pay-per-Request en attente: {}", orgsWithPendingPayPerRequest.size());
        
        for (Organization org : orgsWithPendingPayPerRequest) {
            if (org.getPendingPayPerRequestPlanId() != null) {
                try {
                    QuotaCheckResult quotaCheck = quotaService.checkQuotaWithResult(org.getId());
                    boolean isQuotaExceeded = !quotaCheck.isQuotaOk();
                    boolean isChangeDateReached = org.getPendingPayPerRequestChangeDate() != null 
                            && !org.getPendingPayPerRequestChangeDate().isAfter(today);
                    
                    if (isQuotaExceeded || isChangeDateReached) {
                        PricingPlanDto newPlan = pricingPlanService.getPricingPlanById(org.getPendingPayPerRequestPlanId());
                        PricingPlanDto oldPlan = pricingPlanService.getPricingPlanById(org.getPricingPlanId());
                        
                        // Générer facture de clôture mensuelle
                        if (org.getMonthlyPlanStartDate() != null && org.getMonthlyPlanEndDate() != null) {
                            try {
                                invoiceService.generateMonthlyPlanCycleClosureInvoice(
                                    org.getId(), 
                                    oldPlan, 
                                    org.getMonthlyPlanStartDate(), 
                                    org.getMonthlyPlanEndDate()
                                );
                            } catch (Exception e) {
                                log.error("Erreur lors de la génération de la facture de clôture pour l'organisation {}: {}", 
                                        org.getId(), e.getMessage(), e);
                            }
                        }
                        
                        // Appliquer le changement
                        planChangeService.applyPlanChangeImmediately(org, newPlan);
                        org.setPendingPayPerRequestPlanId(null);
                        org.setPendingPayPerRequestChangeDate(null);
                        organizationRepository.save(org);
                        
                        log.info("✅ Changement vers Pay-per-Request appliqué pour l'organisation {}: quota dépassé={}, date atteinte={}", 
                                org.getId(), isQuotaExceeded, isChangeDateReached);
                    } else {
                        log.debug("Changement vers Pay-per-Request toujours en attente pour l'organisation {}: quota OK, date d'effet: {}", 
                                org.getId(), org.getPendingPayPerRequestChangeDate());
                    }
                } catch (Exception e) {
                    log.error("❌ Erreur lors de l'application du changement vers Pay-per-Request pour l'organisation {}: {}", 
                            org.getId(), e.getMessage(), e);
                }
            }
        }
        
        // 4. Générer les factures $0 pour les essais gratuits expirés
        List<Organization> expiredFreeTrials = organizationRepository
                .findByTrialExpiresAtBeforeAndTrialPermanentlyExpiredFalse(LocalDateTime.now());

        log.info("📋 Organisations avec essai gratuit expiré à facturer: {}", expiredFreeTrials.size());

        for (Organization org : expiredFreeTrials) {
            if (org.getPricingPlanId() == null) continue;
            try {
                PricingPlanDto plan = pricingPlanService.getPricingPlanById(org.getPricingPlanId());
                boolean isFreePlan = (plan.getPricePerMonth() == null
                        || plan.getPricePerMonth().compareTo(BigDecimal.ZERO) == 0)
                        && (plan.getPricePerRequest() == null
                                || plan.getPricePerRequest().compareTo(BigDecimal.ZERO) == 0);
                if (isFreePlan) {
                    LocalDate start = org.getMonthlyPlanStartDate() != null
                            ? org.getMonthlyPlanStartDate()
                            : org.getTrialExpiresAt().toLocalDate().minusDays(30);
                    LocalDate end = org.getMonthlyPlanEndDate() != null
                            ? org.getMonthlyPlanEndDate()
                            : org.getTrialExpiresAt().toLocalDate();
                    invoiceService.generateFreeTrialClosureInvoice(org.getId(), plan, start, end);
                    log.info("✅ Facture $0 générée pour l'organisation {} (essai expiré)", org.getId());
                }
            } catch (Exception e) {
                log.error("❌ Erreur lors de la génération de la facture $0 pour l'organisation {}: {}",
                        org.getId(), e.getMessage(), e);
            }
        }

        log.info("✅ Traitement des cycles mensuels terminé");
    }
    
    /**
     * Applique un changement de plan en attente.
     */
    private void applyPendingPlanChange(Organization org, PricingPlanDto newPlan) {
        // Générer facture de clôture pour l'ancien plan (cycle mensuel)
        PricingPlanDto oldPlan = pricingPlanService.getPricingPlanById(org.getPricingPlanId());
        if (oldPlan.getPricePerMonth() != null && org.getMonthlyPlanStartDate() != null) {
            try {
                invoiceService.generateMonthlyPlanCycleClosureInvoice(
                    org.getId(), 
                    oldPlan, 
                    org.getMonthlyPlanStartDate(), 
                    org.getMonthlyPlanEndDate()
                );
            } catch (Exception e) {
                log.error("Erreur lors de la génération de la facture de clôture pour l'organisation {}: {}", 
                        org.getId(), e.getMessage(), e);
            }
        }
        
        // Appliquer le nouveau plan via PlanChangeService (dédupliqué)
        planChangeService.applyPlanChangeImmediately(org, newPlan);
        planChangeService.initializeMonthlyPlanCycle(org, newPlan);
        
        // Réinitialiser le changement en attente
        org.setPendingMonthlyPlanId(null);
        org.setPendingMonthlyPlanChangeDate(null);
        
        organizationRepository.save(org);
    }

    /**
     * Envoie chaque matin à 8h00 des rappels d'échéance à J-7 et J-2 avant la fin d'abonnement
     * pour les forfaits payants (1 mois / 1 an sans reconduction automatique), de façon idempotente.
     */
    @Scheduled(cron = "0 0 8 * * ?")
    @Transactional
    public void sendSubscriptionExpirationReminders() {
        if (emailService == null) {
            log.warn("EmailService indisponible : rappels d'expiration J-7 / J-2 ignorés.");
            return;
        }
        LocalDate today = LocalDate.now();
        LocalDate target7d = today.plusDays(7);
        LocalDate target2d = today.plusDays(2);

        List<Organization> candidates = organizationRepository
                .findEnabledWithEffectiveEndDateIn(List.of(target7d, target2d));
        if (candidates == null || candidates.isEmpty()) {
            return;
        }

        for (Organization org : candidates) {
            if (org.getEmail() == null || org.getEmail().isBlank() || org.getPricingPlanId() == null) {
                continue;
            }
            if (org.getTrialExpiresAt() != null) {
                continue;
            }
            try {
                PricingPlanDto plan = pricingPlanService.getPricingPlanById(org.getPricingPlanId());
                if (plan == null || !isPaidPeriodicPlan(plan)) {
                    continue;
                }
                LocalDate effectiveEnd = org.getSubscriptionEndDate() != null
                        ? org.getSubscriptionEndDate()
                        : org.getMonthlyPlanEndDate();
                if (effectiveEnd == null) {
                    continue;
                }

                if (target7d.equals(effectiveEnd) && !target7d.equals(org.getExpirationReminder7dSentFor())) {
                    emailService.sendSubscriptionExpirationReminderEmail(
                            org.getEmail().trim(),
                            org.getName(),
                            plan.getName(),
                            org.getBillingPeriod(),
                            effectiveEnd,
                            7);
                    org.setExpirationReminder7dSentFor(effectiveEnd);
                    organizationRepository.save(org);
                } else if (target2d.equals(effectiveEnd) && !target2d.equals(org.getExpirationReminder2dSentFor())) {
                    emailService.sendSubscriptionExpirationReminderEmail(
                            org.getEmail().trim(),
                            org.getName(),
                            plan.getName(),
                            org.getBillingPeriod(),
                            effectiveEnd,
                            2);
                    org.setExpirationReminder2dSentFor(effectiveEnd);
                    organizationRepository.save(org);
                }
            } catch (Exception e) {
                log.error("❌ Erreur lors de l'envoi du rappel d'expiration pour l'organisation {}: {}",
                        org.getId(), e.getMessage(), e);
            }
        }
    }

    private boolean isPaidPeriodicPlan(PricingPlanDto plan) {
        if (plan.getTrialPeriodDays() != null && plan.getTrialPeriodDays() > 0) {
            return false;
        }
        boolean hasMonthly = plan.getPricePerMonth() != null && plan.getPricePerMonth().compareTo(BigDecimal.ZERO) > 0;
        boolean hasAnnual = plan.getPricePerYear() != null && plan.getPricePerYear().compareTo(BigDecimal.ZERO) > 0;
        return hasMonthly || hasAnnual;
    }
}
