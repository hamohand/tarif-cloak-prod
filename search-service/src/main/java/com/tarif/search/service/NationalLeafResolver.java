package com.tarif.search.service;

import com.tarif.search.model.ListAnswer;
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
import java.util.Objects;
import java.util.Set;

/**
 * Règle de réponse standardisée des recherches par listes (temps réel et batch).
 *
 * Pour chaque proposition de l'IA, retourne le code le plus précis qu'on puisse affirmer :
 * <ul>
 *   <li>A. sous-position nationale existante (P10 DZ / NC8 UE) : code retenu ;</li>
 *   <li>B. sous-position SH6 n'ayant qu'une seule sous-position nationale : code national retenu ;</li>
 *   <li>C. plusieurs sous-positions nationales dont une clairement désignée par la justification de l'IA :
 *       code national retenu ;</li>
 *   <li>D. plusieurs sous-positions nationales, aucune privilégiée, toutes sous un même SH6 :
 *       code SH6 « à préciser » ;</li>
 *   <li>E. position à 4 chiffres couvrant plusieurs SH6, aucune sous-position privilégiée :
 *       code position 4 « à préciser ».</li>
 * </ul>
 * Aucun code national n'est jamais choisi arbitrairement.
 * En mode HS-06, la même logique s'applique au niveau SH6.
 */
@Service
@Slf4j
public class NationalLeafResolver {

    private static final Set<String> STOP_WORDS = Set.of(
            "les", "des", "aux", "dans", "pour", "par", "sur", "avec", "sans", "autres", "autre",
            "que", "qui", "une", "son", "ses", "code", "chapitre", "position", "sous", "meme",
            "correspond", "intitule");

    private static final String HINT_DECODAGE =
            "utilisez « Développer les codes à préciser » ou le décodage par liste.";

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
     * Construit les réponses standardisées d'un article à partir des propositions de l'IA
     * (première réponse = réponse principale, les suivantes = autres propositions).
     *
     * @param national true pour P10 / NC8, false pour HS-06
     */
    public List<ListAnswer> answerAll(List<Position> positions, String zone, boolean national) {
        if (positions == null || positions.isEmpty()) {
            return new ArrayList<>();
        }
        List<Position> valid = positions.stream()
                .filter(p -> p != null && p.getCode() != null && !digitsOf(p.getCode()).isEmpty())
                .toList();
        if (valid.isEmpty()) {
            return new ArrayList<>();
        }

        // Plusieurs codes issus d'un même choix (même position 4, même justification) : il s'agit de
        // l'expansion d'une seule réponse et non de propositions distinctes -> on la traite comme telle.
        Position collapsed = collapseSameChoice(valid);
        if (collapsed != null) {
            ListAnswer single = answer(collapsed, zone, national);
            return single != null ? new ArrayList<>(List.of(single)) : new ArrayList<>();
        }

        Map<String, ListAnswer> merged = new LinkedHashMap<>();
        for (Position p : valid) {
            ListAnswer a = answer(p, zone, national);
            if (a != null && a.getCode() != null && !a.getCode().isBlank()) {
                merged.putIfAbsent(a.getCode(), a);
            }
        }
        return new ArrayList<>(merged.values());
    }

    public ListAnswer answer(Position raw, String zone, boolean national) {
        return national ? answerNational(raw, zone) : answerHs6(raw, zone);
    }

