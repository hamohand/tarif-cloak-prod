package com.tarif.search.controller;

import com.tarif.search.client.BackendClient;
import com.tarif.search.dto.NeighborComparisonRequest;
import com.tarif.search.dto.NeighborComparisonResponse;
import com.tarif.search.dto.QuotaCheckResponse;
import com.tarif.search.event.SearchEventPublisher;
import com.tarif.search.model.ListAnswer;
import com.tarif.search.model.Position;
import com.tarif.search.model.UsageInfo;
import com.tarif.search.service.ComparisonService;
import com.tarif.search.service.GuestTrialService;
import com.tarif.search.service.NationalLeafResolver;
import com.tarif.search.service.SearchService;
import com.tarif.search.service.SearchService.SearchLevel;
import com.tarif.search.service.ai.AiService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;

@RestController
@RequestMapping("/recherche")
@Slf4j
public class RechercheController {

    private static final String BACKEND_UNAVAILABLE_PREFIX = "BACKEND_UNAVAILABLE:";

    private final SearchService searchService;
    private final AiService aiService;
    private final BackendClient backendClient;
    private final SearchEventPublisher eventPublisher;
    private final GuestTrialService guestTrialService;
    private final NationalLeafResolver nationalLeafResolver;
    private final ComparisonService comparisonService;

    @Autowired
    public RechercheController(
            SearchService searchService,
            AiService aiService,
            BackendClient backendClient,
            SearchEventPublisher eventPublisher,
            GuestTrialService guestTrialService,
            NationalLeafResolver nationalLeafResolver,
            ComparisonService comparisonService) {
        this.searchService = searchService;
        this.aiService = aiService;
        this.backendClient = backendClient;
        this.eventPublisher = eventPublisher;
        this.guestTrialService = guestTrialService;
        this.nationalLeafResolver = nationalLeafResolver;
        this.comparisonService = comparisonService;
    }

    public RechercheController(
            SearchService searchService,
            AiService aiService,
            BackendClient backendClient,
            SearchEventPublisher eventPublisher,
            GuestTrialService guestTrialService) {
        this(searchService, aiService, backendClient, eventPublisher, guestTrialService, null, null);
    }

    @GetMapping(value = "/sections", produces = "application/json")
    public List<Position> reponseSections(
            @RequestParam String termeRecherche,
            @RequestParam(required = false, defaultValue = "DZ") String zone,
            HttpServletRequest request,
            HttpServletResponse response) {
        return executeSearch(termeRecherche, SearchLevel.SECTIONS, zone, "/recherche/sections", request, response);
    }

    @GetMapping(value = "/chapitres", produces = "application/json")
    public List<Position> reponseChapitres(
            @RequestParam String termeRecherche,
            @RequestParam(required = false, defaultValue = "DZ") String zone,
            HttpServletRequest request,
            HttpServletResponse response) {
        return executeSearch(termeRecherche, SearchLevel.CHAPITRES, zone, "/recherche/chapitres", request, response);
    }

    @GetMapping(value = "/positions4", produces = "application/json")
    public List<Position> reponsePositions4(
            @RequestParam String termeRecherche,
            @RequestParam(required = false, defaultValue = "DZ") String zone,
            HttpServletRequest request,
            HttpServletResponse response) {
        return executeSearch(termeRecherche, SearchLevel.POSITIONS4, zone, "/recherche/positions4", request, response);
    }

    @GetMapping(value = "/positions6", produces = "application/json")
    public List<Position> reponsePositions6(
            @RequestParam String termeRecherche,
            @RequestParam(required = false, defaultValue = "DZ") String zone,
            @RequestParam(required = false) String format,
            HttpServletRequest request,
            HttpServletResponse response) {
        List<Position> result = executeSearch(termeRecherche, SearchLevel.POSITIONS6, zone, "/recherche/positions6", request, response);
        return toListFormatIfRequested(result, format, zone, false, termeRecherche);
    }

    public List<Position> reponsePositions6(
            String termeRecherche,
            String zone,
            HttpServletRequest request,
            HttpServletResponse response) {
        return reponsePositions6(termeRecherche, zone, null, request, response);
    }

    @GetMapping(value = {"/positions10", "/positions-nationales"}, produces = "application/json")
    public List<Position> reponsePositions10(
            @RequestParam String termeRecherche,
            @RequestParam(required = false, defaultValue = "DZ") String zone,
            @RequestParam(required = false) String format,
            HttpServletRequest request,
            HttpServletResponse response) {
        List<Position> result = executeSearch(termeRecherche, SearchLevel.POSITIONS10, zone, "/recherche/positions10", request, response);
        return toListFormatIfRequested(result, format, zone, true, termeRecherche);
    }

