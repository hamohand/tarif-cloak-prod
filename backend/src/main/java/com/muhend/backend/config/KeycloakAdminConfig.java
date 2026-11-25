package com.muhend.backend.config;

import org.keycloak.OAuth2Constants;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.admin.client.KeycloakBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConditionalOnProperty(name = "auth.mode", havingValue = "keycloak", matchIfMissing = true)
public class KeycloakAdminConfig {

    private static final Logger logger = LoggerFactory.getLogger(KeycloakAdminConfig.class);

    @Value("${keycloak.admin.server-url}")
    private String serverUrl;

    @Value("${keycloak.admin.realm}")
    private String realm;

    @Value("${keycloak.admin.client-id}")
    private String clientId;

    @Value("${keycloak.admin.client-secret}")
    private String clientSecret;

    @Bean
    public Keycloak keycloak() {
        logger.info("Configuring Keycloak Admin Client:");
        logger.info("  Server URL: {}", serverUrl);
        logger.info("  Realm: {}", realm);
        logger.info("  Client ID: {}", clientId);

        // Créer le client SANS tester la connexion
        // La connexion sera établie lors de la première utilisation
        return KeycloakBuilder.builder()
            .serverUrl(serverUrl)
            .realm(realm)
            .grantType(OAuth2Constants.CLIENT_CREDENTIALS)
            .clientId(clientId)
            .clientSecret(clientSecret)
            .build();
    }
}