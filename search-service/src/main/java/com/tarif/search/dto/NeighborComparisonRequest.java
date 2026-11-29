package com.tarif.search.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * Requête de contre-vérification comparative (« Comparer avec les codes voisins »).
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class NeighborComparisonRequest {
    private String termeRecherche;
    private String zone;
    private List<String> codesRetenus;
}
