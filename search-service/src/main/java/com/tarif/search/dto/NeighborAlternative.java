package com.tarif.search.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * Code SH6 voisin proposé par la contre-vérification IA et vérifié dans notre nomenclature.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class NeighborAlternative implements Serializable {
    private static final long serialVersionUID = 1L;

    public static final String VERDICT_ECARTE = "ECARTE";
    public static final String VERDICT_AUSSI_PLAUSIBLE = "AUSSI_PLAUSIBLE";
    public static final String VERDICT_PLUS_PLAUSIBLE = "PLUS_PLAUSIBLE";

    private String code;
    private String formattedCode;
    private String description;
    private String verdict;
    private String raison;
    private String source;
    private String question;
    private String precisionSuggestion;
}
