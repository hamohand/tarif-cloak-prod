package com.tarif.search.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * Résumé d'un code SH6 retenu lors de la recherche initiale.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class RetainedCodeSummary implements Serializable {
    private static final long serialVersionUID = 1L;

    private String code;
    private String formattedCode;
    private String description;
    private boolean plusSolide;
}
