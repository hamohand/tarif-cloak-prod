package com.tarif.search.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tarif.search.config.CacheConfig;
import com.tarif.search.dto.NeighborAlternative;
import com.tarif.search.dto.NeighborComparisonResponse;
import com.tarif.search.dto.RetainedCodeSummary;
import com.tarif.search.model.Chapitre;
import com.tarif.search.service.ai.AiService;
import com.tarif.search.service.ai.JsonUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Contre-vérification comparative (« Comparer avec les codes voisins ») en 2 temps :
 * <ol>
 *   <li>Temps 1 : l'IA propose jusqu'à 3 codes SH6 concurrents dans toute la nomenclature.</li>
 *   <li>Validation serveur : chaque SH6 proposé est vérifié dans notre base (les codes absents sont rejetés).</li>
 *   <li>Temps 2 : le serveur assemble les libellés officiels et les notes légales de chapitres et sections,
 *       puis l'IA rédige en français la comparaison appuyée uniquement sur ces textes et les RGI.</li>
 * </ol>
 * Le code retenu n'est jamais remplacé automatiquement : si une alternative est jugée aussi plausible
 * ou plus plausible, le statut global passe à {@code A_VERIFIER}.
 */
@Service
@Slf4j
public class ComparisonService {

    private static final int MAX_CANDIDATES = 3;
    private static final int MAX_TOKENS_STEP1 = 400;
    private static final int MAX_TOKENS_STEP2 = 1600;
    private static final String MSG_NO_ALTERNATIVE = "Aucun code voisin crédible trouvé.";

    private final AiService aiService;
    private final SectionService sectionService;
    private final ChapitreService chapitreService;
    private final Position4Service position4Service;
    private final Position6DzService position6DzService;
    private final TariffPositionService tariffPositionService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public ComparisonService(
            AiService aiService,
            SectionService sectionService,
            ChapitreService chapitreService,
            Position4Service position4Service,
            Position6DzService position6DzService,
            TariffPositionService tariffPositionService) {
        this.aiService = aiService;
        this.sectionService = sectionService;
        this.chapitreService = chapitreService;
        this.position4Service = position4Service;
        this.position6DzService = position6DzService;
        this.tariffPositionService = tariffPositionService;
    }

    public String buildCacheKey(String termeRecherche, String zone, List<String> codesRetenus) {
        String normZone = normalizeZone(zone);
        String normTerm = termeRecherche == null ? "" : termeRecherche.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        String normCodes = normalizeRetainedCodes(codesRetenus).stream()
                .sorted()
                .collect(Collectors.joining(","));
        return normZone + ":" + normTerm + ":" + normCodes;
    }