    /** Mode P10 (DZ, 10 chiffres) / NC8 (UE, 8 chiffres). */
    public ListAnswer answerNational(Position raw, String zone) {
        if (raw == null || raw.getCode() == null) {
            return null;
        }
        String digits = digitsOf(raw.getCode());
        if (digits.isEmpty()) {
            return null;
        }
        String normZone = normalizeZone(zone);
        boolean isEu = "EU".equals(normZone);
        int targetLen = isEu ? 8 : 10;
        String label = isEu ? ListAnswer.NIVEAU_NC8 : ListAnswer.NIVEAU_P10;
        String justif = raw.getJustification();

        // A. Sous-position nationale exacte
        if (digits.length() == targetLen) {
            String exactDesc = lookupLeafDescription(normZone, digits);
            if (exactDesc != null && !exactDesc.isBlank()) {
                return retained(digits, exactDesc, justif, label);
            }
        }
        if (!isEu && digits.length() == 8) {
            String padded10 = digits + "00";
            String paddedDesc = lookupLeafDescription(normZone, padded10);
            if (paddedDesc != null && !paddedDesc.isBlank()) {
                return retained(padded10, paddedDesc, justif, label);
            }
        }

        if (digits.length() >= 6) {
            String hs6 = digits.substring(0, 6);
            List<Position> leaves = getSelectableLeavesForHs6(normZone, hs6, targetLen);
            String hs6Desc = firstNonBlank(lookupHs6Description(normZone, hs6), raw.getDescription());
            if (leaves.size() == 1) {                                            // B
                Position only = leaves.get(0);
                return retained(only.getCode(), only.getDescription(), justif, label);
            }
            if (leaves.size() > 1) {
                Position preferred = matchBestLeaf(leaves, justif);
                if (preferred != null) {                                         // C
                    return retained(preferred.getCode(), preferred.getDescription(), justif, label);
                }
                return toSpecify(hs6, hs6Desc, justif, ListAnswer.NIVEAU_SH6, leaves.size(),  // D
                        leaves.size() + " sous-positions " + label + " possibles sous " + formatCode(hs6)
                                + " : " + HINT_DECODAGE);
            }
            return toSpecify(hs6, hs6Desc, justif, ListAnswer.NIVEAU_SH6, 0,
                    "Aucune sous-position " + label + " trouvée sous " + formatCode(hs6) + ".");
        }

        if (digits.length() >= 4) {
            String pos4 = digits.substring(0, 4);
            String pos4Desc = firstNonBlank(lookupPos4Description(normZone, pos4), raw.getDescription());
            List<Position> hs6List = getHs6ForPos4(normZone, pos4);
            List<Position> allLeaves = new ArrayList<>();
            for (Position hs6 : hs6List) {
                allLeaves.addAll(getSelectableLeavesForHs6(normZone, hs6.getCode(), targetLen));
            }
            allLeaves = dedupe(allLeaves);

            if (allLeaves.size() == 1) {                                         // B
                Position only = allLeaves.get(0);
                return retained(only.getCode(), only.getDescription(), justif, label);
            }
            if (allLeaves.size() > 1) {
                Position preferred = matchBestLeaf(allLeaves, justif);
                if (preferred != null) {                                         // C
                    return retained(preferred.getCode(), preferred.getDescription(), justif, label);
                }
                if (hs6List.size() == 1) {                                       // D
                    String hs6 = hs6List.get(0).getCode();
                    String hs6Desc = firstNonBlank(lookupHs6Description(normZone, hs6),
                            hs6List.get(0).getDescription(), pos4Desc);
                    return toSpecify(hs6, hs6Desc, justif, ListAnswer.NIVEAU_SH6, allLeaves.size(),
                            allLeaves.size() + " sous-positions " + label + " possibles sous " + formatCode(hs6)
                                    + " : " + HINT_DECODAGE);
                }
                return toSpecify(pos4, pos4Desc, justif, ListAnswer.NIVEAU_POSITION4, allLeaves.size(),  // E
                        hs6List.size() + " sous-positions SH6 et " + allLeaves.size() + " codes " + label
                                + " possibles sous " + pos4 + " : " + HINT_DECODAGE);
            }
            return toSpecify(pos4, pos4Desc, justif, ListAnswer.NIVEAU_POSITION4, 0,
                    "Aucune sous-position " + label + " trouvée sous " + pos4 + ".");
        }

        return toSpecify(digits, raw.getDescription(), justif, ListAnswer.NIVEAU_CHAPITRE, null,
                "Code de niveau chapitre : précisez la désignation de l'article.");
    }

    /** Mode HS-06 : la réponse définitive est un code SH6. */
    public ListAnswer answerHs6(Position raw, String zone) {
        if (raw == null || raw.getCode() == null) {
            return null;
        }
        String digits = digitsOf(raw.getCode());
        if (digits.isEmpty()) {
            return null;
        }
        String normZone = normalizeZone(zone);
        String justif = raw.getJustification();

        if (digits.length() >= 6) {
            String hs6 = digits.substring(0, 6);
            String desc = firstNonBlank(lookupHs6Description(normZone, hs6), raw.getDescription());
            return retained(hs6, desc, justif, ListAnswer.NIVEAU_SH6);
        }

        if (digits.length() >= 4) {
            String pos4 = digits.substring(0, 4);
            String pos4Desc = firstNonBlank(lookupPos4Description(normZone, pos4), raw.getDescription());
            List<Position> hs6List = getHs6ForPos4(normZone, pos4);
            if (hs6List.size() == 1) {
                Position only = hs6List.get(0);
                return retained(only.getCode(), firstNonBlank(lookupHs6Description(normZone, only.getCode()),
                        only.getDescription()), justif, ListAnswer.NIVEAU_SH6);
            }
            if (hs6List.size() > 1) {
                Position preferred = matchBestLeaf(hs6List, justif);
                if (preferred != null) {
                    return retained(preferred.getCode(), preferred.getDescription(), justif, ListAnswer.NIVEAU_SH6);
                }
                return toSpecify(pos4, pos4Desc, justif, ListAnswer.NIVEAU_POSITION4, hs6List.size(),
                        hs6List.size() + " sous-positions SH6 possibles sous " + pos4 + " : " + HINT_DECODAGE);
            }
            return toSpecify(pos4, pos4Desc, justif, ListAnswer.NIVEAU_POSITION4, 0,
                    "Aucune sous-position SH6 trouvée sous " + pos4 + ".");
        }

        return toSpecify(digits, raw.getDescription(), justif, ListAnswer.NIVEAU_CHAPITRE, null,
                "Code de niveau chapitre : précisez la désignation de l'article.");
    }

