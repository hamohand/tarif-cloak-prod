package com.muhend.backend.codesearch.controller;

import com.muhend.backend.codesearch.model.DecodeResult;
import com.muhend.backend.codesearch.model.Hs6ComparisonResult;
import com.muhend.backend.codesearch.service.GuestDecodeQuotaService;
import com.muhend.backend.codesearch.service.TariffDecodeService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Recherche inverse nationale multi-zones (P10 DZ / NC8 EU) :
 * à partir d'un code (2, 4, 6, 8 ou 10 chiffres), retourne la hiérarchie complète
 * et les données réglementaires officielles.
 * Pure requête SQL gratuite (sans IA ni consommation de crédits).
 * Visiteurs non connectés limités à un aperçu découverte ; illimité sur compte connecté.
 *
 * Route Traefik : /api/decode-p10 -> backend:/decode-p10
 */
@RestController
@RequestMapping("/decode-p10")
@RequiredArgsConstructor
@Slf4j
public class DecodeP10Controller {

    private final TariffDecodeService tariffDecodeService;
    private final GuestDecodeQuotaService guestDecodeQuotaService;

    @GetMapping(value = "/guest-quota", produces = "application/json")
    public ResponseEntity<GuestDecodeQuotaService.DecodeQuotaStatus> getGuestQuota(HttpServletRequest request) {
        if (GuestDecodeQuotaService.isAuthenticatedUser()) {
            return ResponseEntity.ok(new GuestDecodeQuotaService.DecodeQuotaStatus(true, -1, -1, null));
        }
        return ResponseEntity.ok(guestDecodeQuotaService.peekStatus(GuestDecodeQuotaService.extractClientIp(request)));
    }

    @GetMapping(produces = "application/json")
    public ResponseEntity<DecodeResult> decodeCode(
            @RequestParam String code,
            @RequestParam(required = false, defaultValue = "DZ") String zone,
            HttpServletRequest request,
            HttpServletResponse response) {
        tariffDecodeService.checkRateLimit(GuestDecodeQuotaService.extractClientIp(request));
        guestDecodeQuotaService.enforceGuestAccess(request, response);
        return ResponseEntity.ok(tariffDecodeService.decode(code, zone, true));
    }

    @GetMapping(value = "/compare", produces = "application/json")
    public ResponseEntity<Hs6ComparisonResult> compareHs6(
            @RequestParam String code,
            HttpServletRequest request,
            HttpServletResponse response) {
        tariffDecodeService.checkRateLimit(GuestDecodeQuotaService.extractClientIp(request));
        guestDecodeQuotaService.enforceGuestAccess(request, response);
        return ResponseEntity.ok(tariffDecodeService.compareHs6(code));
    }

    /** Nombre maximal de codes par appel de décodage par liste. */
    public static final int MAX_BATCH_CODES = 200;

    /**
     * Décodage par liste de codes (comptes connectés uniquement, gratuit).
     * ref = HS6 (2-6 chiffres), DZ (P10), EU (NC8) ou COMPARE (concordance HS6 DZ/UE).
     * Un code invalide ou introuvable n'interrompt pas la liste : son erreur est renvoyée dans l'élément.
     */
    @PostMapping(value = "/batch", consumes = "application/json", produces = "application/json")
    public ResponseEntity<List<DecodeBatchItem>> decodeBatch(
            @RequestBody DecodeBatchRequest body,
            HttpServletRequest request) {
        if (!GuestDecodeQuotaService.isAuthenticatedUser()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                    "Le décodage par liste est réservé aux comptes connectés.");
        }
        List<String> codes = body == null || body.codes() == null ? List.of() : body.codes().stream()
                .filter(c -> c != null && !c.isBlank())
                .map(String::trim)
                .toList();
        if (codes.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La liste de codes est vide.");
        }
        if (codes.size() > MAX_BATCH_CODES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Maximum " + MAX_BATCH_CODES + " codes par liste (" + codes.size() + " reçus).");
        }
        String ref = body.ref() == null ? "DZ" : body.ref().trim().toUpperCase(Locale.ROOT);
        if (!List.of("HS6", "DZ", "EU", "COMPARE").contains(ref)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Référentiel inconnu : " + body.ref());
        }
        tariffDecodeService.checkRateLimit(GuestDecodeQuotaService.extractClientIp(request));

        List<DecodeBatchItem> items = new ArrayList<>(codes.size());
        for (String code : codes) {
            items.add(decodeOne(ref, code));
        }
        return ResponseEntity.ok(items);
    }

    private DecodeBatchItem decodeOne(String ref, String code) {
        try {
            String digits = code.replaceAll("[^0-9]", "");
            return switch (ref) {
                case "HS6" -> new DecodeBatchItem(code, tariffDecodeService.decode(code, "DZ", false), null, null);
                case "COMPARE" -> new DecodeBatchItem(code, null, tariffDecodeService.compareHs6(code), null);
                default -> {
                    // Même règle que le décodeur unitaire : 8 chiffres = NC8 UE, 10 chiffres = P10 DZ.
                    String zone = digits.length() == 8 ? "EU" : (digits.length() == 10 ? "DZ" : ref);
                    yield new DecodeBatchItem(code, tariffDecodeService.decode(code, zone, true), null, null);
                }
            };
        } catch (ResponseStatusException e) {
            String reason = e.getReason() != null ? e.getReason() : "Code invalide ou introuvable.";
            return new DecodeBatchItem(code, null, null, reason);
        } catch (RuntimeException e) {
            log.warn("Décodage par liste - erreur sur le code {} : {}", code, e.getMessage());
            return new DecodeBatchItem(code, null, null, "Erreur lors du décodage de ce code.");
        }
    }

    public record DecodeBatchRequest(String ref, List<String> codes) {
    }

    public record DecodeBatchItem(String input, DecodeResult result, Hs6ComparisonResult comparison, String error) {
    }
}