    @Cacheable(
            value = CacheConfig.AI_COMPARISON_RESULTS_CACHE,
            key = "#root.target.buildCacheKey(#termeRecherche, #zone, #codesRetenus)",
            unless = "#result == null"
    )
    public NeighborComparisonResponse compare(String termeRecherche, String zone, List<String> codesRetenus) {
        long startMs = System.currentTimeMillis();
        String normZone = normalizeZone(zone);
        String trimmedTerm = termeRecherche != null ? termeRecherche.trim() : "";
        List<String> retainedCodes = normalizeRetainedCodes(codesRetenus);

        List<RetainedCodeSummary> retainedSummaries = new ArrayList<>();
        for (String code : retainedCodes) {
            retainedSummaries.add(new RetainedCodeSummary(
                    code,
                    formatCode(code),
                    firstNonBlank(lookupOfficialDescription(normZone, code), ""),
                    retainedCodes.size() == 1
            ));
        }

        if (retainedCodes.isEmpty() || trimmedTerm.isEmpty()) {
            return buildEmptyResponse(trimmedTerm, normZone, retainedSummaries, MSG_NO_ALTERNATIVE);
        }

        // Temps 1 : demander à l'IA jusqu'à 3 codes SH6 concurrents dans toute la nomenclature
        List<String> rawCandidates = requestCandidateNeighbors(trimmedTerm, retainedSummaries);

        // Validation serveur : rejeter les doublons, les codes déjà retenus et les codes absents de la base
        Set<String> retainedSet = new LinkedHashSet<>(retainedCodes);
        Map<String, String> validatedCandidates = new LinkedHashMap<>();
        for (String candidate : rawCandidates) {
            String digits = digitsOf(candidate);
            if (digits.length() < 6) {
                continue;
            }
            String hs6 = digits.substring(0, 6);
            if (retainedSet.contains(hs6) || validatedCandidates.containsKey(hs6)) {
                continue;
            }
            String officialDesc = lookupHs6Description(normZone, hs6);
            if (officialDesc == null || officialDesc.isBlank()) {
                log.info("[COMPARER] Code voisin proposé '{}' absent de la nomenclature — rejeté", hs6);
                continue;
            }
            validatedCandidates.put(hs6, officialDesc);
            if (validatedCandidates.size() >= MAX_CANDIDATES) {
                break;
            }
        }

        if (validatedCandidates.isEmpty()) {
            log.info("[COMPARER] Aucun code voisin valide pour '{}' ({} ms)", trimmedTerm, System.currentTimeMillis() - startMs);
            return buildEmptyResponse(trimmedTerm, normZone, retainedSummaries, MSG_NO_ALTERNATIVE);
        }

        // Temps 2 : assembler libellés officiels + notes légales de chapitres/sections puis rédiger la comparaison (modèle principal)
        String legalContext = buildLegalContext(normZone, retainedSummaries, validatedCandidates);
        String rawAnalysis = aiService.completeJson(
                "COMPARAISON_ANALYSE",
                STEP2_SYSTEM_PROMPT,
                buildStep2UserPrompt(trimmedTerm, retainedSummaries, validatedCandidates, legalContext),
                MAX_TOKENS_STEP2,
                false
        );

        NeighborComparisonResponse response = parseAndFinalize(
                trimmedTerm, normZone, retainedSummaries, validatedCandidates, rawAnalysis
        );
        log.info("[COMPARER] Comparaison terminée pour '{}' (zone={}, statut={}, {} alternative(s)) en {} ms",
                trimmedTerm, normZone, response.getStatut(), response.getAlternatives().size(),
                System.currentTimeMillis() - startMs);
        return response;
    }

    private List<String> requestCandidateNeighbors(String terme, List<RetainedCodeSummary> retained) {
        StringBuilder userPrompt = new StringBuilder();
        userPrompt.append("Désignation du produit : ").append(terme).append("\n\n");
        userPrompt.append("Code(s) déjà retenu(s) :\n");
        for (RetainedCodeSummary r : retained) {
            userPrompt.append("- ").append(r.getFormattedCode());
            if (r.getDescription() != null && !r.getDescription().isBlank()) {
                userPrompt.append(" : ").append(r.getDescription());
            }
            userPrompt.append("\n");
        }
        userPrompt.append("\nPropose jusqu'à 3 codes SH6 (6 chiffres) concurrents ou voisins susceptibles de créer un doute de classement.");

        // Mode hybride : Temps 1 sur modèle rapide (repli auto sur modèle principal si indisponible)
        String raw = aiService.completeJson("COMPARAISON_CANDIDATS", STEP1_SYSTEM_PROMPT, userPrompt.toString(), MAX_TOKENS_STEP1, true);
        return parseCandidateCodes(raw);
    }

    private List<String> parseCandidateCodes(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        String cleaned = JsonUtils.cleanJsonString(raw);
        if (!JsonUtils.isValidJson(cleaned)) {
            log.warn("[COMPARER] Temps 1 - Réponse IA non JSON : {}", raw);
            return List.of();
        }
        List<String> codes = new ArrayList<>();
        try {
            JsonNode root = objectMapper.readTree(cleaned);
            JsonNode array = root.isArray() ? root : root.path("candidates");
            if (array.isMissingNode() || !array.isArray()) {
                array = root.path("alternatives");
            }
            if (array.isMissingNode() || !array.isArray()) {
                array = root.path("items");
            }
            if (array.isArray()) {
                for (JsonNode node : array) {
                    if (node.isTextual() || node.isNumber()) {
                        codes.add(node.asText());
                    } else if (node.isObject() && node.has("code")) {
                        codes.add(node.path("code").asText());
                    }
                }
            }
        } catch (Exception e) {
            log.warn("[COMPARER] Temps 1 - Erreur parsing JSON : {}", e.getMessage());
        }
        return codes;
    }

