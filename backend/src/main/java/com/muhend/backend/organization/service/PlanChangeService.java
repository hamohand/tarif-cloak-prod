package com.muhend.backend.organization.service;

import com.muhend.backend.alert.repository.QuotaAlertRepository;
import com.muhend.backend.email.service.EmailService;
import com.muhend.backend.internal.dto.QuotaCheckResponse;
import com.muhend.backend.invoice.service.InvoiceService;
import com.muhend.backend.license.dto.LicenseStatusDto;
import com.muhend.backend.license.service.LicenseService;
import com.muhend.backend.organization.dto.OrganizationDto;
import com.muhend.backend.organization.dto.OrganizationMapper;
import com.muhend.backend.organization.dto.QuotaCheckResult;
import com.muhend.backend.organization.model.BillingPeriod;
import com.muhend.backend.organization.model.Organization;
import com.muhend.backend.organization.model.OrganizationUser;
import com.muhend.backend.organization.repository.OrganizationRepository;
import com.muhend.backend.organization.repository.OrganizationUserRepository;
import com.muhend.backend.pricing.dto.PricingPlanDto;
import com.muhend.backend.pricing.service.PricingPlanService;
import com.muhend.backend.usage.repository.UsageLogRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Service pour la gestion des changements de plan tarifaire,
 * la vérification d'expiration d'essai et la capacité d'une organisation à faire des requêtes.
 */
@Service
@Slf4j
public class PlanChangeService {

    private final OrganizationRepository organizationRepository;
    private final OrganizationUserRepository organizationUserRepository;
    private final UsageLogRepository usageLogRepository;
    private final PricingPlanService pricingPlanService;
    private final EmailService emailService;
    private final InvoiceService invoiceService;
    private final QuotaService quotaService;
    private final CollaboratorService collaboratorService;
    private final QuotaAlertRepository quotaAlertRepository;
    private final OrganizationMapper organizationMapper;

    @Autowired(required = false)
    private LicenseService licenseService;

    @Value("${box.license.enabled:false}")
    private boolean licenseEnabled;

    public PlanChangeService(OrganizationRepository organizationRepository,
                             OrganizationUserRepository organizationUserRepository,
                             UsageLogRepository usageLogRepository,
                             PricingPlanService pricingPlanService,
                             EmailService emailService,
                             InvoiceService invoiceService,
                             QuotaService quotaService,
                             CollaboratorService collaboratorService,
                             QuotaAlertRepository quotaAlertRepository,
                             OrganizationMapper organizationMapper) {
        this.organizationRepository = organizationRepository;
        this.organizationUserRepository = organizationUserRepository;
        this.usageLogRepository = usageLogRepository;
        this.pricingPlanService = pricingPlanService;
        this.emailService = emailService;
        this.invoiceService = invoiceService;
        this.quotaService = quotaService;
        this.collaboratorService = collaboratorService;
        this.quotaAlertRepository = quotaAlertRepository;
        this.organizationMapper = organizationMapper;
    }

