package com.muhend.backend.auth.service;

import com.muhend.backend.config.Roles;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Cycle de vie des comptes vis-à-vis des organisations.
 *
 * <ul>
 *   <li>{@link #markAsDeactivated(String)} : le compte n'a plus d'organisation. Il garde USER,
 *       perd ORGANIZATION et COLLABORATOR et reçoit DESACTIVE. Le compte Keycloak reste actif
 *       pour pouvoir être réactivé plus tard. Un compte ADMIN n'est jamais modifié.</li>
 *   <li>{@link #reactivate(String, boolean)} : le compte rejoint (collaborateur) ou crée
 *       (propriétaire) une organisation. DESACTIVE est retiré et les rôles sont rendus.</li>
 * </ul>
 */
@Service
@Slf4j
public class AccountLifecycleService {

    private final KeycloakAdminService keycloakAdminService;

    public AccountLifecycleService(KeycloakAdminService keycloakAdminService) {
        this.keycloakAdminService = keycloakAdminService;
    }

    /**
     * Indique si le compte porte le rôle DESACTIVE.
     */
    public boolean isDeactivated(String keycloakUserId) {
        return keycloakAdminService.getRealmRoleNames(keycloakUserId).contains(Roles.DESACTIVE);
    }

    /**
     * Marque un compte orphelin (sans organisation) comme DESACTIVE.
     *
     * @return true si le compte a été marqué, false s'il a été ignoré (ADMIN)
     */
    public boolean markAsDeactivated(String keycloakUserId) {
        List<String> roles = keycloakAdminService.getRealmRoleNames(keycloakUserId);
        if (roles.contains(Roles.ADMIN)) {
            log.info("Compte {} ADMIN : non marqué DESACTIVE", keycloakUserId);
            return false;
        }
        keycloakAdminService.removeRealmRoles(keycloakUserId, List.of(Roles.ORGANIZATION, Roles.COLLABORATOR));
        keycloakAdminService.assignRealmRoles(keycloakUserId, List.of(Roles.USER, Roles.DESACTIVE));
        log.info("Compte {} marqué DESACTIVE (plus d'organisation)", keycloakUserId);
        return true;
    }

    /**
     * Réactive un compte : retire DESACTIVE, rend USER + COLLABORATOR (+ ORGANIZATION si propriétaire)
     * et s'assure que le compte est activé dans Keycloak.
     */
    public void reactivate(String keycloakUserId, boolean owner) {
        keycloakAdminService.removeRealmRoles(keycloakUserId, List.of(Roles.DESACTIVE));
        keycloakAdminService.assignRealmRoles(keycloakUserId,
                owner ? Roles.ORGANIZATION_OWNER_ROLES : Roles.COLLABORATOR_ROLES);
        keycloakAdminService.enableUser(keycloakUserId);
        log.info("Compte {} réactivé ({})", keycloakUserId, owner ? "propriétaire" : "collaborateur");
    }
}
