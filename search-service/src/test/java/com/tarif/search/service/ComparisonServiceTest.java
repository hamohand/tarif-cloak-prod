package com.tarif.search.service;

import com.tarif.search.dto.NeighborAlternative;
import com.tarif.search.dto.NeighborComparisonResponse;
import com.tarif.search.model.Chapitre;
import com.tarif.search.service.ai.AiService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@DisplayName("ComparisonService — contre-vérification « Comparer avec les codes voisins »")
class ComparisonServiceTest {

    private final AiService aiService = mock(AiService.class);
    private final SectionService sectionService = mock(SectionService.class);
    private final ChapitreService chapitreService = mock(ChapitreService.class);
    private final Position4Service position4Service = mock(Position4Service.class);
    private final Position6DzService position6DzService = mock(Position6DzService.class);
    private final TariffPositionService tariffPositionService = mock(TariffPositionService.class);

    private final ComparisonService service = new ComparisonService(
            aiService, sectionService, chapitreService, position4Service, position6DzService, tariffPositionService);

    private void stubAromeData() {
        when(position6DzService.getDescription("210690")).thenReturn("Autres préparations alimentaires");
        when(position6DzService.getDescription("330210")).thenReturn("Mélanges de substances odoriférantes des types utilisés pour les industries alimentaires");
        when(position6DzService.getDescription("210610")).thenReturn("Concentrats de protéines et substances protéiques texturées");
        when(position4Service.getDescription("2106")).thenReturn("Préparations alimentaires non dénommées ni comprises ailleurs");
        when(position4Service.getDescription("3302")).thenReturn("Mélanges de substances odoriférantes");

        Chapitre ch21 = new Chapitre();
        ch21.setCode("21");
        ch21.setSection("04");
        ch21.setDescription("Préparations alimentaires diverses");
        ch21.setNote("Note 1 ch. 21 : Ce chapitre ne comprend pas les mélanges odoriférants du 33.02.");
        when(chapitreService.getChapitreByCode("21")).thenReturn(Optional.of(ch21));
        when(chapitreService.getDescription("21")).thenReturn(ch21.getDescription());
        when(chapitreService.getNote("21")).thenReturn(ch21.getNote());

        Chapitre ch33 = new Chapitre();
        ch33.setCode("33");
        ch33.setSection("06");
        ch33.setDescription("Huiles essentielles et résinoïdes");
        ch33.setNote("Note 2 ch. 33 : L'expression substances odoriférantes couvre les huiles essentielles.");
        when(chapitreService.getChapitreByCode("33")).thenReturn(Optional.of(ch33));
        when(chapitreService.getDescription("33")).thenReturn(ch33.getDescription());
        when(chapitreService.getNote("33")).thenReturn(ch33.getNote());

        when(sectionService.getDescription("06")).thenReturn("Produits des industries chimiques");
        when(sectionService.getNote("06")).thenReturn("Note 1 section VI.");
    }

    @Test
    @DisplayName("Rejette les codes inventés avant le temps 2, injecte les notes légales et passe en A_VERIFIER")
    void aromeAlimentaire_rejetteCodeInventeEtPasseEnAVerifier() {
        stubAromeData();

        // Temps 1 (modèle rapide = true) : 999999 n'existe pas dans la base, 210690 est déjà retenu -> seuls 330210 et 210610 doivent passer
        when(aiService.completeJson(eq("COMPARAISON_CANDIDATS"), anyString(), anyString(), anyInt(), eq(true)))
                .thenReturn("{\"candidates\": [\"999999\", \"210690\", \"210610\", \"330210\"]}");

        // Temps 2 (modèle principal = false) : retourne 210610 (ECARTE) puis 330210 (AUSSI_PLAUSIBLE) + tente un code inventé 888888
        when(aiService.completeJson(eq("COMPARAISON_ANALYSE"), anyString(), anyString(), anyInt(), eq(false)))
                .thenReturn("""
                        {
                          "codeRetenuPlusSolide": "210690",
                          "synthese": "Vérifiez si l'arôme est à base de substances odoriférantes.",
                          "alternatives": [
                            {
                              "code": "210610",
                              "verdict": "ECARTE",
                              "raison": "Concerne uniquement les concentrats de protéines.",
                              "source": "Libellé 2106.10",
                              "question": "",
                              "precisionSuggestion": ""
                            },
                            {
                              "code": "330210",
                              "verdict": "AUSSI_PLAUSIBLE",
                              "raison": "Relève du 3302 si la préparation est à base de substances odoriférantes.",
                              "source": "Note 2 du ch. 33 ; Note 1 du ch. 21",
                              "question": "Votre arôme est-il à base de substances odoriférantes ? Si oui -> 3302.10",
                              "precisionSuggestion": "à base de substances odoriférantes (huiles essentielles)"
                            },
                            {
                              "code": "888888",
                              "verdict": "PLUS_PLAUSIBLE",
                              "raison": "Hallucination",
                              "source": "Invention"
                            }
                          ]
                        }
                        """);

        NeighborComparisonResponse resp = service.compare(
                "Arôme alimentaire en poudre", "DZ", List.of("2106.90.99.00"));

        // Vérifier que les notes légales ont bien été fournies au temps 2 (modèle principal) et que 999999 n'y figure pas
        ArgumentCaptor<String> promptCaptor = ArgumentCaptor.forClass(String.class);
        verify(aiService).completeJson(eq("COMPARAISON_ANALYSE"), anyString(), promptCaptor.capture(), anyInt(), eq(false));
        String step2Prompt = promptCaptor.getValue();
        assertTrue(step2Prompt.contains("Note 2 ch. 33"));
        assertTrue(step2Prompt.contains("Note 1 ch. 21"));
        assertTrue(step2Prompt.contains("Note 1 section VI."));
        assertFalse(step2Prompt.contains("999999"));

        // Le code retenu 210690 est conservé (jamais remplacé) et statut = A_VERIFIER
        assertEquals(NeighborComparisonResponse.STATUT_A_VERIFIER, resp.getStatut());
        assertEquals(1, resp.getCodesRetenus().size());
        assertEquals("210690", resp.getCodesRetenus().get(0).getCode());
        assertEquals("2106.90", resp.getCodesRetenus().get(0).getFormattedCode());

        // 888888 est rejeté ; 330210 (AUSSI_PLAUSIBLE) est trié AVANT 210610 (ECARTE)
        assertEquals(2, resp.getAlternatives().size());
        assertEquals("330210", resp.getAlternatives().get(0).getCode());
        assertEquals("3302.10", resp.getAlternatives().get(0).getFormattedCode());
        assertEquals(NeighborAlternative.VERDICT_AUSSI_PLAUSIBLE, resp.getAlternatives().get(0).getVerdict());
        assertEquals("Mélanges de substances odoriférantes des types utilisés pour les industries alimentaires",
                resp.getAlternatives().get(0).getDescription());
        assertEquals("à base de substances odoriférantes (huiles essentielles)",
                resp.getAlternatives().get(0).getPrecisionSuggestion());
        assertEquals("210610", resp.getAlternatives().get(1).getCode());
        assertEquals(NeighborAlternative.VERDICT_ECARTE, resp.getAlternatives().get(1).getVerdict());
    }

