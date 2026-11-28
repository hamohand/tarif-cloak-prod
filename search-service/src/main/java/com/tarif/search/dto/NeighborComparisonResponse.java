package com.tarif.search.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * Réponse complète de la contre-vérification « Comparer avec les codes voisins ».
 * Le code retenu n'est jamais remplacé automatiquement : si une alternative est jugée
 * aussi plausible ou plus plausible, le statut passe à {@code A_VERIFIER}.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class NeighborComparisonResponse implements Serializable {
    private static final long serialVersionUID = 1L;

    public static final String STATUT_CONFIRME = "CONFIRME";
    public static final String STATUT_A_VERIFIER = "A_VERIFIER";

    private String termeRecherche;
    private String zone;
    private String statut;
    private String synthese;
    private String codeRetenuPlusSolide;
    private List<RetainedCodeSummary> codesRetenus = new ArrayList<>();
    private List<NeighborAlternative> alternatives = new ArrayList<>();
    private String message;
}