    private String buildLegalContext(
            String zone,
            List<RetainedCodeSummary> retained,
            Map<String, String> candidates) {
        Set<String> allCodes = new LinkedHashSet<>();
        for (RetainedCodeSummary r : retained) {
            allCodes.add(r.getCode());
        }
        allCodes.addAll(candidates.keySet());

        Set<String> chapters = new LinkedHashSet<>();
        Set<String> pos4Codes = new LinkedHashSet<>();
        for (String code : allCodes) {
            if (code.length() >= 2) {
                chapters.add(code.substring(0, 2));
            }
            if (code.length() >= 4) {
                pos4Codes.add(code.substring(0, 4));
            }
        }

        // Collecter les sections parentes sans doublon
        Set<String> sections = new LinkedHashSet<>();
        Map<String, Chapitre> chapterEntities = new LinkedHashMap<>();
        for (String chap : chapters) {
            Optional<Chapitre> opt = chapitreService != null ? chapitreService.getChapitreByCode(chap) : Optional.empty();
            opt.ifPresent(c -> {
                chapterEntities.put(chap, c);
                if (c.getSection() != null && !c.getSection().isBlank()) {
                    sections.add(c.getSection().trim());
                }
            });
        }

        StringBuilder ctx = new StringBuilder();
        ctx.append("=== NOTES ET LIBELLÉS OFFICIELS DE LA NOMENCLATURE ===\n\n");

        for (String sec : sections) {
            String secDesc = sectionService != null ? sectionService.getDescription(sec) : null;
            String secNote = sectionService != null ? sectionService.getNote(sec) : null;
            if ((secDesc != null && !secDesc.isBlank()) || (secNote != null && !secNote.isBlank())) {
                ctx.append("<section code=\"").append(sec).append("\">\n");
                if (secDesc != null && !secDesc.isBlank()) {
                    ctx.append("Intitulé : ").append(secDesc.trim()).append("\n");
                }
                if (secNote != null && !secNote.isBlank()) {
                    ctx.append("<note_section code=\"").append(sec).append("\">\n")
                       .append(secNote.trim()).append("\n</note_section>\n");
                }
                ctx.append("</section>\n\n");
            }
        }

        for (String chap : chapters) {
            String chapDesc = chapitreService != null ? chapitreService.getDescription(chap) : null;
            String chapNote = chapitreService != null ? chapitreService.getNote(chap) : null;
            ctx.append("<chapitre code=\"").append(chap).append("\">\n");
            if (chapDesc != null && !chapDesc.isBlank()) {
                ctx.append("Intitulé : ").append(chapDesc.trim()).append("\n");
            }
            if (chapNote != null && !chapNote.isBlank()) {
                ctx.append("<note_chapitre code=\"").append(chap).append("\">\n")
                   .append(chapNote.trim()).append("\n</note_chapitre>\n");
            }
            ctx.append("</chapitre>\n\n");
        }

        ctx.append("<positions_4>\n");
        for (String p4 : pos4Codes) {
            String desc = lookupPos4Description(zone, p4);
            if (desc != null && !desc.isBlank()) {
                ctx.append("- ").append(p4).append(" : ").append(desc.trim()).append("\n");
            }
        }
        ctx.append("</positions_4>\n\n");

        ctx.append("<codes_retenus>\n");
        for (RetainedCodeSummary r : retained) {
            ctx.append("- ").append(r.getCode()).append(" (").append(r.getFormattedCode()).append(") : ")
               .append(r.getDescription() != null ? r.getDescription().trim() : "").append("\n");
        }
        ctx.append("</codes_retenus>\n\n");

        ctx.append("<alternatives_validees>\n");
        for (Map.Entry<String, String> entry : candidates.entrySet()) {
            ctx.append("- ").append(entry.getKey()).append(" (").append(formatCode(entry.getKey())).append(") : ")
               .append(entry.getValue().trim()).append("\n");
        }
        ctx.append("</alternatives_validees>\n");

        return ctx.toString();
    }

