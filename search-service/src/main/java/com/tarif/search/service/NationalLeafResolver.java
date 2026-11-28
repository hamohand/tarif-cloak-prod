package com.tarif.search.service;

import com.tarif.search.model.Position;
import com.tarif.search.model.Position10Dz;
import com.tarif.search.model.Position6Dz;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Résout un code retourné par l'IA (4, 6, 8 ou 10 chiffres) vers les sous-positions nationales
 * finales (feuilles P10 DZ à 10 chiffres / NC8 UE à 8 chiffres).
 *
 * Utilisé par la recherche par listes (temps réel et batch) afin d'obtenir les mêmes codes
 * nationaux complets que la recherche d'un seul produit, qui décode elle-même les codes
 * 4 / 6 chiffres côté frontend :
 * - feuille exacte : retournée telle quelle ;
 * - code DZ à 8 chiffres : complété en P10 ("xxxxxxxx00") s'il existe ;
 * - code à 6 chiffres : toutes les feuilles de la sous-position SH6 ;
 * - code à 4 chiffres : toutes les feuilles de toutes les sous-positions SH6 de la position.
 *
 * L'ordre retourné suit la nomenclature officielle (la première feuille est le choix par défaut,
 * comme dans la recherche unitaire), sauf si la justification de l'IA désigne clairement
 * une feuille, qui est alors placée en tête.
 */
@Service
@Slf4j
public class NationalLeafResolver {

    private static final Set<String> STOP_WORDS = Set.of(
            "les", "des", "aux", "dans", "pour", "par", "sur", "avec", "sans", "autres", "autre",
            "que", "qui", "une", "son", "ses", "code", "chapitre", "position", "sous");

    private final Position6DzService position6DzService;
    private final Position10DzService position10DzService;
    private final TariffPositionService tariffPositionService;

    @Autowired
    public NationalLeafResolver(
            Position6DzService position6DzService,
            Position10DzService position10DzService,
            TariffPositionService tariffPositionService) {
        this.position6DzService = position6DzService;
        this.position10DzService = position10DzService;
        this.tariffPositionService = tariffPositionService;
    }

    /**
     * Résout une liste de positions IA en feuilles nationales, sans doublon, en conservant l'ordre.
     */
    public List<Position> resolveAll(List<Position> positions, String zone) {
        if (positions == null || positions.isEmpty()) {
            return new ArrayList<>();
        }
        Map<String, Position> merged = new LinkedHashMap<>();
        for (Position p : positions) {
            for (Position leaf : resolve(p, zone)) {
                if (leaf != null && leaf.getCode() != null && !leaf.getCode().isBlank()) {
                    merged.putIfAbsent(leaf.getCode(), leaf);
                }
            }
        }
        return new ArrayList<>(merged.values());
    }

    /**
     * Résout une position IA en une ou plusieurs feuilles nationales (choix par défaut en tête).
     */
    public List<Position> resolve(Position raw, String zone) {
        if (raw == null || raw.getCode() == null) {
            return Collections.emptyList();
        }
        String digits = raw.getCode().replaceAll("[^0-9]", "");
        if (digits.isEmpty()) {
            return Collections.emptyList();
        }
        String normZone = "EU".equalsIgnoreCase(zone) ? "EU" : "DZ";
        boolean isEu = "EU".equals(normZone);
        int targetLen = isEu ? 8 : 10;
        String justif = raw.getJustification();

        if (digits.length() == targetLen) {
            String exactDesc = lookupLeafDescription(normZone, digits);
            if (exactDesc != null && !exactDesc.isBlank()) {
                return List.of(new Position(digits, exactDesc, justif));
            }
        }

        if (!isEu && digits.length() == 8) {
            String padded10 = digits + "00";
            String paddedDesc = lookupLeafDescription(normZone, padded10);
            if (paddedDesc != null && !paddedDesc.isBlank()) {
                return List.of(new Position(padded10, paddedDesc, justif));
            }
        }

        if (digits.length() >= 6) {
            String hs6 = digits.substring(0, 6);
            List<Position> leaves = getSelectableLeavesForHs6(normZone, hs6, targetLen);
            if (!leaves.isEmpty()) {
                return withJustification(orderLeaves(leaves, justif), justif);
            }
            String hs6Desc = lookupHs6Description(normZone, hs6);
            if (hs6Desc != null && !hs6Desc.isBlank()) {
                return List.of(new Position(hs6, hs6Desc, justif));
            }
            return List.of(new Position(digits, raw.getDescription(), justif));
        }

        if (digits.length() >= 4) {
            String pos4 = digits.substring(0, 4);
            List<Position> hs6List = getHs6ForPos4(normZone, pos4);
            List<Position> allLeaves = new ArrayList<>();
            for (Position hs6 : hs6List) {
                List<Position> leaves = getSelectableLeavesForHs6(normZone, hs6.getCode(), targetLen);
                if (!leaves.isEmpty()) {
                    allLeaves.addAll(leaves);
                } else {
                    allLeaves.add(new Position(hs6.getCode(), hs6.getDescription()));
                }
            }
            if (!allLeaves.isEmpty()) {
                log.debug("Code position4 '{}' ({}) résolu en {} sous-position(s) nationale(s)", pos4, normZone, allLeaves.size());
                return withJustification(orderLeaves(dedupe(allLeaves), justif), justif);
            }
        }

        return List.of(new Position(digits, raw.getDescription(), justif));
    }

