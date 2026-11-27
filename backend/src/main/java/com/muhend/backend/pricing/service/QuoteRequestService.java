package com.muhend.backend.pricing.service;

import com.muhend.backend.organization.dto.ActivatePlanRequest;
import com.muhend.backend.organization.dto.OrganizationDto;
import com.muhend.backend.organization.model.BillingPeriod;
import com.muhend.backend.organization.repository.OrganizationRepository;
import com.muhend.backend.organization.service.PlanChangeService;
import com.muhend.backend.pricing.dto.CreateQuoteRequestDto;
import com.muhend.backend.pricing.dto.PricingPlanDto;
import com.muhend.backend.pricing.dto.QuoteRequestDto;
import com.muhend.backend.pricing.dto.UpdateQuoteRequestDto;
import com.muhend.backend.pricing.model.QuoteRequest;
import com.muhend.backend.pricing.repository.QuoteRequestRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.Year;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Service pour gérer les demandes de devis et d'activation par virement.
 */
@Service
@Slf4j
public class QuoteRequestService {

    private static final DateTimeFormatter FR_DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final QuoteRequestRepository quoteRequestRepository;
    private final PricingPlanService pricingPlanService;
    private final OrganizationRepository organizationRepository;
    private final PlanChangeService planChangeService;

    @Autowired
    public QuoteRequestService(
            QuoteRequestRepository quoteRequestRepository,
            PricingPlanService pricingPlanService,
            OrganizationRepository organizationRepository,
            PlanChangeService planChangeService) {
        this.quoteRequestRepository = quoteRequestRepository;
        this.pricingPlanService = pricingPlanService;
        this.organizationRepository = organizationRepository;
        this.planChangeService = planChangeService;
    }

    /**
     * Crée une nouvelle demande de devis ou d'activation par virement.
     */
    @Transactional
    public QuoteRequestDto createQuoteRequest(CreateQuoteRequestDto dto) {
        QuoteRequest quoteRequest = new QuoteRequest();
        quoteRequest.setOrganizationId(dto.getOrganizationId());
        quoteRequest.setContactName(dto.getContactName());
        quoteRequest.setContactEmail(dto.getContactEmail());
        quoteRequest.setMessage(dto.getMessage());
        quoteRequest.setStatus(QuoteRequest.QuoteStatus.PENDING);

        PricingPlanDto resolvedPlan = null;
        if (dto.getPricingPlanId() != null) {
            resolvedPlan = pricingPlanService.getPricingPlanById(dto.getPricingPlanId());
            BillingPeriod period = dto.getBillingPeriod() != null ? dto.getBillingPeriod() : BillingPeriod.MONTHLY;
            BigDecimal amount = (period == BillingPeriod.ANNUAL && resolvedPlan.getPricePerYear() != null)
                    ? resolvedPlan.getPricePerYear()
                    : resolvedPlan.getPricePerMonth();
            quoteRequest.setPricingPlanId(resolvedPlan.getId());
            quoteRequest.setBillingPeriod(period);
            quoteRequest.setAmount(amount);
            quoteRequest.setCurrency(resolvedPlan.getCurrency());
        }

        QuoteRequest saved = quoteRequestRepository.save(quoteRequest);

        if (saved.getPricingPlanId() != null && (saved.getPaymentReference() == null || saved.getPaymentReference().isBlank())) {
            String reference = String.format("TCI-%d-%04d", Year.now().getValue(), saved.getId());
            saved.setPaymentReference(reference);
            saved = quoteRequestRepository.save(saved);
        }

        log.info("Nouvelle demande créée: id={}, organizationId={}, planId={}, billingPeriod={}, ref={}",
                saved.getId(), saved.getOrganizationId(), saved.getPricingPlanId(),
                saved.getBillingPeriod(), saved.getPaymentReference());

        return toDto(saved, resolvedPlan);
    }

    /**
     * Récupère toutes les demandes d'une organisation.
     */
    @Transactional(readOnly = true)
    public List<QuoteRequestDto> getQuoteRequestsByOrganization(Long organizationId) {
        List<QuoteRequest> requests = quoteRequestRepository.findByOrganizationIdOrderByCreatedAtDesc(organizationId);
        return requests.stream()
                .map(r -> toDto(r, null))
                .collect(Collectors.toList());
    }

    /**
     * Récupère toutes les demandes (pour les admins).
     */
    @Transactional(readOnly = true)
    public List<QuoteRequestDto> getAllQuoteRequests() {
        return getQuoteRequests(null, null);
    }

    /**
     * Récupère les demandes par statut.
     */
    @Transactional(readOnly = true)
    public List<QuoteRequestDto> getQuoteRequestsByStatus(QuoteRequest.QuoteStatus status) {
        return getQuoteRequests(null, status);
    }