    private Position collapseSameChoice(List<Position> positions) {
        if (positions.size() < 2) {
            return null;
        }
        String justif = positions.get(0).getJustification();
        if (justif == null || justif.isBlank()) {
            return null;
        }
        String pos4 = null;
        for (Position p : positions) {
            String digits = digitsOf(p.getCode());
            if (digits.length() < 4 || !Objects.equals(justif, p.getJustification())) {
                return null;
            }
            String prefix = digits.substring(0, 4);
            if (pos4 == null) {
                pos4 = prefix;
            } else if (!pos4.equals(prefix)) {
                return null;
            }
        }
        log.debug("Propositions IA regroupées sous la position {} (même justification)", pos4);
        return new Position(pos4, null, justif);
    }

    private static ListAnswer retained(String code, String description, String justif, String niveau) {
        return new ListAnswer(code, description, justif, niveau, ListAnswer.STATUT_RETENU, 1, null);
    }

    private static ListAnswer toSpecify(String code, String description, String justif, String niveau,
                                        Integer nb, String commentaire) {
        return new ListAnswer(code, description, justif, niveau, ListAnswer.STATUT_A_PRECISER, nb, commentaire);
    }

    private List<Position> getHs6ForPos4(String zone, String pos4) {
        Map<String, Position> merged = new LinkedHashMap<>();
        if (tariffPositionService != null) {
            for (Position p : tariffPositionService.getDistinctHs6ForPos4(zone, pos4)) {
                String clean = digitsOf(p.getCode());
                if (clean.length() == 6) {
                    merged.putIfAbsent(clean, new Position(clean, p.getDescription()));
                }
            }
        }
        if (merged.isEmpty() && position6DzService != null) {
            for (Position6Dz p : position6DzService.getPosition6DzsByPrefix(pos4 + "%")) {
                String clean = digitsOf(p.getCode());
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
            String clean = digitsOf(row.getCode());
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

    private String lookupPos4Description(String zone, String pos4) {
        return tariffPositionService != null ? tariffPositionService.getDescription(zone, pos4) : null;
    }

    /**
     * Retourne la sous-position clairement désignée par la justification de l'IA (mots-clés),
     * ou null si aucune ne se détache (aucune correspondance ou égalité).
     */
    private Position matchBestLeaf(List<Position> leaves, String contextText) {
        Set<String> queryTokens = tokenizeForMatch(contextText);
        if (queryTokens.isEmpty()) {
            return null;
        }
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
        return (bestScore >= 1 && bestScore > secondBest) ? best : null;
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

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v;
            }
        }
        return null;
    }

    private static String digitsOf(String code) {
        return code == null ? "" : code.replaceAll("[^0-9]", "");
    }

    private static String normalizeZone(String zone) {
        return "EU".equalsIgnoreCase(zone) ? "EU" : "DZ";
    }

    /** Notation officielle : 1206.00, 1206.00.10, 1206.00.10.00. */
    static String formatCode(String digits) {
        if (digits == null) return "";
        return switch (digits.length()) {
            case 6 -> digits.substring(0, 4) + "." + digits.substring(4);
            case 8 -> digits.substring(0, 4) + "." + digits.substring(4, 6) + "." + digits.substring(6);
            case 10 -> digits.substring(0, 4) + "." + digits.substring(4, 6) + "." + digits.substring(6, 8)
                    + "." + digits.substring(8);
            default -> digits;
        };
    }

    private static Set<String> tokenizeForMatch(String text) {
        String norm = normalizeText(text);
        if (norm.isEmpty()) {
            return Collections.emptySet();
        }
        Set<String> tokens = new HashSet<>();
        for (String part : norm.split("\\s+")) {
            if (part.length() >= 4 && !STOP_WORDS.contains(part) && !part.chars().allMatch(Character::isDigit)) {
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
