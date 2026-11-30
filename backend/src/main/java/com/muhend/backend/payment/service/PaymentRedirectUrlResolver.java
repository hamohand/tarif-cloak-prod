package com.muhend.backend.payment.service;

import java.net.URI;
import java.util.Locale;

/**
 * Résout et sécurise les URLs de redirection success/cancel transmises aux passerelles de paiement
 * afin d'empêcher toute redirection ouverte (open redirect) vers un domaine externe.
 */
public final class PaymentRedirectUrlResolver {

    private PaymentRedirectUrlResolver() {
    }

    public static String normalizeBaseUrl(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            return "https://tarif.enclume-numerique.com";
        }
        String trimmed = baseUrl.trim();
        while (trimmed.endsWith("/") && trimmed.length() > 1) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    /**
     * Valide ou construit une URL de redirection autorisée (même origine que {@code baseUrl}
     * ou chemin relatif commençant par {@code /}).
     */
    public static String resolveRedirectUrl(String requestedUrl, String baseUrl, String defaultPath) {
        String normalizedBase = normalizeBaseUrl(baseUrl);
        String normalizedDefaultPath = (defaultPath != null && defaultPath.startsWith("/"))
                ? defaultPath
                : "/" + (defaultPath != null ? defaultPath : "");

        if (requestedUrl == null || requestedUrl.isBlank()) {
            return normalizedBase + normalizedDefaultPath;
        }

        String trimmed = requestedUrl.trim();
        if (trimmed.startsWith("/") && !trimmed.startsWith("//")) {
            return normalizedBase + trimmed;
        }

        URI baseUri;
        URI requestedUri;
        try {
            baseUri = URI.create(normalizedBase);
            requestedUri = URI.create(trimmed);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("URL de redirection invalide", e);
        }

        String reqScheme = requestedUri.getScheme() != null
                ? requestedUri.getScheme().toLowerCase(Locale.ROOT)
                : "";
        if ((!"http".equals(reqScheme) && !"https".equals(reqScheme)) || requestedUri.getHost() == null) {
            throw new IllegalArgumentException("URL de redirection non autorisée");
        }

        String baseScheme = baseUri.getScheme() != null ? baseUri.getScheme().toLowerCase(Locale.ROOT) : "";
        boolean sameScheme = reqScheme.equals(baseScheme);
        boolean sameHost = baseUri.getHost() != null
                && requestedUri.getHost().equalsIgnoreCase(baseUri.getHost());
        boolean samePort = effectivePort(requestedUri) == effectivePort(baseUri);

        if (!sameScheme || !sameHost || !samePort) {
            throw new IllegalArgumentException("URL de redirection non autorisée (origine différente du site)");
        }

        return trimmed;
    }

    private static int effectivePort(URI uri) {
        if (uri.getPort() != -1) {
            return uri.getPort();
        }
        if ("https".equalsIgnoreCase(uri.getScheme())) {
            return 443;
        }
        if ("http".equalsIgnoreCase(uri.getScheme())) {
            return 80;
        }
        return -1;
    }
}