    private List<Position> toListFormatIfRequested(List<Position> result, String format, String zone,
                                                   boolean national, String termeRecherche) {
        if (!"liste".equalsIgnoreCase(format) || nationalLeafResolver == null || result == null || result.isEmpty()) {
            return result;
        }
        try {
            List<ListAnswer> answers = nationalLeafResolver.answerAll(result, zone, national);
            return answers.isEmpty() ? result : new ArrayList<>(answers);
        } catch (Exception e) {
            log.warn("Format liste ignoré pour '{}': {}", termeRecherche, e.getMessage());
            return result;
        }
    }

    @GetMapping(value = "/guest-quota", produces = "application/json")
    public ResponseEntity<GuestTrialService.TrialStatus> getGuestQuota(HttpServletRequest request) {
        return ResponseEntity.ok(guestTrialService.peekStatus(extractClientIp(request)));
    }

    /**
     * Contre-vérification comparative (« Comparer avec les codes voisins »).
     * Réservée aux comptes connectés, facturée selon {@code credits.compare}.
     */
    @PostMapping(value = "/comparer", consumes = "application/json", produces = "application/json")
    public NeighborComparisonResponse comparerCodesVoisins(
            @RequestBody NeighborComparisonRequest body,
            HttpServletRequest request) {
        String currentUserId = getCurrentUserId();
        String authHeader = getAuthorizationHeader();
        if (currentUserId == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                    "Créez un compte gratuit ou connectez-vous pour comparer avec les codes voisins.");
        }
        if (body == null || body.getTermeRecherche() == null || body.getTermeRecherche().isBlank()
                || body.getCodesRetenus() == null || body.getCodesRetenus().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "La désignation et au moins un code retenu sont requis pour la comparaison.");
        }
        if (comparisonService == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Service de comparaison temporairement indisponible.");
        }

        String terme = body.getTermeRecherche().trim();
        String zone = (body.getZone() == null || body.getZone().isBlank()) ? "DZ" : body.getZone().trim();
        String clientIp = extractClientIp(request);
        log.info("Requête /recherche/comparer pour '{}' (zone: {}, {} code(s) retenu(s))",
                terme, zone, body.getCodesRetenus().size());

        boolean executed = false;
        QuotaCheckResponse quotaCheck = null;
        try {
            quotaCheck = checkQuota("/recherche/comparer");
            NeighborComparisonResponse result = comparisonService.compare(terme, zone, body.getCodesRetenus());
            executed = true;
            return result;
        } catch (QuotaExceededException e) {
            log.warn("Quota dépassé sur /recherche/comparer : {}", e.getMessage());
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, e.getMessage());
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            log.error("Erreur lors de la comparaison avec les codes voisins : {}", e.getMessage(), e);
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                    "Erreur lors de l'analyse comparative. Veuillez réessayer.");
        } finally {
            if (executed) {
                publishSearchEvent("/recherche/comparer", terme, quotaCheck, currentUserId, clientIp, authHeader);
            }
            aiService.clearCurrentUsage();
        }
    }

    private List<Position> executeSearch(
            String termeRecherche,
            SearchLevel level,
            String zone,
            String endpoint,
            HttpServletRequest request,
            HttpServletResponse response) {
        log.info("Requête {} pour '{}' (zone: {})", endpoint, termeRecherche, zone);
        boolean searchExecuted = false;
        QuotaCheckResponse quotaCheck = null;
        String currentUserId = getCurrentUserId();
        String authHeader = getAuthorizationHeader();
        boolean isAuthenticated = currentUserId != null;
        String clientIp = extractClientIp(request);

        try {
            if (isAuthenticated) {
                quotaCheck = checkQuota(endpoint);
            } else {
                if (level != SearchLevel.POSITIONS6 && level != SearchLevel.POSITIONS10) {
                    throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentification requise.");
                }
                GuestTrialService.TrialStatus trial = guestTrialService.tryConsumeTrial(clientIp);
                if (!trial.allowed()) {
                    throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, trial.reason());
                }
                if (response != null) {
                    response.setHeader("X-Guest-Trials-Remaining", String.valueOf(trial.remaining()));
                    response.setHeader("X-Guest-Search-Pass", guestTrialService.issueEnrichmentPass(clientIp));
                }
            }

            List<Position> result = searchService.search(termeRecherche, level, zone);
            Exception technicalError = searchService.getAndClearLastTechnicalError();
            if ((result == null || result.isEmpty()) && technicalError != null) {
                log.error("Moteur IA indisponible lors de la recherche '{}': {}", termeRecherche, technicalError.getMessage());
                throw new ResponseStatusException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        buildAiUnavailableMessage(technicalError));
            }
            searchExecuted = true;

            return result != null ? result : new ArrayList<>();

        } catch (QuotaExceededException e) {
            log.warn("Quota dépassé: {}", e.getMessage());
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, e.getMessage());
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            log.error("Erreur lors de la recherche: {}", e.getMessage(), e);
            return new ArrayList<>();
        } finally {
            searchService.clearLastTechnicalError();
            if (searchExecuted) {
                publishSearchEvent(endpoint, termeRecherche, quotaCheck, currentUserId, clientIp, authHeader);
            }
            aiService.clearCurrentUsage();
        }
    }

    private String buildAiUnavailableMessage(Exception technicalError) {
        String raw = technicalError != null && technicalError.getMessage() != null
                ? technicalError.getMessage()
                : "";
        String lower = raw.toLowerCase();
        if (lower.contains("model") && lower.contains("not found")) {
            return "Moteur IA indisponible : le modèle configuré est introuvable sur le serveur Ollama. Vérifiez OLLAMA_MODEL ou téléchargez le modèle.";
        }
        if (lower.contains("401") || lower.contains("403") || lower.contains("unauthorized") || lower.contains("invalid_api_key")) {
            return "Moteur IA indisponible : clé API manquante ou invalide auprès du fournisseur d'IA.";
        }
        if (lower.contains("402") || lower.contains("410") || lower.contains("insufficient_quota")) {
            return "Moteur IA indisponible : modèle cloud non disponible ou crédit fournisseur épuisé.";
        }
        if (lower.contains("timed out") || lower.contains("timeout")) {
            return "Moteur IA indisponible : délai de réponse dépassé (modèle trop lourd pour ce matériel ou serveur surchargé).";
        }
        if (lower.contains("connection refused") || lower.contains("connect") || lower.contains("unreachable")) {
            return "Moteur IA indisponible : impossible de joindre le service d'IA.";
        }
        return "Moteur IA temporairement indisponible. Vérifiez la configuration du fournisseur d'IA.";
    }

    private QuotaCheckResponse checkQuota(String endpoint) {
        String authHeader = getAuthorizationHeader();
        QuotaCheckResponse response = backendClient.checkQuota(authHeader, endpoint, 1);

        if (response == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Service de vérification des quotas temporairement indisponible.");
        }

        if (!response.isCanSearch()) {
            String message = response.getMessage();
            if (message != null && message.startsWith(BACKEND_UNAVAILABLE_PREFIX)) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                        message.substring(BACKEND_UNAVAILABLE_PREFIX.length()).trim());
            }
            throw new QuotaExceededException(message != null ? message : "Quota dépassé");
        }

        log.debug("Quota OK - Usage: {}/{}", response.getCurrentUsage(), response.getMonthlyQuota());
        return response;
    }

    private void publishSearchEvent(String endpoint, String searchTerm, QuotaCheckResponse quotaCheck,
                                    String userId, String clientIp, String authHeader) {
        try {
            UsageInfo usageInfo = aiService.getCurrentUsage();
            if (usageInfo == null) {
                return;
            }
            String effectiveUserId = userId != null ? userId : "guest:" + clientIp;
            Long organizationId = (userId != null && quotaCheck != null) ? quotaCheck.getOrganizationId() : null;
            Double cost = userId != null
                    ? determineCost(quotaCheck, usageInfo)
                    : usageInfo.getCostUsd();

            eventPublisher.publishSearchCompleted(
                    effectiveUserId,
                    organizationId,
                    endpoint,
                    searchTerm,
                    usageInfo.getTokens(),
                    cost,
                    authHeader
            );
        } catch (Exception e) {
            log.warn("Erreur publication événement (non bloquant): {}", e.getMessage());
        }
    }

    private Double determineCost(QuotaCheckResponse quotaCheck, UsageInfo usageInfo) {
        if (quotaCheck == null) {
            return null;
        }

        // Si quota dépassé et pay-per-request disponible
        if (!quotaCheck.isQuotaOk() && quotaCheck.isCanUsePayPerRequest()) {
            return quotaCheck.getPayPerRequestPrice() != null
                    ? quotaCheck.getPayPerRequestPrice().doubleValue()
                    : usageInfo.getCostUsd();
        }

        // Plan mensuel standard : pas de facturation par requête
        return null;
    }

    private String getCurrentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof Jwt jwt) {
            return jwt.getClaimAsString("sub");
        }
        return null;
    }

    private String getAuthorizationHeader() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof Jwt jwt) {
            return "Bearer " + jwt.getTokenValue();
        }
        return "";
    }

    private String extractClientIp(HttpServletRequest request) {
        if (request == null) return "unknown";
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            return xff.split(",")[0].trim();
        }
        String realIp = request.getHeader("X-Real-IP");
        if (realIp != null && !realIp.isBlank()) {
            return realIp.trim();
        }
        return request.getRemoteAddr() != null ? request.getRemoteAddr() : "unknown";
    }

    public static class QuotaExceededException extends RuntimeException {
        public QuotaExceededException(String message) {
            super(message);
        }
    }
}