    /**
     * Récupère les demandes filtrées par type (QUOTE / ACTIVATION) et/ou par statut.
     */
    @Transactional(readOnly = true)
    public List<QuoteRequestDto> getQuoteRequests(String type, QuoteRequest.QuoteStatus status) {
        String normalizedType = type != null ? type.trim().toUpperCase() : "";
        List<QuoteRequest> requests;
        if ("ACTIVATION".equals(normalizedType)) {
            requests = status != null
                    ? quoteRequestRepository.findByStatusAndPricingPlanIdIsNotNullOrderByCreatedAtDesc(status)
                    : quoteRequestRepository.findByPricingPlanIdIsNotNullOrderByCreatedAtDesc();
        } else if ("QUOTE".equals(normalizedType)) {
            requests = status != null
                    ? quoteRequestRepository.findByStatusAndPricingPlanIdIsNullOrderByCreatedAtDesc(status)
                    : quoteRequestRepository.findByPricingPlanIdIsNullOrderByCreatedAtDesc();
        } else {
            requests = status != null
                    ? quoteRequestRepository.findByStatusOrderByCreatedAtDesc(status)
                    : quoteRequestRepository.findAllByOrderByCreatedAtDesc();
        }
        return requests.stream()
                .map(r -> toDto(r, null))
                .collect(Collectors.toList());
    }

    /**
     * Retourne le nombre de demandes en attente séparé par boîte admin (devis vs activations).
     */
    @Transactional(readOnly = true)
    public Map<String, Long> getPendingCounts() {
        long quotePending = quoteRequestRepository.countByStatusAndPricingPlanIdIsNull(QuoteRequest.QuoteStatus.PENDING);
        long activationPending = quoteRequestRepository.countByStatusAndPricingPlanIdIsNotNull(QuoteRequest.QuoteStatus.PENDING);
        return Map.of(
                "quoteRequestsPending", quotePending,
                "activationRequestsPending", activationPending
        );
    }

    /**
     * Récupère une demande par ID.
     */
    @Transactional(readOnly = true)
    public QuoteRequestDto getQuoteRequestById(Long id) {
        QuoteRequest quoteRequest = quoteRequestRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Demande non trouvée: " + id));
        return toDto(quoteRequest, null);
    }

    /**
     * Met à jour une demande (admin uniquement).
     */
    @Transactional
    public QuoteRequestDto updateQuoteRequest(Long id, UpdateQuoteRequestDto dto) {
        QuoteRequest quoteRequest = quoteRequestRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Demande non trouvée: " + id));

        if (dto.getStatus() != null) {
            quoteRequest.setStatus(dto.getStatus());
            if (dto.getStatus() == QuoteRequest.QuoteStatus.RESPONDED && quoteRequest.getRespondedAt() == null) {
                quoteRequest.setRespondedAt(LocalDateTime.now());
            }
        }

        if (dto.getAdminNotes() != null) {
            quoteRequest.setAdminNotes(dto.getAdminNotes());
        }

        QuoteRequest saved = quoteRequestRepository.save(quoteRequest);
        log.info("Demande mise à jour: id={}, status={}", saved.getId(), saved.getStatus());

        return toDto(saved, null);
    }