    private String buildStep2UserPrompt(
            String terme,
            List<RetainedCodeSummary> retained,
            Map<String, String> candidates,
            String legalContext) {
        StringBuilder sb = new StringBuilder();
        sb.append("Désignation du produit à classer : ").append(terme).append("\n");
        sb.append("Nombre de codes retenus : ").append(retained.size()).append("\n");
        sb.append("Nombre d'alternatives SH6 à évaluer : ").append(candidates.size()).append("\n\n");
        sb.append(legalContext).append("\n");
        sb.append("Compare le(s) code(s) retenu(s) avec CHAQUE alternative de <alternatives_validees>, ");
        sb.append("en t'appuyant uniquement sur les textes ci-dessus et les RGI 1 à 6. Réponds en français au format JSON demandé.");
        return sb.toString();
    }

    private NeighborComparisonResponse parseAndFinalize(
            String terme,
            String zone,
            List<RetainedCodeSummary> retainedSummaries,
            Map<String, String> validatedCandidates,
            String rawAnalysis) {
        List<NeighborAlternative> alternatives = new ArrayList<>();
        String synthese = "";
        String plusSolideRaw = null;

        if (rawAnalysis != null && !rawAnalysis.isBlank()) {
            String cleaned = JsonUtils.cleanJsonString(rawAnalysis);
            if (JsonUtils.isValidJson(cleaned)) {
                try {
                    JsonNode root = objectMapper.readTree(cleaned);
                    synthese = textOrEmpty(root.path("synthese"));
                    plusSolideRaw = digitsOf(textOrEmpty(root.path("codeRetenuPlusSolide")));

                    JsonNode altArray = root.path("alternatives");
                    Set<String> seen = new LinkedHashSet<>();
                    if (altArray.isArray()) {
                        for (JsonNode node : altArray) {
                            String digits = digitsOf(textOrEmpty(node.path("code")));
                            if (digits.length() < 6) {
                                continue;
                            }
                            String hs6 = digits.substring(0, 6);
                            // Rejeter tout code absent des candidats validés côté serveur
                            if (!validatedCandidates.containsKey(hs6) || !seen.add(hs6)) {
                                continue;
                            }
                            String verdict = normalizeVerdict(textOrEmpty(node.path("verdict")));
                            String raison = textOrEmpty(node.path("raison"));
                            String source = textOrEmpty(node.path("source"));
                            String question = textOrEmpty(node.path("question"));
                            String precision = textOrEmpty(node.path("precisionSuggestion"));

                            alternatives.add(new NeighborAlternative(
                                    hs6,
                                    formatCode(hs6),
                                    validatedCandidates.get(hs6),
                                    verdict,
                                    raison,
                                    source,
                                    question.isBlank() ? null : question,
                                    precision.isBlank() ? null : precision
                            ));
                        }
                    }
                } catch (Exception e) {
                    log.warn("[COMPARER] Temps 2 - Erreur parsing JSON : {}", e.getMessage());
                }
            } else {
                log.warn("[COMPARER] Temps 2 - Réponse IA non JSON : {}", rawAnalysis);
            }
        }

        // Trier par pertinence : PLUS_PLAUSIBLE -> AUSSI_PLAUSIBLE -> ECARTE
        alternatives.sort(Comparator.comparingInt(a -> verdictRank(a.getVerdict())));

        boolean needsReview = alternatives.stream().anyMatch(a ->
                NeighborAlternative.VERDICT_PLUS_PLAUSIBLE.equals(a.getVerdict())
                        || NeighborAlternative.VERDICT_AUSSI_PLAUSIBLE.equals(a.getVerdict()));

        String statut = needsReview
                ? NeighborComparisonResponse.STATUT_A_VERIFIER
                : NeighborComparisonResponse.STATUT_CONFIRME;

        String strongestCode = resolveStrongestRetained(retainedSummaries, plusSolideRaw);
        for (RetainedCodeSummary r : retainedSummaries) {
            r.setPlusSolide(r.getCode().equals(strongestCode));
        }

        String message = alternatives.isEmpty() ? MSG_NO_ALTERNATIVE : null;
        if (synthese.isBlank()) {
            synthese = alternatives.isEmpty()
                    ? MSG_NO_ALTERNATIVE
                    : (needsReview
                            ? "Au moins un code voisin apparaît aussi plausible ou plus plausible : vérifiez les critères discriminants ci-dessous."
                            : "Le classement retenu est cohérent face aux codes voisins examinés.");
        }

        return new NeighborComparisonResponse(
                terme,
                zone,
                statut,
                synthese,
                strongestCode,
                retainedSummaries,
                alternatives,
                message
        );
    }

