package com.tarif.search.service.ai;

import com.tarif.search.model.UsageInfo;

/**
 * Interface commune pour tous les providers IA.
 */
public interface AiProvider {

    /**
     * Envoie une requête à l'IA et retourne la réponse.
     *
     * @param titre             Le titre/niveau de la recherche (SECTIONS, CHAPITRES, etc.)
     * @param question          Le prompt complet avec le RAG
     * @param withJustification Si true, demande des justifications dans la réponse
     * @param niveau            Le nom du niveau (pour adapter system message et max_tokens)
     * @return La réponse JSON de l'IA
     */
    String demanderAiAide(String titre, String question, boolean withJustification, String niveau);

    /**
     * Variante permettant au provider d'utiliser un modèle rapide/économique sur les niveaux
     * larges (SECTIONS / CHAPITRES) en première tentative, puis d'escalader vers le modèle principal.
     */
    default String demanderAiAide(String titre, String question, boolean withJustification, String niveau, boolean allowFastModel) {
        return demanderAiAide(titre, question, withJustification, niveau);
    }

    /**
     * Envoie une requête JSON libre avec prompt système et utilisateur personnalisés.
     * Par défaut sur le modèle principal ({@code allowFastModel = false}).
     */
    default String completeJson(String titre, String systemPrompt, String userPrompt, int maxTokens) {
        return completeJson(titre, systemPrompt, userPrompt, maxTokens, false);
    }

    /**
     * Variante autorisant le modèle rapide/économique (ex. Temps 1 de la contre-vérification comparative),
     * avec repli automatique sur le modèle principal si le modèle rapide est indisponible.
     */
    default String completeJson(String titre, String systemPrompt, String userPrompt, int maxTokens, boolean allowFastModel) {
        throw new UnsupportedOperationException("completeJson non implémenté pour ce provider");
    }

    /**
     * Récupère les informations d'utilisation de la dernière requête.
     */
    UsageInfo getLastUsageInfo();

    /**
     * Nettoie les informations d'utilisation.
     */
    void clearUsageInfo();
}
