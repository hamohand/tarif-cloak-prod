package com.muhend.backend.internal.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.muhend.backend.internal.dto.QuotaCheckResponse;
import com.muhend.backend.internal.event.SearchCompletedEvent;
import com.muhend.backend.organization.dto.OrganizationMapper;
import com.muhend.backend.organization.exception.UserNotAssociatedException;
import com.muhend.backend.organization.model.Organization;
import com.muhend.backend.organization.repository.OrganizationRepository;
import com.muhend.backend.organization.service.OrganizationService;
import com.muhend.backend.organization.service.PlanChangeService;
import com.muhend.backend.usage.service.UsageLogService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Contrôleur pour les endpoints internes utilisés par les micro-services.
 * Ces endpoints ne sont pas exposés aux clients externes.
 */
@RestController
@RequestMapping("/internal")
@RequiredArgsConstructor
@Slf4j
public class InternalController {

    private final OrganizationService organizationService;
    private final OrganizationRepository organizationRepository;
    private final OrganizationMapper organizationMapper;
    private final PlanChangeService planChangeService;
    private final UsageLogService usageLogService;

    /**
     * Vérifie le quota de l'utilisateur courant.
     * Utilisé par le search-service avant chaque recherche ou soumission de batch.
     */
    @GetMapping("/quota-check")
    public ResponseEntity<QuotaCheckResponse> checkQuota(
            @RequestParam(required = false) String endpoint,
            @RequestParam(required = false, defaultValue = "1") int itemCount) {
        try {
            String userId = getCurrentUserId();
            if (userId == null) {
                return ResponseEntity.ok(QuotaCheckResponse.builder()
                        .canSearch(false)
                        .message("Utilisateur non authentifié")
                        .build());
            }

            // Récupérer l'organisation
            Long organizationId;
            try {
                organizationId = organizationService.getOrganizationIdByUserId(userId);
            } catch (UserNotAssociatedException e) {
                return ResponseEntity.ok(QuotaCheckResponse.builder()
                        .canSearch(false)
                        .message("Utilisateur non associé à une organisation")
                        .build());
            }

            Organization organization = organizationRepository.findById(organizationId).orElse(null);
            if (organization == null) {
                return ResponseEntity.ok(QuotaCheckResponse.builder()
                        .canSearch(false)
                        .message("Organisation introuvable")
                        .build());
            }

            int safeCount = Math.max(1, itemCount);
            int requiredCredits = (endpoint != null && !endpoint.isBlank())
                    ? organizationMapper.computeCreditsForEndpoint(endpoint, safeCount)
                    : safeCount;

            QuotaCheckResponse response = planChangeService.checkOrganizationQuota(organization, requiredCredits);
            log.debug("Quota check pour org {} (endpoint={}, itemCount={}, required={}): canSearch={}",
                    organizationId, endpoint, safeCount, requiredCredits, response.isCanSearch());

            return ResponseEntity.ok(response);

        } catch (Exception e) {
            log.error("Erreur lors de la vérification du quota: {}", e.getMessage());
            return ResponseEntity.ok(QuotaCheckResponse.builder()
                    .canSearch(false)
                    .message("Erreur lors de la vérification du quota: " + e.getMessage())
                    .build());
        }
    }

    /**
     * Enregistre une consommation de recherche par appel HTTP direct (mode local sans RabbitMQ).
     */
    @PostMapping("/usage")
    public ResponseEntity<Void> recordUsage(@RequestBody SearchCompletedEvent event) {
        String userId = getCurrentUserId();
        if (userId == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        try {
            Long organizationId = organizationService.getOrganizationIdByUserId(userId);
            int safeCount = (event.getItemCount() != null && event.getItemCount() > 0) ? event.getItemCount() : 1;
            int creditsCharged = organizationMapper.computeCreditsForEndpoint(event.getEndpoint(), safeCount);
            usageLogService.logUsage(
                    userId,
                    organizationId,
                    event.getEndpoint(),
                    event.getSearchTerm(),
                    event.getTokensUsed(),
                    event.getCost(),
                    creditsCharged
            );
            return ResponseEntity.noContent().build();
        } catch (UserNotAssociatedException e) {
            log.warn("Impossible d'enregistrer la consommation HTTP pour {} : aucune organisation", userId);
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
    }

    private String getCurrentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof Jwt jwt) {
            return jwt.getClaimAsString("sub");
        }
        return null;
    }
}