    /**
     * Change le plan tarifaire d'une organisation selon la politique de facturation.
     */
    @Transactional
    public OrganizationDto changePricingPlan(Long organizationId, Long pricingPlanId) {
        Organization organization = organizationRepository.findById(organizationId)
                .orElseThrow(
                        () -> new IllegalArgumentException("Organisation non trouvée avec l'ID: " + organizationId));

        PricingPlanDto oldPlan = null;
        if (organization.getPricingPlanId() != null) {
            try {
                oldPlan = pricingPlanService.getPricingPlanById(organization.getPricingPlanId());
            } catch (Exception e) {
                log.warn("Impossible de récupérer l'ancien plan: {}", e.getMessage());
            }
        }

        PricingPlanDto newPlan = null;
        String trialExpiresAtStr = null;

        if (pricingPlanId != null) {
            try {
                newPlan = pricingPlanService.getPricingPlanById(pricingPlanId);

                boolean isOldPlanTrial = oldPlan != null && oldPlan.getTrialPeriodDays() != null
                        && oldPlan.getTrialPeriodDays() > 0;
                boolean isOldPlanMonthly = oldPlan != null && oldPlan.getPricePerMonth() != null
                        && oldPlan.getPricePerMonth().compareTo(BigDecimal.ZERO) > 0;
                boolean isOldPlanPayPerRequest = oldPlan != null && oldPlan.getPricePerRequest() != null
                        && !isOldPlanMonthly;

                boolean isNewPlanTrial = newPlan.getTrialPeriodDays() != null && newPlan.getTrialPeriodDays() > 0;
                boolean isNewPlanMonthly = newPlan.getPricePerMonth() != null
                        && newPlan.getPricePerMonth().compareTo(BigDecimal.ZERO) > 0;
                boolean isNewPlanPayPerRequest = newPlan.getPricePerRequest() != null && !isNewPlanMonthly;

                // CAS 1 : Plan Essai gratuit
                if (isOldPlanTrial || isNewPlanTrial) {
                    if (isNewPlanTrial && (Boolean.TRUE.equals(organization.getTrialPermanentlyExpired())
                            || organization.getTrialExpiresAt() != null)) {
                        throw new IllegalArgumentException(
                                "Contacter l'administrateur par mail ou Whatsapp pour demander une prolongation.");
                    }
                    applyPlanChangeImmediately(organization, newPlan);
                    if (isNewPlanTrial) {
                        organization.setTrialExpiresAt(LocalDateTime.now().plusDays(newPlan.getTrialPeriodDays()));
                        trialExpiresAtStr = organization.getTrialExpiresAt().toString();
                    } else {
                        organization.setTrialExpiresAt(null);
                    }
                }
                // CAS 2 : Plan mensuel → Plan mensuel
                else if (isOldPlanMonthly && isNewPlanMonthly) {
                    organization.setPendingMonthlyPlanId(pricingPlanId);
                    organization.setPendingMonthlyPlanChangeDate(organization.getMonthlyPlanEndDate());
                    log.info("Changement de plan mensuel enregistré en attente pour l'organisation {}: prendra effet le {}",
                            organizationId, organization.getMonthlyPlanEndDate());
                }
                // CAS 3 : Plan mensuel → Pay-per-Request
                else if (isOldPlanMonthly && isNewPlanPayPerRequest) {
                    QuotaCheckResult quotaCheck = quotaService.checkQuotaWithResult(organizationId);
                    boolean isQuotaExceeded = !quotaCheck.isQuotaOk();

                    if (isQuotaExceeded) {
                        log.info("Changement vers Pay-per-Request appliqué immédiatement (quota dépassé) pour l'organisation {}",
                                organizationId);
                        if (organization.getMonthlyPlanStartDate() != null
                                && organization.getMonthlyPlanEndDate() != null) {
                            generateMonthlyPlanClosureInvoice(organizationId, oldPlan,
                                    organization.getMonthlyPlanStartDate(), organization.getMonthlyPlanEndDate());
                        }
                        applyPlanChangeImmediately(organization, newPlan);
                        organization.setPendingPayPerRequestPlanId(null);
                        organization.setPendingPayPerRequestChangeDate(null);
                    } else {
                        organization.setPendingPayPerRequestPlanId(pricingPlanId);
                        organization.setPendingPayPerRequestChangeDate(organization.getMonthlyPlanEndDate());
                        log.info("Changement vers Pay-per-Request enregistré en attente pour l'organisation {}",
                                organizationId);
                    }
                }
                // CAS 4 : Pay-per-Request → Plan mensuel
                else if (isOldPlanPayPerRequest && isNewPlanMonthly) {
                    generatePayPerRequestClosureInvoice(organizationId, organization, oldPlan);
                    applyPlanChangeImmediately(organization, newPlan);
                    initializeMonthlyPlanCycle(organization, newPlan);
                }
                // CAS 5 : Pay-per-Request → Pay-per-Request
                else if (isOldPlanPayPerRequest && isNewPlanPayPerRequest) {
                    applyPlanChangeImmediately(organization, newPlan);
                }
                // CAS 6 : Pas de plan → Nouveau plan
                else if (oldPlan == null) {
                    applyPlanChangeImmediately(organization, newPlan);
                    if (isNewPlanTrial) {
                        organization.setTrialExpiresAt(LocalDateTime.now().plusDays(newPlan.getTrialPeriodDays()));
                        trialExpiresAtStr = organization.getTrialExpiresAt().toString();
                    }
                }

            } catch (IllegalArgumentException e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalArgumentException("Erreur lors du changement de plan: " + e.getMessage());
            }
        } else {
            organization.setPricingPlanId(null);
            organization.setTrialExpiresAt(null);
            organization.setBillingPeriod(null);
            organization.setSubscriptionStartDate(null);
            organization.setSubscriptionEndDate(null);
            organization.setMonthlyPlanStartDate(null);
            organization.setMonthlyPlanEndDate(null);
            organization.setPendingMonthlyPlanId(null);
            organization.setPendingMonthlyPlanChangeDate(null);
        }

        organization = organizationRepository.save(organization);
        log.info("💾 Plan tarifaire changé pour l'organisation {} (ID: {}): planId={}, nouveau quota={}",
                organization.getName(), organizationId, pricingPlanId, organization.getMonthlyQuota());

        boolean wasTrialExpired = isTrialExpired(organization);
        if (wasTrialExpired && newPlan != null) {
            boolean isPaidPlan = (newPlan.getPricePerMonth() != null
                    && newPlan.getPricePerMonth().compareTo(BigDecimal.ZERO) > 0)
                    || (newPlan.getPricePerRequest() != null
                            && newPlan.getPricePerRequest().compareTo(BigDecimal.ZERO) > 0);
            if (isPaidPlan && canOrganizationMakeRequests(organization)) {
                log.info("Réactivation automatique des collaborateurs pour l'organisation {} (plan payant sélectionné)",
                        organization.getName());
                collaboratorService.reactivateAllCollaborators(organization);
            }
        }

        try {
            sendPricingPlanChangeNotification(organization, oldPlan, newPlan, trialExpiresAtStr);
        } catch (Exception e) {
            log.error("Erreur lors de l'envoi de l'email de notification de changement de plan pour l'organisation {}: {}",
                    organizationId, e.getMessage(), e);
        }

        return organizationMapper.toDtoWithUserCount(organization);
    }

