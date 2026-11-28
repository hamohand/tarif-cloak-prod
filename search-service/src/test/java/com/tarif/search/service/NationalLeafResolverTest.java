package com.tarif.search.service;

import com.tarif.search.model.ListAnswer;
import com.tarif.search.model.Position;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("NationalLeafResolver - règle de réponse standardisée des listes (temps réel et batch)")
class NationalLeafResolverTest {

    private final Position6DzService pos6 = mock(Position6DzService.class);
    private final Position10DzService pos10 = mock(Position10DzService.class);
    private final TariffPositionService tariff = mock(TariffPositionService.class);
    private final NationalLeafResolver resolver = new NationalLeafResolver(pos6, pos10, tariff);

    private void stubTournesolDz() {
        when(tariff.getDistinctHs6ForPos4("DZ", "1206")).thenReturn(List.of(
                new Position("120600", "Graines de tournesol, même concassées")));
        when(tariff.getContextPositionsForHs6("DZ", "120600")).thenReturn(List.of(
                new Position("1206001000", "- - - De semence"),
                new Position("", "- - - Autres :"),
                new Position("1206009100", "- - - - Importées par l'industrie alimentaire"),
                new Position("", "- - - - Autres :"),
                new Position("1206009910", "- - - - - En coques"),
                new Position("1206009920", "- - - - - Sans coques"),
                new Position("1206009990", "- - - - - Autres")));
    }

    @Test
    @DisplayName("A. Sous-position nationale exacte : code retenu")
    void casA_feuilleExacte() {
        when(tariff.getDescription("DZ", "1206009920")).thenReturn("- - - - - Sans coques");

        ListAnswer a = resolver.answerNational(new Position("1206.00.99.20", null), "DZ");

        assertEquals("1206009920", a.getCode());
        assertEquals(ListAnswer.STATUT_RETENU, a.getStatut());
        assertEquals(ListAnswer.NIVEAU_P10, a.getNiveau());
        assertEquals(1, a.getNbCodesNationaux());
    }

    @Test
    @DisplayName("B. SH6 avec une seule sous-position nationale : code national retenu")
    void casB_feuilleUnique() {
        when(tariff.getContextPositionsForHs6("DZ", "010121")).thenReturn(List.of(
                new Position("0101210000", "- - Reproducteurs de race pure")));

        ListAnswer a = resolver.answerNational(new Position("010121", null), "DZ");

        assertEquals("0101210000", a.getCode());
        assertEquals(ListAnswer.STATUT_RETENU, a.getStatut());
    }

    @Test
    @DisplayName("C. La justification désigne clairement une sous-position : code national retenu")
    void casC_justificationPrivilegie() {
        stubTournesolDz();

        ListAnswer a = resolver.answerNational(
                new Position("1206", null, "Graines de tournesol importées par l'industrie alimentaire"), "DZ");

        assertEquals("1206009100", a.getCode());
        assertEquals(ListAnswer.STATUT_RETENU, a.getStatut());
    }

    @Test
    @DisplayName("D. Tournesol (1206) sans justification discriminante : SH6 1206.00 à préciser (5 codes P10)")
    void casD_sh6APreciser() {
        stubTournesolDz();

        ListAnswer a = resolver.answerNational(new Position("1206", "Graines de tournesol, même concassées",
                "Correspond à l'intitulé de la position 1206 : Graines de tournesol, même concassées"), "DZ");

        assertEquals("120600", a.getCode());
        assertEquals(ListAnswer.NIVEAU_SH6, a.getNiveau());
        assertEquals(ListAnswer.STATUT_A_PRECISER, a.getStatut());
        assertEquals(5, a.getNbCodesNationaux());
        assertTrue(a.getCommentaire().contains("5 sous-positions P10 possibles sous 1206.00"));
    }

    @Test
    @DisplayName("D. Mots-clés ambigus (égalité entre sous-positions) : SH6 à préciser")
    void casD_justificationAmbigue() {
        stubTournesolDz();

        ListAnswer a = resolver.answerNational(new Position("120600", null, "Graines de tournesol en coques"), "DZ");

        // "coques" apparaît dans "En coques" et "Sans coques" -> aucune sous-position ne se détache
        assertEquals("120600", a.getCode());
        assertEquals(ListAnswer.STATUT_A_PRECISER, a.getStatut());
    }