    /**
     * Active en 1 clic (ou via API) le plan associé à une demande d'activation par virement.
     */
    @Transactional
    public QuoteRequestDto activateFromQuoteRequest(Long id, ActivatePlanRequest request) {
        QuoteRequest quoteRequest = quoteRequestRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Demande non trouvée: " + id));

        if (quoteRequest.getOrganizationId() == null) {
            throw new IllegalStateException("Impossible d'activer un plan : cette demande n'est rattachée à aucune organisation.");
        }

        Long planId = (request != null && request.getPricingPlanId() != null)
                ? request.getPricingPlanId()
                : quoteRequest.getPricingPlanId();
        if (planId == null) {
            throw new IllegalArgumentException("Aucun plan tarifaire associé à cette demande.");
        }

        BillingPeriod period = (request != null && request.getBillingPeriod() != null)
                ? request.getBillingPeriod()
                : (quoteRequest.getBillingPeriod() != null ? quoteRequest.getBillingPeriod() : BillingPeriod.MONTHLY);

        String reference = (request != null && request.getPaymentReference() != null && !request.getPaymentReference().isBlank())
                ? request.getPaymentReference().trim()
                : quoteRequest.getPaymentReference();

        OrganizationDto activatedOrg = planChangeService.activatePlan(
                quoteRequest.getOrganizationId(),
                planId,
                period,
                request != null ? request.getStartDate() : null,
                request != null && Boolean.TRUE.equals(request.getExtendFromCurrentEndDate()),
                reference);

        LocalDateTime now = LocalDateTime.now();
        quoteRequest.setPricingPlanId(planId);
        quoteRequest.setBillingPeriod(period);
        quoteRequest.setActivatedAt(now);
        quoteRequest.setActivatedStartDate(activatedOrg.getSubscriptionStartDate());
        quoteRequest.setActivatedEndDate(activatedOrg.getSubscriptionEndDate());
        quoteRequest.setStatus(QuoteRequest.QuoteStatus.RESPONDED);
        if (quoteRequest.getRespondedAt() == null) {
            quoteRequest.setRespondedAt(now);
        }

        String periodSummary = String.format(
                "Plan activé (%s) du %s au %s inclus%s.",
                period.getFrenchLabel(),
                activatedOrg.getSubscriptionStartDate() != null ? activatedOrg.getSubscriptionStartDate().format(FR_DATE) : "-",
                activatedOrg.getSubscriptionEndDate() != null ? activatedOrg.getSubscriptionEndDate().format(FR_DATE) : "-",
                reference != null ? " — Réf: " + reference : "");

        StringBuilder notesBuilder = new StringBuilder();
        if (request != null && request.getAdminNotes() != null && !request.getAdminNotes().isBlank()) {
            notesBuilder.append(request.getAdminNotes().trim()).append("\n");
        } else if (quoteRequest.getAdminNotes() != null && !quoteRequest.getAdminNotes().isBlank()) {
            notesBuilder.append(quoteRequest.getAdminNotes().trim()).append("\n");
        }
        notesBuilder.append(periodSummary);
        quoteRequest.setAdminNotes(notesBuilder.toString());

        QuoteRequest saved = quoteRequestRepository.save(quoteRequest);
        log.info("Demande #{} activée pour l'organisation {}: {} -> {}",
                saved.getId(), saved.getOrganizationId(), saved.getActivatedStartDate(), saved.getActivatedEndDate());

        return toDto(saved, null);
    }

    private QuoteRequestDto toDto(QuoteRequest quoteRequest, PricingPlanDto preloadedPlan) {
        QuoteRequestDto dto = new QuoteRequestDto();
        dto.setId(quoteRequest.getId());
        dto.setOrganizationId(quoteRequest.getOrganizationId());
        dto.setContactName(quoteRequest.getContactName());
        dto.setContactEmail(quoteRequest.getContactEmail());
        dto.setMessage(quoteRequest.getMessage());
        dto.setStatus(quoteRequest.getStatus());
        dto.setAdminNotes(quoteRequest.getAdminNotes());
        dto.setPricingPlanId(quoteRequest.getPricingPlanId());
        dto.setBillingPeriod(quoteRequest.getBillingPeriod());
        dto.setAmount(quoteRequest.getAmount());
        dto.setCurrency(quoteRequest.getCurrency());
        dto.setPaymentReference(quoteRequest.getPaymentReference());
        dto.setActivatedAt(quoteRequest.getActivatedAt());
        dto.setActivatedStartDate(quoteRequest.getActivatedStartDate());
        dto.setActivatedEndDate(quoteRequest.getActivatedEndDate());
        dto.setCreatedAt(quoteRequest.getCreatedAt());
        dto.setUpdatedAt(quoteRequest.getUpdatedAt());
        dto.setRespondedAt(quoteRequest.getRespondedAt());

        if (preloadedPlan != null) {
            dto.setPricingPlanName(preloadedPlan.getName());
        } else if (quoteRequest.getPricingPlanId() != null && pricingPlanService != null) {
            try {
                PricingPlanDto plan = pricingPlanService.getPricingPlanById(quoteRequest.getPricingPlanId());
                if (plan != null) {
                    dto.setPricingPlanName(plan.getName());
                }
            } catch (Exception e) {
                log.debug("Plan {} introuvable pour demande {}", quoteRequest.getPricingPlanId(), quoteRequest.getId());
            }
        }

        if (quoteRequest.getOrganizationId() != null && organizationRepository != null) {
            try {
                organizationRepository.findById(quoteRequest.getOrganizationId()).ifPresent(org -> {
                    dto.setOrganizationName(org.getName());
                    dto.setOrganizationCurrentEndDate(
                            org.getSubscriptionEndDate() != null
                                    ? org.getSubscriptionEndDate()
                                    : org.getMonthlyPlanEndDate());
                });
            } catch (Exception e) {
                log.debug("Organisation {} introuvable pour demande {}", quoteRequest.getOrganizationId(), quoteRequest.getId());
            }
        }

        return dto;
    }
}