    /**
     * Renouvelle la période d'essai (comptes Invités/Essai) ou réinitialise le cycle d'essai.
     */
    @Transactional
    public OrganizationDto resetPlan(Long organizationId) {
        Organization organization = organizationRepository.findById(organizationId)
                .orElseThrow(
                        () -> new IllegalArgumentException("Organisation non trouvée avec l'ID: " + organizationId));

        int trialDays = 30;
        if (organization.getPricingPlanId() != null) {
            try {
                PricingPlanDto plan = pricingPlanService.getPricingPlanById(organization.getPricingPlanId());
                if (plan != null) {
                    boolean isPaidPlan = (plan.getPricePerMonth() != null
                            && plan.getPricePerMonth().compareTo(BigDecimal.ZERO) > 0)
                            || (plan.getPricePerRequest() != null
                                    && plan.getPricePerRequest().compareTo(BigDecimal.ZERO) > 0);
                    if (isPaidPlan) {
                        throw new IllegalStateException(
                                "Impossible de renouveler une période d'essai pour une organisation disposant d'un plan payant.");
                    }
                    if (plan.getTrialPeriodDays() != null && plan.getTrialPeriodDays() > 0) {
                        trialDays = plan.getTrialPeriodDays();
                    }
                }
            } catch (IllegalStateException e) {
                throw e;
            } catch (Exception e) {
                log.warn("Impossible de récupérer le plan {} lors du renouvellement d'essai: {}",
                        organization.getPricingPlanId(), e.getMessage());
            }
        }

        LocalDateTime now = LocalDateTime.now();
        LocalDate today = LocalDate.now();

        organization.setTrialExpiresAt(now.plusDays(trialDays));
        organization.setTrialPermanentlyExpired(false);
        organization.setMonthlyPlanStartDate(today);
        organization.setMonthlyPlanEndDate(today.plusDays(trialDays));

        int deletedLogs = usageLogRepository.deleteByOrganizationId(organizationId);
        int deletedAlerts = quotaAlertRepository.deleteByOrganizationId(organizationId);
        log.info("Historique effacé pour forcer la consommation à 0 : {} logs et {} alertes supprimés.",
                deletedLogs, deletedAlerts);

        organization.setTrialRenewCount(
                organization.getTrialRenewCount() == null ? 1 : organization.getTrialRenewCount() + 1);

        organization = organizationRepository.save(organization);
        collaboratorService.reactivateAllCollaborators(organization);

        log.info("Période d'essai renouvelée (+{} jours) pour l'organisation {} (ID: {}). Nouveau cycle: {} -> {}, Expire le: {}, trialRenewCount={}",
                trialDays, organization.getName(), organizationId,
                organization.getMonthlyPlanStartDate(), organization.getMonthlyPlanEndDate(),
                organization.getTrialExpiresAt(), organization.getTrialRenewCount());

        return organizationMapper.toDtoWithUserCount(organization);
    }

    /**
     * Applique un changement de plan immédiatement.
     * Méthode publique pour permettre l'utilisation par le scheduler.
     */
    public void applyPlanChangeImmediately(Organization org, PricingPlanDto plan) {
        org.setPricingPlanId(plan.getId());
        org.setMonthlyQuota(plan.getMonthlyQuota());

        if (plan.getPricePerMonth() != null && plan.getPricePerMonth().compareTo(BigDecimal.ZERO) > 0) {
            initializeMonthlyPlanCycle(org, plan);
        } else {
            org.setBillingPeriod(null);
            org.setSubscriptionStartDate(null);
            org.setSubscriptionEndDate(null);
            org.setMonthlyPlanStartDate(null);
            org.setMonthlyPlanEndDate(null);
        }

        org.setPendingMonthlyPlanId(null);
        org.setPendingMonthlyPlanChangeDate(null);
        org.setPendingPayPerRequestPlanId(null);
        org.setPendingPayPerRequestChangeDate(null);
    }

    /**
     * Active un plan tarifaire pour une organisation après confirmation de paiement (1 mois par défaut).
     */
    @Transactional
    public void activatePlanAfterPayment(Long organizationId, Long planId) {
        activatePlan(organizationId, planId, BillingPeriod.MONTHLY, null, false, null);
    }