    private List<Position> getHs6ForPos4(String zone, String pos4) {
        Map<String, Position> merged = new LinkedHashMap<>();
        if (tariffPositionService != null) {
            for (Position p : tariffPositionService.getDistinctHs6ForPos4(zone, pos4)) {
                String clean = p.getCode() != null ? p.getCode().replaceAll("[^0-9]", "") : "";
                if (clean.length() == 6) {
                    merged.putIfAbsent(clean, new Position(clean, p.getDescription()));
                }
            }
        }
        if (merged.isEmpty() && position6DzService != null) {
            for (Position6Dz p : position6DzService.getPosition6DzsByPrefix(pos4 + "%")) {
                String clean = p.getCode() != null ? p.getCode().replaceAll("[^0-9]", "") : "";
                if (clean.length() == 6) {
                    merged.putIfAbsent(clean, new Position(clean, p.getDescription()));
                }
            }
        }
        return new ArrayList<>(merged.values());
    }

    private List<Position> getSelectableLeavesForHs6(String zone, String hs6, int targetLen) {
        List<Position> rawRows = new ArrayList<>();
        if (tariffPositionService != null) {
            rawRows = tariffPositionService.getContextPositionsForHs6(zone, hs6);
        }
        if ((rawRows == null || rawRows.isEmpty()) && "DZ".equals(zone) && position10DzService != null) {
            rawRows = new ArrayList<>();
            for (Position10Dz p10 : position10DzService.getPosition10DzsWithContextByPrefix(hs6 + "%")) {
                rawRows.add(new Position(p10.getCode(), p10.getDescription()));
            }
        }
        List<Position> leaves = new ArrayList<>();
        if (rawRows == null) {
            return leaves;
        }
        for (Position row : rawRows) {
            if (row == null || row.getCode() == null) continue;
            String clean = row.getCode().replaceAll("[^0-9]", "");
            if (clean.length() == targetLen) {
                leaves.add(new Position(clean, row.getDescription()));
            }
        }
        return dedupe(leaves);
    }

    private String lookupLeafDescription(String zone, String code) {
        String desc = tariffPositionService != null ? tariffPositionService.getDescription(zone, code) : null;
        if ((desc == null || desc.isBlank()) && "DZ".equals(zone) && position10DzService != null) {
            desc = position10DzService.getDescription(code);
        }
        return desc;
    }

    private String lookupHs6Description(String zone, String hs6) {
        String desc = position6DzService != null ? position6DzService.getDescription(hs6) : null;
        if ((desc == null || desc.isBlank()) && tariffPositionService != null) {
            desc = tariffPositionService.getHs6Description(zone, hs6);
        }
        return desc;
    }

    /**
     * Ordre officiel de la nomenclature, avec en tête la feuille clairement désignée par la
     * justification de l'IA (mots-clés), ou la feuille résiduelle "Autres" lorsqu'il n'existe que
     * deux subdivisions et qu'aucun mot-clé ne désigne l'autre.
     */
    private List<Position> orderLeaves(List<Position> leaves, String contextText) {
        if (leaves.size() <= 1) {
            return leaves;
        }
        Position preferred = matchBestLeaf(leaves, contextText);
        if (preferred == null || preferred == leaves.get(0)) {
            return leaves;
        }
        List<Position> ordered = new ArrayList<>(leaves.size());
        ordered.add(preferred);
        for (Position leaf : leaves) {
            if (leaf != preferred) {
                ordered.add(leaf);
            }
        }
        return ordered;
    }

    private Position matchBestLeaf(List<Position> leaves, String contextText) {
        Set<String> queryTokens = tokenizeForMatch(contextText);
        Position best = null;
        int bestScore = 0;
        int secondBest = 0;

        for (Position leaf : leaves) {
            Set<String> leafTokens = tokenizeForMatch(leaf.getDescription());
            int score = 0;
            for (String token : queryTokens) {
                if (leafTokens.contains(token)) {
                    score++;
                }
            }
            if (score > bestScore) {
                secondBest = bestScore;
                bestScore = score;
                best = leaf;
            } else if (score > secondBest) {
                secondBest = score;
            }
        }

        if (bestScore >= 1 && bestScore > secondBest) {
            return best;
        }

        if (leaves.size() == 2 && bestScore == 0) {
            Position autresLeaf = null;
            int autresCount = 0;
            for (Position leaf : leaves) {
                if ("autres".equals(normalizeText(leaf.getDescription()))) {
                    autresLeaf = leaf;
                    autresCount++;
                }
            }
            if (autresCount == 1) {
                return autresLeaf;
            }
        }
        return null;
    }

    private static List<Position> withJustification(List<Position> leaves, String justif) {
        List<Position> result = new ArrayList<>(leaves.size());
        for (Position leaf : leaves) {
            result.add(new Position(leaf.getCode(), leaf.getDescription(), justif));
        }
        return result;
    }

    private static List<Position> dedupe(List<Position> positions) {
        Set<String> seen = new LinkedHashSet<>();
        List<Position> result = new ArrayList<>(positions.size());
        for (Position p : positions) {
            if (p.getCode() != null && seen.add(p.getCode())) {
                result.add(p);
            }
        }
        return result;
    }

    private static Set<String> tokenizeForMatch(String text) {
        String norm = normalizeText(text);
        if (norm.isEmpty()) {
            return Collections.emptySet();
        }
        Set<String> tokens = new HashSet<>();
        for (String part : norm.split("\\s+")) {
            if (part.length() >= 4 && !STOP_WORDS.contains(part)) {
                tokens.add(part);
            }
        }
        return tokens;
    }

    private static String normalizeText(String text) {
        if (text == null) {
            return "";
        }
        return Normalizer.normalize(text, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .replaceAll("[^\\p{L}\\p{N}]+", " ")
                .trim()
                .toLowerCase(Locale.ROOT);
    }
}
