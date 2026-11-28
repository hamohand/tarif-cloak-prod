package com.tarif.search.service;

import com.tarif.search.model.Position;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("NationalLeafResolver - résolution des codes IA en sous-positions nationales (listes)")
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
    @DisplayName("P10 DZ : un code position 4 chiffres (1206) donne toutes les feuilles, 1206001000 en tête")
    void code4Chiffres_resoluEnFeuillesP10() {
        stubTournesolDz();

        List<Position> leaves = resolver.resolve(
                new Position("1206", "Graines de tournesol, même concassées",
                        "Correspond à l'intitulé de la position 1206 : Graines de tournesol, même concassées"),
                "DZ");

        assertEquals(List.of("1206001000", "1206009100", "1206009910", "1206009920", "1206009990"),
                leaves.stream().map(Position::getCode).toList());
    }

    @Test
    @DisplayName("P10 DZ : un code SH6 (120600) donne les feuilles P10 au lieu du code 6 chiffres")
    void code6Chiffres_resoluEnFeuillesP10() {
        stubTournesolDz();

        List<Position> leaves = resolver.resolveAll(
                List.of(new Position("120600", "Graines de tournesol, même concassées")), "DZ");

        assertEquals("1206001000", leaves.get(0).getCode());
        assertEquals(5, leaves.size());
    }

    @Test
    @DisplayName("P10 DZ : une feuille exacte retournée par l'IA est conservée seule")
    void feuilleExacte_conservee() {
        when(tariff.getDescription("DZ", "1206009920")).thenReturn("- - - - - Sans coques");

        List<Position> leaves = resolver.resolve(new Position("1206.00.99.20", null), "DZ");

        assertEquals(1, leaves.size());
        assertEquals("1206009920", leaves.get(0).getCode());
    }

    @Test
    @DisplayName("NC8 UE : un code 4 chiffres est résolu en codes NC8 à 8 chiffres")
    void code4Chiffres_resoluEnFeuillesNc8() {
        when(tariff.getDistinctHs6ForPos4("EU", "1206")).thenReturn(List.of(
                new Position("120600", "Graines de tournesol, même concassées")));
        when(tariff.getContextPositionsForHs6("EU", "120600")).thenReturn(List.of(
                new Position("12060010", "- destinées à l'ensemencement"),
                new Position("", "- autres:"),
                new Position("12060091", "- - décortiquées; en coques striées gris et blanc"),
                new Position("12060099", "- - autres")));

        List<Position> leaves = resolver.resolve(new Position("1206", null), "EU");

        assertEquals(List.of("12060010", "12060091", "12060099"),
                leaves.stream().map(Position::getCode).toList());
    }

    @Test
    @DisplayName("La feuille désignée par la justification IA est placée en tête")
    void justification_placeLaFeuilleEnTete() {
        stubTournesolDz();

        List<Position> leaves = resolver.resolve(
                new Position("120600", null, "Graines de tournesol importées par l'industrie alimentaire"), "DZ");

        assertEquals("1206009100", leaves.get(0).getCode());
        assertEquals(5, leaves.size());
    }

    @Test
    @DisplayName("Mots-clés ambigus (plusieurs feuilles à égalité) : l'ordre officiel est conservé")
    void justificationAmbigue_conserveOrdreOfficiel() {
        stubTournesolDz();

        List<Position> leaves = resolver.resolve(
                new Position("120600", null, "Graines de tournesol en coques"), "DZ");

        assertEquals("1206001000", leaves.get(0).getCode());
    }
}