    /**
     * Active un plan tarifaire pour une organisation (virement bancaire ou passerelle en ligne)
     * avec calcul exact de la période (jour j au jour j-1) pour 1 mois ou 1 an.
     */
    @Transactional
    public OrganizationDto activatePlan(
            Long organizationId,
            Long planId,
            BillingPeriod billingPeriod,
            LocalDate requestedStartDate,
            boolean extendFromCurrentEndDate,
            String paymentReference) {
        if (planId == null) {
            throw new IllegalArgumentException("L'identifiant du plan tarifaire est obligatoire");
        }
        Organization org = organizationRepository.findById(organizationId)
                .orElseThrow(() -> new IllegalArgumentException("Organisation introuvable: " + organizationId));
        PricingPlanDto plan = pricingPlanService.getPricingPlanById(planId);

        LocalDate today = LocalDate.now();
        BillingPeriod effectivePeriod = billingPeriod != null ? billingPeriod : BillingPeriod.MONTHLY;
        LocalDate currentActiveEnd = org.getSubscriptionEndDate() != null
                ? org.getSubscriptionEndDate()
                : org.getMonthlyPlanEndDate();
        LocalDate effectiveStart = SubscriptionPeriodCalculator.resolveEffectiveStartDate(
                requestedStartDate, extendFromCurrentEndDate, currentActiveEnd, today);

        if (!effectiveStart.isAfter(today)
                && org.getPricingPlanId() != null
                && org.getMonthlyPlanStartDate() != null
                && org.getMonthlyPlanEndDate() != null) {
            try {
                PricingPlanDto oldPlan = pricingPlanService.getPricingPlanById(org.getPricingPlanId());
                if (oldPlan.getPricePerMonth() != null
                        && oldPlan.getPricePerMonth().compareTo(BigDecimal.ZERO) > 0) {
                    generateMonthlyPlanClosureInvoice(organizationId, oldPlan,
                            org.getMonthlyPlanStartDate(), org.getMonthlyPlanEndDate());
                }
            } catch (Exception e) {
                log.error("Erreur génération document de clôture pour org {}: {}", organizationId, e.getMessage(), e);
            }
        }

        SubscriptionPeriodCalculator.DateRange subRange =
                SubscriptionPeriodCalculator.computeSubscriptionRange(effectiveStart, effectivePeriod);
        SubscriptionPeriodCalculator.DateRange firstMonthCycle =
                SubscriptionPeriodCalculator.computeInitialMonthlyCycle(effectiveStart);

        org.setPricingPlanId(plan.getId());
        org.setMonthlyQuota(plan.getMonthlyQuota());
        org.setBillingPeriod(effectivePeriod);
        org.setSubscriptionStartDate(subRange.start());
        org.setSubscriptionEndDate(subRange.end());

        boolean keepCurrentMonthCycle = extendFromCurrentEndDate
                && effectiveStart.isAfter(today)
                && org.getMonthlyPlanStartDate() != null
                && org.getMonthlyPlanEndDate() != null
                && !org.getMonthlyPlanEndDate().isBefore(today);

        if (!keepCurrentMonthCycle) {
            org.setMonthlyPlanStartDate(firstMonthCycle.start());
            org.setMonthlyPlanEndDate(firstMonthCycle.end());
        }

        org.setPendingMonthlyPlanId(null);
        org.setPendingMonthlyPlanChangeDate(null);
        org.setPendingPayPerRequestPlanId(null);
        org.setPendingPayPerRequestChangeDate(null);

        boolean isPaidPlan = (plan.getPricePerMonth() != null && plan.getPricePerMonth().compareTo(BigDecimal.ZERO) > 0)
                || (plan.getPricePerRequest() != null && plan.getPricePerRequest().compareTo(BigDecimal.ZERO) > 0);
        if (isPaidPlan) {
            org.setTrialExpiresAt(null);
            org.setTrialPermanentlyExpired(false);
        }
        org.setEnabled(true);

        org = organizationRepository.save(org);

        if (!effectiveStart.isAfter(today) && !keepCurrentMonthCycle) {
            int deleted = usageLogRepository.deleteByOrganizationId(organizationId);
            quotaAlertRepository.deleteByOrganizationId(organizationId);
            collaboratorService.reactivateAllCollaborators(org);
            log.info("Plan {} ({}) activé pour l'organisation {} du {} au {} — {} logs réinitialisés",
                    planId, effectivePeriod, organizationId, subRange.start(), subRange.end(), deleted);
        } else {
            log.info("Plan {} ({}) planifié pour l'organisation {} du {} au {} (réf: {})",
                    planId, effectivePeriod, organizationId, subRange.start(), subRange.end(), paymentReference);
        }

        try {
            if (org.getEmail() != null && !org.getEmail().isBlank()) {
                emailService.sendPlanActivatedEmail(
                        org.getEmail().trim(),
                        org.getName(),
                        plan.getName(),
                        effectivePeriod,
                        subRange.start(),
                        subRange.end(),
                        plan.getMonthlyQuota(),
                        paymentReference);
            }
        } catch (Exception e) {
            log.warn("Erreur lors de l'envoi de l'email de confirmation d'activation pour l'organisation {}: {}",
                    organizationId, e.getMessage());
        }

        return organizationMapper.toDtoWithUserCount(org);
    }

    /**
     * Fait avancer le sous-cycle mensuel actif si l'organisation dispose d'un abonnement annuel en cours
     * (ou d'un abonnement programmé démarrant à la suite d'un cycle précédent) dont le mois courant est clos.
     */
    @Transactional
    public boolean advanceActiveSubscriptionCycleIfNeeded(Organization org, LocalDate today) {
        if (org == null || org.getSubscriptionStartDate() == null || org.getSubscriptionEndDate() == null) {
            return false;
        }
        LocalDate refDate = today != null ? today : LocalDate.now();
        if (refDate.isBefore(org.getSubscriptionStartDate()) || refDate.isAfter(org.getSubscriptionEndDate())) {
            return false;
        }
        boolean cycleMissingOrEnded = org.getMonthlyPlanEndDate() == null || refDate.isAfter(org.getMonthlyPlanEndDate());
        if (!cycleMissingOrEnded) {
            return false;
        }
        Optional<SubscriptionPeriodCalculator.DateRange> nextCycle = org.getBillingPeriod() == BillingPeriod.ANNUAL
                ? SubscriptionPeriodCalculator.computeMonthlySubCycleForDate(
                        org.getSubscriptionStartDate(), org.getSubscriptionEndDate(), refDate)
                : Optional.of(new SubscriptionPeriodCalculator.DateRange(
                        org.getSubscriptionStartDate(), org.getSubscriptionEndDate()));
        if (nextCycle.isPresent()) {
            org.setMonthlyPlanStartDate(nextCycle.get().start());
            org.setMonthlyPlanEndDate(nextCycle.get().end());
            organizationRepository.save(org);
            quotaAlertRepository.deleteByOrganizationId(org.getId());
            log.info("Sous-cycle mensuel avancé pour l'organisation {}: {} -> {}",
                    org.getId(), nextCycle.get().start(), nextCycle.get().end());
            return true;
        }
        return false;
    }

