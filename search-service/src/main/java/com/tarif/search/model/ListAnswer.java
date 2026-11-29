package com.tarif.search.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;

/**
 * Réponse standardisée des recherches par listes (temps réel et batch).
 *
 * - {@code statut = CODE_RETENU} : code définitif (code national P10 / NC8, ou code SH6 en mode HS-06) ;
 * - {@code statut = A_PRECISER} : aucune sous-position n'est privilégiée, le code retourné est le plus
 *   petit niveau commun (SH6 ou position 4) et {@code nbCodesNationaux} indique le nombre de codes possibles.
 */
@Data
@NoArgsConstructor
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
@JsonIgnoreProperties(ignoreUnknown = true)
public class ListAnswer extends Position {

    private static final long serialVersionUID = 1L;

    public static final String STATUT_RETENU = "CODE_RETENU";
    public static final String STATUT_A_PRECISER = "A_PRECISER";

    public static final String NIVEAU_P10 = "P10";
    public static final String NIVEAU_NC8 = "NC8";
    public static final String NIVEAU_SH6 = "SH6";
    public static final String NIVEAU_POSITION4 = "POSITION4";
    public static final String NIVEAU_CHAPITRE = "CHAPITRE";

    /** P10, NC8, SH6, POSITION4 ou CHAPITRE. */
    private String niveau;
    /** CODE_RETENU ou A_PRECISER. */
    private String statut;
    /** Nombre de codes possibles sous le code retourné (1 si le code est retenu). */
    private Integer nbCodesNationaux;
    /** Commentaire explicatif (comment préciser / décoder le code). */
    private String commentaire;

    public ListAnswer(String code, String description, String justification,
                      String niveau, String statut, Integer nbCodesNationaux, String commentaire) {
        super(code, description, justification);
        this.niveau = niveau;
        this.statut = statut;
        this.nbCodesNationaux = nbCodesNationaux;
        this.commentaire = commentaire;
    }
}