    private String resolveStrongestRetained(List<RetainedCodeSummary> retained, String aiChoiceDigits) {
        if (retained.isEmpty()) {
            return null;
        }
        if (aiChoiceDigits != null && aiChoiceDigits.length() >= 4) {
            for (RetainedCodeSummary r : retained) {
                if (aiChoiceDigits.startsWith(r.getCode()) || r.getCode().startsWith(aiChoiceDigits)) {
                    return r.getCode();
                }
            }
        }
        return retained.get(0).getCode();
    }

    private NeighborComparisonResponse buildEmptyResponse(
            String terme,
            String zone,
            List<RetainedCodeSummary> retainedSummaries,
            String message) {
        String strongest = retainedSummaries.isEmpty() ? null : retainedSummaries.get(0).getCode();
        return new NeighborComparisonResponse(
                terme,
                zone,
                NeighborComparisonResponse.STATUT_CONFIRME,
                message,
                strongest,
                retainedSummaries,
                new ArrayList<>(),
                message
        );
    }

    private List<String> normalizeRetainedCodes(List<String> rawCodes) {
        if (rawCodes == null || rawCodes.isEmpty()) {
            return List.of();
        }
        Set<String> seen = new LinkedHashSet<>();
        for (String raw : rawCodes) {
            String d = digitsOf(raw);
            if (d.length() >= 6) {
                seen.add(d.substring(0, 6));
            } else if (d.length() >= 4) {
                seen.add(d.substring(0, 4));
            }
        }
        return new ArrayList<>(seen);
    }

    private String lookupOfficialDescription(String zone, String code) {
        if (code == null) return null;
        if (code.length() == 6) {
            return lookupHs6Description(zone, code);
        }
        if (code.length() == 4) {
            return lookupPos4Description(zone, code);
        }
        return null;
    }

    private String lookupHs6Description(String zone, String hs6) {
        String desc = position6DzService != null ? position6DzService.getDescription(hs6) : null;
        if ((desc == null || desc.isBlank()) && tariffPositionService != null) {
            desc = tariffPositionService.getHs6Description(zone, hs6);
        }
        return desc;
    }

    private String lookupPos4Description(String zone, String pos4) {
        String desc = position4Service != null ? position4Service.getDescription(pos4) : null;
        if ((desc == null || desc.isBlank()) && tariffPositionService != null) {
            desc = tariffPositionService.getDescription(zone, pos4);
        }
        return desc;
    }

    private static int verdictRank(String verdict) {
        if (NeighborAlternative.VERDICT_PLUS_PLAUSIBLE.equals(verdict)) return 0;
        if (NeighborAlternative.VERDICT_AUSSI_PLAUSIBLE.equals(verdict)) return 1;
        return 2;
    }