    /**
     * Annule un changement de plan mensuel en attente.
     */
    @Transactional
    public OrganizationDto cancelPendingPlanChange(Long organizationId) {
        Organization organization = organizationRepository.findById(organizationId)
                .orElseThrow(
                        () -> new IllegalArgumentException("Organisation non trouvée avec l'ID: " + organizationId));

        if (organization.getPendingMonthlyPlanId() == null) {
            throw new IllegalArgumentException("Aucun changement de plan mensuel en attente pour cette organisation");
        }

        organization.setPendingMonthlyPlanId(null);
        organization.setPendingMonthlyPlanChangeDate(null);
        organization = organizationRepository.save(organization);

        log.info("Changement de plan mensuel annulé pour l'organisation {}", organizationId);
        return organizationMapper.toDto(organization);
    }

    /**
     * Annule un changement vers Pay-per-Request en attente.
     */
    @Transactional
    public OrganizationDto cancelPendingPayPerRequestChange(Long organizationId) {
        Organization organization = organizationRepository.findById(organizationId)
                .orElseThrow(
                        () -> new IllegalArgumentException("Organisation non trouvée avec l'ID: " + organizationId));

        if (organization.getPendingPayPerRequestPlanId() == null) {
            throw new IllegalArgumentException(
                    "Aucun changement vers Pay-per-Request en attente pour cette organisation");
        }

        organization.setPendingPayPerRequestPlanId(null);
        organization.setPendingPayPerRequestChangeDate(null);
        organization = organizationRepository.save(organization);

        log.info("Changement vers Pay-per-Request annulé pour l'organisation {}", organizationId);
        return organizationMapper.toDto(organization);
    }

    /**
     * Vérifie si l'essai gratuit d'une organisation est expiré.
     */
    @Transactional
    public boolean isTrialExpired(Organization organization) {
        if (organization.getTrialExpiresAt() == null) {
            return false;
        }

        if (organization.getPricingPlanId() != null) {
            try {
                PricingPlanDto plan = pricingPlanService.getPricingPlanById(organization.getPricingPlanId());
                boolean isPaidPlan = (plan.getPricePerMonth() != null
                        && plan.getPricePerMonth().compareTo(BigDecimal.ZERO) > 0)
                        || (plan.getPricePerRequest() != null
                                && plan.getPricePerRequest().compareTo(BigDecimal.ZERO) > 0);
                if (isPaidPlan) {
                    log.debug("Essai non expiré pour l'organisation {}: plan payant actif (ID: {})",
                            organization.getId(), organization.getPricingPlanId());
                    return false;
                }
            } catch (Exception e) {
                log.warn("Impossible de récupérer le plan pour vérifier l'expiration de l'essai: {}", e.getMessage());
            }
        }

        LocalDateTime now = LocalDateTime.now();
        if (organization.getTrialExpiresAt().isBefore(now)) {
            return true;
        }

        Integer monthlyQuota = organization.getMonthlyQuota();
        if (monthlyQuota != null) {
            LocalDateTime startDateTime;
            LocalDateTime endDateTime;
            if (organization.getMonthlyPlanStartDate() != null && organization.getMonthlyPlanEndDate() != null) {
                startDateTime = organization.getMonthlyPlanStartDate().atStartOfDay();
                endDateTime = organization.getMonthlyPlanEndDate().atTime(23, 59, 59, 999999999);
            } else {
                startDateTime = now.withDayOfMonth(1).withHour(0).withMinute(0).withSecond(0).withNano(0);
                endDateTime = now.withDayOfMonth(now.toLocalDate().lengthOfMonth())
                        .withHour(23).withMinute(59).withSecond(59).withNano(999999999);
            }

            long currentUsage = organizationMapper.computeCredits(usageLogRepository.findByOrganizationIdAndTimestampBetween(
                    organization.getId(), startDateTime, endDateTime));

            if (currentUsage < monthlyQuota) {
                if (Boolean.TRUE.equals(organization.getTrialPermanentlyExpired())) {
                    organization.setTrialPermanentlyExpired(false);
                    organizationRepository.save(organization);
                    log.info("Essai réactivé pour l'organisation {}: quota relevé ({}/{})",
                            organization.getId(), currentUsage, monthlyQuota);
                }
                log.debug("Essai non expiré pour l'organisation {}: quota non atteint ({}/{})",
                        organization.getId(), currentUsage, monthlyQuota);
                return false;
            }

            if (!Boolean.TRUE.equals(organization.getTrialPermanentlyExpired())) {
                organization.setTrialPermanentlyExpired(true);
                organizationRepository.save(organization);
                log.info("Essai définitivement terminé pour l'organisation {}: quota atteint ({}/{})",
                        organization.getId(), currentUsage, monthlyQuota);
            }
            return true;
        }

        if (Boolean.TRUE.equals(organization.getTrialPermanentlyExpired())) {
            organization.setTrialPermanentlyExpired(false);
            organizationRepository.save(organization);
        }

        return false;
    }