    @Test
    @DisplayName("Aucun code voisin valide -> pas d'appel temps 2, statut CONFIRME et message dédié")
    void aucunVoisinValide_sauteTemps2() {
        when(position6DzService.getDescription("120600")).thenReturn("Graines de tournesol");
        when(aiService.completeJson(eq("COMPARAISON_CANDIDATS"), anyString(), anyString(), anyInt(), eq(true)))
                .thenReturn("{\"candidates\": [\"999999\"]}");

        NeighborComparisonResponse resp = service.compare("Graines de tournesol", "DZ", List.of("1206001000"));

        verify(aiService, never()).completeJson(eq("COMPARAISON_ANALYSE"), anyString(), anyString(), anyInt(), anyBoolean());
        assertEquals(NeighborComparisonResponse.STATUT_CONFIRME, resp.getStatut());
        assertTrue(resp.getAlternatives().isEmpty());
        assertEquals("Aucun code voisin crédible trouvé.", resp.getMessage());
    }

    @Test
    @DisplayName("Alternative PLUS_PLAUSIBLE placée en premier, statut A_VERIFIER, sans remplacer le code retenu")
    void plusPlausible_enTeteSansRemplacement() {
        stubAromeData();
        when(aiService.completeJson(eq("COMPARAISON_CANDIDATS"), anyString(), anyString(), anyInt(), eq(true)))
                .thenReturn("{\"candidates\": [\"210610\", \"330210\"]}");
        when(aiService.completeJson(eq("COMPARAISON_ANALYSE"), anyString(), anyString(), anyInt(), eq(false)))
                .thenReturn("""
                        {
                          "codeRetenuPlusSolide": "210690",
                          "synthese": "3302.10 paraît plus approprié.",
                          "alternatives": [
                            {"code": "210610", "verdict": "AUSSI_PLAUSIBLE", "raison": "R1", "source": "S1"},
                            {"code": "330210", "verdict": "PLUS_PLAUSIBLE", "raison": "R2", "source": "Note 2 ch. 33"}
                          ]
                        }
                        """);

        NeighborComparisonResponse resp = service.compare("Arôme vanille", "DZ", List.of("210690"));

        assertEquals(NeighborComparisonResponse.STATUT_A_VERIFIER, resp.getStatut());
        assertEquals("210690", resp.getCodesRetenus().get(0).getCode());
        assertEquals("330210", resp.getAlternatives().get(0).getCode());
        assertEquals(NeighborAlternative.VERDICT_PLUS_PLAUSIBLE, resp.getAlternatives().get(0).getVerdict());
    }

    @Test
    @DisplayName("Plusieurs codes retenus : indique le code retenu le plus solide")
    void plusieursCodesRetenus_indiqueLePlusSolide() {
        stubAromeData();
        when(aiService.completeJson(eq("COMPARAISON_CANDIDATS"), anyString(), anyString(), anyInt(), eq(true)))
                .thenReturn("{\"candidates\": [\"210610\"]}");
        when(aiService.completeJson(eq("COMPARAISON_ANALYSE"), anyString(), anyString(), anyInt(), eq(false)))
                .thenReturn("""
                        {
                          "codeRetenuPlusSolide": "330210",
                          "synthese": "3302.10 est le plus solide parmi les codes retenus.",
                          "alternatives": [
                            {"code": "210610", "verdict": "ECARTE", "raison": "Protéines uniquement.", "source": "Libellé 2106.10"}
                          ]
                        }
                        """);

        NeighborComparisonResponse resp = service.compare("Arôme alimentaire", "DZ", List.of("210690", "330210"));

        assertEquals(NeighborComparisonResponse.STATUT_CONFIRME, resp.getStatut());
        assertEquals("330210", resp.getCodeRetenuPlusSolide());
        assertFalse(resp.getCodesRetenus().get(0).isPlusSolide());
        assertTrue(resp.getCodesRetenus().get(1).isPlusSolide());
    }
}
