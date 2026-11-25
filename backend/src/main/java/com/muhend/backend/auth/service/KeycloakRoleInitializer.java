package com.muhend.backend.auth.service;

import com.muhend.backend.config.Roles;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Crée au démarrage les realm roles applicatifs manquants (aujourd'hui : DESACTIVE).
 * Un échec (Keycloak indisponible, droits insuffisants) est logué sans bloquer le démarrage.
 */
@Component
@ConditionalOnProperty(name = "auth.mode", havingValue = "keycloak", matchIfMissing = true)
@Slf4j
public class KeycloakRoleInitializer {

    private final KeycloakAdminService keycloakAdminService;

    public KeycloakRoleInitializer(KeycloakAdminService keycloakAdminService) {
        this.keycloakAdminService = keycloakAdminService;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void ensureApplicationRoles() {
        try {
            boolean created = keycloakAdminService.ensureRealmRoleExists(Roles.DESACTIVE,
                    "Compte sans organisation (organisation supprimée ou collaborateur retiré), réactivable");
            if (!created) {
                log.debug("Realm role {} déjà présent", Roles.DESACTIVE);
            }
        } catch (Exception e) {
            log.error("Impossible de vérifier/créer le realm role {} : {}. Créez-le manuellement dans Keycloak.",
                    Roles.DESACTIVE, e.getMessage());
        }
    }
}