    /**
     * Enrichit un statut de licence On-Premise avec la consommation réelle de crédits
     * (pack prépayé cumulé {@code totalQuota} ou quota mensuel {@code monthlyQuota}).
     */
    @Transactional(readOnly = true)
    public LicenseStatusDto enrichLicenseWithUsage(LicenseStatusDto license, Long organizationId) {
        if (license == null || organizationId == null || !licenseEnabled) {
            return license;
        }
        String quotaMode = license.getTotalQuota() != null
                ? "PACK"
                : (license.getMonthlyQuota() != null ? "MONTHLY" : "UNLIMITED");
        license.setQuotaMode(quotaMode);

        LocalDateTime start;
        LocalDateTime end;
        Integer quotaLimit;
        if ("PACK".equals(quotaMode)) {
            start = license.getPackStartedAt() != null
                    ? license.getPackStartedAt()
                    : (license.getIssuedAt() != null
                            ? license.getIssuedAt().atStartOfDay()
                            : LocalDateTime.of(2020, 1, 1, 0, 0));
            end = LocalDateTime.now().plusMinutes(1);
            quotaLimit = license.getTotalQuota();
        } else {
            LocalDate today = LocalDate.now();
            start = today.withDayOfMonth(1).atStartOfDay();
            end = today.withDayOfMonth(today.lengthOfMonth()).atTime(23, 59, 59, 999999999);
            quotaLimit = "MONTHLY".equals(quotaMode) ? license.getMonthlyQuota() : null;
        }

        long creditsUsed = organizationMapper.computeCredits(
                usageLogRepository.findByOrganizationIdAndTimestampBetween(organizationId, start, end));
        license.setPackStartedAt(start);
        license.setCreditsUsed(creditsUsed);
        if (quotaLimit != null) {
            license.setCreditsRemaining(Math.max(0L, quotaLimit - creditsUsed));
            license.setQuotaExhausted(creditsUsed >= quotaLimit);
        } else {
            license.setCreditsRemaining(null);
            license.setQuotaExhausted(false);
        }
        return license;
    }

    /**
     * Vérifie de façon détaillée si une organisation peut exécuter une opération
     * consommant {@code requiredCredits} crédits (supporte les packs prépayés TCI1 et le mode SaaS).
     */
    @Transactional
    public QuotaCheckResponse checkOrganizationQuota(Organization organization, int requiredCredits) {
        if (!Boolean.TRUE.equals(organization.getEnabled())) {
            log.debug("Organisation {} désactivée par un administrateur", organization.getId());
            return QuotaCheckResponse.builder()
                    .canSearch(false)
                    .quotaOk(false)
                    .organizationId(organization.getId())
                    .message("Organisation désactivée par un administrateur.")
                    .build();
        }

        int req = Math.max(1, requiredCredits);

        if (licenseEnabled) {
            if (licenseService == null) {
                return QuotaCheckResponse.builder()
                        .canSearch(false)
                        .quotaOk(false)
                        .organizationId(organization.getId())
                        .message("Service de licence indisponible.")
                        .build();
            }
            LicenseStatusDto license = licenseService.getCurrentStatus();
            if (!license.isValid()) {
                log.debug("Organisation {} bloquée : licence {} ({})",
                        organization.getId(), license.getState(), license.getMessage());
                return QuotaCheckResponse.builder()
                        .canSearch(false)
                        .quotaOk(false)
                        .organizationId(organization.getId())
                        .message(license.getMessage())
                        .build();
            }

            enrichLicenseWithUsage(license, organization.getId());
            Integer quotaLimit = license.getTotalQuota() != null
                    ? license.getTotalQuota()
                    : license.getMonthlyQuota();
            long used = license.getCreditsUsed() != null ? license.getCreditsUsed() : 0L;
            Long remainingObj = license.getCreditsRemaining();
            Integer remainingInt = remainingObj != null ? (int) Math.min(Integer.MAX_VALUE, Math.max(0L, remainingObj)) : null;

            if (quotaLimit != null && (used + req > quotaLimit)) {
                long remaining = Math.max(0L, quotaLimit - used);
                String message;
                if (remaining <= 0) {
                    message = "PACK".equals(license.getQuotaMode())
                            ? "Pack de crédits IA épuisé (" + used + "/" + quotaLimit
                              + " crédits utilisés). Le décodage reste accessible ; activez une nouvelle clé TCI1 dans Mon organisation."
                            : "Quota mensuel épuisé (" + used + "/" + quotaLimit + " crédits utilisés).";
                } else {
                    message = "Solde de crédits insuffisant pour cette opération (" + req
                            + " crédit(s) requis, " + remaining + " disponible(s) sur " + quotaLimit + ").";
                }
                log.debug("Organisation {} bloquée : {}", organization.getId(), message);
                return QuotaCheckResponse.builder()
                        .canSearch(false)
                        .quotaOk(false)
                        .organizationId(organization.getId())
                        .currentUsage((int) Math.min(Integer.MAX_VALUE, used))
                        .monthlyQuota(license.getMonthlyQuota())
                        .totalQuota(license.getTotalQuota())
                        .creditsRemaining(remainingInt)
                        .quotaMode(license.getQuotaMode())
                        .message(message)
                        .build();
            }

            return QuotaCheckResponse.builder()
                    .canSearch(true)
                    .quotaOk(true)
                    .organizationId(organization.getId())
                    .currentUsage((int) Math.min(Integer.MAX_VALUE, used))
                    .monthlyQuota(license.getMonthlyQuota())
                    .totalQuota(license.getTotalQuota())
                    .creditsRemaining(remainingInt)
                    .quotaMode(license.getQuotaMode())
                    .build();
        }

        boolean allowed = canOrganizationMakeRequests(organization);
        return QuotaCheckResponse.builder()
                .canSearch(allowed)
                .quotaOk(allowed)
                .organizationId(organization.getId())
                .monthlyQuota(organization.getMonthlyQuota())
                .message(allowed ? null : "Plan expiré ou quota mensuel épuisé.")
                .build();
    }