    private static String normalizeVerdict(String raw) {
        String norm = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT)
                .replace('É', 'E').replace('È', 'E').replace('Ê', 'E')
                .replace(' ', '_').replace('-', '_');
        if (norm.contains("PLUS_PLAUSIBLE")) {
            return NeighborAlternative.VERDICT_PLUS_PLAUSIBLE;
        }
        if (norm.contains("AUSSI_PLAUSIBLE")) {
            return NeighborAlternative.VERDICT_AUSSI_PLAUSIBLE;
        }
        return NeighborAlternative.VERDICT_ECARTE;
    }

    private static String textOrEmpty(JsonNode node) {
        return (node == null || node.isMissingNode() || node.isNull()) ? "" : node.asText("").trim();
    }

    private static String digitsOf(String code) {
        return code == null ? "" : code.replaceAll("[^0-9]", "");
    }

    private static String normalizeZone(String zone) {
        return "EU".equalsIgnoreCase(zone) ? "EU" : "DZ";
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) return v;
        }
        return null;
    }

    static String formatCode(String digits) {
        if (digits == null) return "";
        if (digits.length() == 6) {
            return digits.substring(0, 4) + "." + digits.substring(4);
        }
        return digits;
    }

    private static final String STEP1_SYSTEM_PROMPT = """
            Tu es un expert en classement tarifaire douanier (Système Harmonisé — SH6 international).
            Ta mission : à partir d'une désignation de produit et du/des code(s) SH6 déjà retenu(s), identifier jusqu'à 3 codes SH6 (6 chiffres) concurrents ou voisins dans TOUTE la nomenclature douanière susceptibles de prêter à confusion (y compris dans d'autres chapitres ou sections, par exemple 2106.90 vs 3302.10 pour un arôme alimentaire, ou ch. 84 vs ch. 87 pour un engin de manutention).

            Règles strictes :
            - Ne répète JAMAIS un code déjà retenu.
            - Ne propose que des codes SH6 réels à 6 chiffres (ex. "330210", "210610").
            - Propose au maximum 3 codes, classés du concurrent le plus sérieux au moins sérieux.
            - Si aucun code voisin crédible n'existe, retourne {"candidates": []}.
            - Réponds UNIQUEMENT en JSON valide de la forme : {"candidates": ["330210", "210610"]}
            """;

    private static final String STEP2_SYSTEM_PROMPT = """
            Tu es un expert en classement tarifaire douanier chargé d'une contre-vérification rigoureuse.
            Tu dois TOUJOURS rédiger ta réponse entièrement en FRANÇAIS, même si la désignation du produit est en arabe ou dans une autre langue.

            Règles absolues de fiabilité :
            1. Appuie-toi UNIQUEMENT sur les libellés officiels (<positions_4>, <codes_retenus>, <alternatives_validees>), sur les notes légales (<note_section>, <note_chapitre>) fournies dans le message utilisateur, et sur les Règles Générales d'Interprétation (RGI 1 à 6).
            2. N'invente JAMAIS une note légale ou un libellé qui ne figure pas dans le contexte fourni.
            3. Évalue UNIQUEMENT les codes présents dans <alternatives_validees>, sans en ajouter ni en inventer d'autres.
            4. Pour chaque alternative, attribue l'un de ces 3 verdicts exacts :
               - "ECARTE" : le code retenu est clairement mieux fondé d'après les textes fournis.
               - "AUSSI_PLAUSIBLE" : une information manque dans la désignation et les deux classements restent plausibles selon les textes.
               - "PLUS_PLAUSIBLE" : d'après les textes et notes fournis, l'alternative paraît plus appropriée que le code retenu.
            5. Remplis pour chaque alternative :
               - "code" : code SH6 exact à 6 chiffres (issu de <alternatives_validees>).
               - "verdict" : "ECARTE" | "AUSSI_PLAUSIBLE" | "PLUS_PLAUSIBLE".
               - "raison" : explication factuelle et concise (1 à 2 phrases) du critère qui départage le code retenu et cette alternative.
               - "source" : référence précise aux textes fournis ou RGI (ex. "Note 2 du ch. 33 ; RGI 1", "Libellé 2106.10").
               - "question" : question concrète à se poser pour trancher (ex. "Votre arôme est-il à base de substances odoriférantes (huiles essentielles, résinoïdes) ? Si oui → 3302.10"). Laisse vide "" si l'alternative est clairement écartée sans ambiguïté.
               - "precisionSuggestion" : court complément factuel prêt à être ajouté à la désignation du produit si la réponse à la question oriente vers cette alternative (ex. "à base de substances odoriférantes (huiles essentielles)"), ou "" si sans objet.
            6. Si plusieurs codes retenus sont fournis dans <codes_retenus>, indique dans "codeRetenuPlusSolide" le code (6 chiffres) du code retenu le plus solide et explique-le brièvement dans "synthese".

            Réponds UNIQUEMENT avec un objet JSON valide de la forme :
            {
              "codeRetenuPlusSolide": "210690",
              "synthese": "Courte synthèse en français.",
              "alternatives": [
                {
                  "code": "330210",
                  "verdict": "AUSSI_PLAUSIBLE",
                  "raison": "...",
                  "source": "...",
                  "question": "...",
                  "precisionSuggestion": "..."
                }
              ]
            }
            """;
}