    @Test
    @DisplayName("D. Deux subdivisions dont « Autres » : plus de choix arbitraire, SH6 à préciser")
    void casD_plusDHeuristiqueAutres() {
        when(tariff.getContextPositionsForHs6("EU", "080810")).thenReturn(List.of(
                new Position("08081010", "- - À cidre, en vrac"),
                new Position("08081080", "- - Autres")));

        ListAnswer a = resolver.answerNational(new Position("0808 10", null, "Pommes de table."), "EU");

        assertEquals("080810", a.getCode());
        assertEquals(ListAnswer.STATUT_A_PRECISER, a.getStatut());
        assertEquals(2, a.getNbCodesNationaux());
        assertTrue(a.getCommentaire().contains("NC8"));
    }

    @Test
    @DisplayName("E. Position 4 couvrant plusieurs SH6 : position 4 à préciser")
    void casE_position4APreciser() {
        when(tariff.getDescription("EU", "8544")).thenReturn("Fils, câbles isolés pour l'électricité");
        when(tariff.getDistinctHs6ForPos4("EU", "8544")).thenReturn(List.of(
                new Position("854442", "Munis de pièces de connexion"),
                new Position("854449", "Autres")));
        when(tariff.getContextPositionsForHs6("EU", "854442")).thenReturn(List.of(
                new Position("85444210", "- - - des types utilisés pour les télécommunications"),
                new Position("85444290", "- - - autres")));
        when(tariff.getContextPositionsForHs6("EU", "854449")).thenReturn(List.of(
                new Position("85444920", "- - - des types utilisés pour les télécommunications, tension <= 80 V"),
                new Position("85444993", "- - - autres, tension <= 80 V"),
                new Position("85444995", "- - - autres, tension > 80 V")));

        ListAnswer a = resolver.answerNational(new Position("8544", null, "Câble électrique isolé."), "EU");

        assertEquals("8544", a.getCode());
        assertEquals(ListAnswer.NIVEAU_POSITION4, a.getNiveau());
        assertEquals(ListAnswer.STATUT_A_PRECISER, a.getStatut());
        assertEquals(5, a.getNbCodesNationaux());
        assertTrue(a.getCommentaire().contains("2 sous-positions SH6 et 5 codes NC8"));
    }

    @Test
    @DisplayName("HS-06 : code SH6 retenu, position 4 multi-SH6 à préciser")
    void modeHs6() {
        when(tariff.getDistinctHs6ForPos4("DZ", "1806")).thenReturn(List.of(
                new Position("180610", "Poudre de cacao sucrée"),
                new Position("180620", "Autres préparations en blocs")));

        ListAnswer retenu = resolver.answerHs6(new Position("1806.10", null), "DZ");
        ListAnswer aPreciser = resolver.answerHs6(new Position("1806", null, "Chocolat."), "DZ");

        assertEquals("180610", retenu.getCode());
        assertEquals(ListAnswer.STATUT_RETENU, retenu.getStatut());
        assertEquals("1806", aPreciser.getCode());
        assertEquals(ListAnswer.STATUT_A_PRECISER, aPreciser.getStatut());
        assertEquals(2, aPreciser.getNbCodesNationaux());
    }

    @Test
    @DisplayName("Expansion d'un même choix (même position 4, même justification) regroupée en une réponse")
    void answerAll_regroupeLExpansionDUnMemeChoix() {
        stubTournesolDz();
        String justif = "Correspond à l'intitulé de la position 1206 : Graines de tournesol, même concassées";

        List<ListAnswer> answers = resolver.answerAll(List.of(
                new Position("1206001000", null, justif),
                new Position("1206009990", null, justif)), "DZ", true);

        assertEquals(1, answers.size());
        assertEquals("120600", answers.get(0).getCode());
        assertEquals(ListAnswer.STATUT_A_PRECISER, answers.get(0).getStatut());
    }

    @Test
    @DisplayName("Propositions distinctes de l'IA conservées dans l'ordre (principale + autres propositions)")
    void answerAll_conserveLesPropositionsDistinctes() {
        when(tariff.getDescription("DZ", "1206009920")).thenReturn("- - - - - Sans coques");
        when(tariff.getDescription("DZ", "1207999000")).thenReturn("- - - Autres");

        List<ListAnswer> answers = resolver.answerAll(List.of(
                new Position("1206009920", null, "Tournesol décortiqué."),
                new Position("1207999000", null, "Autres graines oléagineuses.")), "DZ", true);

        assertEquals(List.of("1206009920", "1207999000"), answers.stream().map(ListAnswer::getCode).toList());
    }
}