    /**
     * Vérifie si une organisation peut effectuer des requêtes.
     */
    @Transactional
    public boolean canOrganizationMakeRequests(Organization organization) {
        if (!Boolean.TRUE.equals(organization.getEnabled())) {
            log.debug("Organisation {} désactivée par un administrateur", organization.getId());
            return false;
        }

        if (licenseEnabled) {
            return checkOrganizationQuota(organization, 1).isCanSearch();
        }

        if (isTrialExpired(organization)) {
            return false;
        }

        LocalDate today = LocalDate.now();
        LocalDate effectiveSubscriptionEnd = organization.getSubscriptionEndDate() != null
                ? organization.getSubscriptionEndDate()
                : organization.getMonthlyPlanEndDate();

        if (effectiveSubscriptionEnd != null && today.isAfter(effectiveSubscriptionEnd)) {
            log.debug("Organisation {} bloquée : abonnement expiré le {}",
                    organization.getId(), effectiveSubscriptionEnd);
            return false;
        }

        advanceActiveSubscriptionCycleIfNeeded(organization, today);

        if (organization.getMonthlyPlanEndDate() != null
                && today.isAfter(organization.getMonthlyPlanEndDate())) {
            log.debug("Organisation {} bloquée : cycle mensuel expiré le {}",
                    organization.getId(), organization.getMonthlyPlanEndDate());
            return false;
        }

        Integer monthlyQuota = organization.getMonthlyQuota();
        if (monthlyQuota != null) {
            LocalDateTime start;
            LocalDateTime end;
            if (organization.getMonthlyPlanStartDate() != null && organization.getMonthlyPlanEndDate() != null) {
                start = organization.getMonthlyPlanStartDate().atStartOfDay();
                end = organization.getMonthlyPlanEndDate().atTime(23, 59, 59, 999999999);
            } else {
                start = today.withDayOfMonth(1).atStartOfDay();
                end = today.withDayOfMonth(today.lengthOfMonth()).atTime(23, 59, 59, 999999999);
            }
            long currentUsage = organizationMapper.computeCredits(usageLogRepository.findByOrganizationIdAndTimestampBetween(
                    organization.getId(), start, end));
            if (currentUsage >= monthlyQuota) {
                log.debug("Organisation {} bloquée : quota de crédits épuisé ({}/{})",
                        organization.getId(), currentUsage, monthlyQuota);
                return false;
            }
        }

        return true;
    }

    /**
     * Vérifie si une organisation peut effectuer des requêtes à partir de son ID.
     */
    @Transactional
    public boolean canOrganizationMakeRequests(Long organizationId) {
        Optional<Organization> organizationOpt = organizationRepository.findById(organizationId);
        if (organizationOpt.isEmpty()) {
            log.warn("Organisation {} introuvable lors de la vérification de l'essai", organizationId);
            return false;
        }
        return canOrganizationMakeRequests(organizationOpt.get());
    }

    /**
     * Vérifie et suspend automatiquement les collaborateurs si l'essai est expiré.
     */
    @Transactional
    public void checkAndSuspendIfTrialExpired(Organization organization) {
        if (isTrialExpired(organization)) {
            log.info("L'essai de l'organisation {} est expiré. Suspension des collaborateurs.", organization.getId());
            collaboratorService.suspendAllCollaborators(organization);
        }
    }

    /**
     * Récupère toutes les organisations avec un plan Pay-per-Request.
     */
    @Transactional(readOnly = true)
    public List<OrganizationDto> getOrganizationsWithPayPerRequestPlan() {
        List<Organization> organizations = organizationRepository.findAll();

        return organizations.stream()
                .filter(org -> org.getPricingPlanId() != null)
                .filter(org -> {
                    try {
                        PricingPlanDto plan = pricingPlanService.getPricingPlanById(org.getPricingPlanId());
                        return plan.getPricePerRequest() != null && plan.getMonthlyQuota() == null;
                    } catch (Exception e) {
                        log.warn("Impossible de récupérer le plan pour l'organisation {}: {}",
                                org.getId(), e.getMessage());
                        return false;
                    }
                })
                .map(organizationMapper::toDto)
                .collect(Collectors.toList());
    }

    /**
     * Initialise un nouveau cycle mensuel (jour j au jour j-1) pour une organisation.
     */
    public void initializeMonthlyPlanCycle(Organization org, PricingPlanDto plan) {
        LocalDate today = LocalDate.now();
        SubscriptionPeriodCalculator.DateRange cycle =
                SubscriptionPeriodCalculator.computeInitialMonthlyCycle(today);
        org.setBillingPeriod(BillingPeriod.MONTHLY);
        org.setSubscriptionStartDate(cycle.start());
        org.setSubscriptionEndDate(cycle.end());
        org.setMonthlyPlanStartDate(cycle.start());
        org.setMonthlyPlanEndDate(cycle.end());
        org.setMonthlyQuota(plan.getMonthlyQuota());
        log.info("Cycle mensuel initialisé pour l'organisation {}: du {} au {} (inclus)",
                org.getId(), cycle.start(), cycle.end());
    }

    /**
     * Génère une facture de clôture pour un plan mensuel.
     */
    public void generateMonthlyPlanClosureInvoice(Long organizationId, PricingPlanDto plan,
            LocalDate startDate, LocalDate endDate) {
        try {
            invoiceService.generateMonthlyPlanCycleClosureInvoice(organizationId, plan, startDate, endDate);
        } catch (Exception e) {
            log.error("Erreur lors de la génération de la facture de clôture mensuelle pour l'organisation {}: {}",
                    organizationId, e.getMessage(), e);
        }
    }

    /**
     * Génère une facture de clôture pour un plan pay-per-request.
     */
    private void generatePayPerRequestClosureInvoice(Long organizationId, Organization org, PricingPlanDto plan) {
        try {
            LocalDate startDate = org.getLastPayPerRequestInvoiceDate() != null
                    ? org.getLastPayPerRequestInvoiceDate()
                    : org.getCreatedAt().toLocalDate();
            LocalDate endDate = LocalDate.now();
            invoiceService.generatePayPerRequestClosureInvoice(organizationId, plan, startDate, endDate);
            org.setLastPayPerRequestInvoiceDate(endDate);
        } catch (Exception e) {
            log.error("Erreur lors de la génération de la facture de clôture pay-per-request pour l'organisation {}: {}",
                    organizationId, e.getMessage(), e);
        }
    }

    /**
     * Envoie un email de notification de changement de plan tarifaire.
     */
    private void sendPricingPlanChangeNotification(Organization organization, PricingPlanDto oldPlan,
            PricingPlanDto newPlan, String trialExpiresAtStr) {
        List<String> userEmails = new java.util.ArrayList<>();

        if (organization.getEmail() != null && !organization.getEmail().trim().isEmpty()) {
            userEmails.add(organization.getEmail());
        }

        try {
            List<OrganizationUser> organizationUsers = organizationUserRepository
                    .findByOrganizationId(organization.getId());
            List<String> keycloakUserIds = organizationUsers.stream()
                    .map(OrganizationUser::getKeycloakUserId)
                    .filter(id -> id != null && !id.trim().isEmpty())
                    .collect(Collectors.toList());

            // Note: getUserEmails requires KeycloakAdminService but we don't have direct access
            // The email notification uses the organization email as primary recipient
        } catch (Exception e) {
            log.warn("Erreur lors de la récupération des emails des utilisateurs: {}", e.getMessage());
        }

        String oldPlanName = oldPlan != null ? oldPlan.getName() : null;
        BigDecimal oldPlanPricePerMonth = oldPlan != null ? oldPlan.getPricePerMonth() : null;
        BigDecimal oldPlanPricePerRequest = oldPlan != null ? oldPlan.getPricePerRequest() : null;
        Integer oldPlanQuota = oldPlan != null ? oldPlan.getMonthlyQuota() : null;

        String newPlanName = newPlan != null ? newPlan.getName() : null;
        String newPlanDescription = newPlan != null ? newPlan.getDescription() : null;
        BigDecimal newPlanPricePerMonth = newPlan != null ? newPlan.getPricePerMonth() : null;
        BigDecimal newPlanPricePerRequest = newPlan != null ? newPlan.getPricePerRequest() : null;
        Integer newPlanQuota = newPlan != null ? newPlan.getMonthlyQuota() : null;
        Integer trialPeriodDays = newPlan != null ? newPlan.getTrialPeriodDays() : null;

        if (!userEmails.isEmpty()) {
            emailService.sendPricingPlanChangedEmailToMultiple(
                    userEmails,
                    organization.getName(),
                    oldPlanName,
                    oldPlanPricePerMonth,
                    oldPlanPricePerRequest,
                    oldPlanQuota,
                    newPlanName,
                    newPlanDescription,
                    newPlanPricePerMonth,
                    newPlanPricePerRequest,
                    newPlanQuota,
                    trialPeriodDays,
                    trialExpiresAtStr);
        } else {
            log.warn("Aucun email trouvé pour envoyer la notification de changement de plan à l'organisation {}",
                    organization.getId());
        }
    }
}
