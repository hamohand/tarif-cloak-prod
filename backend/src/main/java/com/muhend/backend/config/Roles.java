package com.muhend.backend.config;

import java.util.List;

/**
 * Rôles applicatifs (realm roles Keycloak).
 *
 * <ul>
 *   <li>{@link #USER} + {@link #COLLABORATOR} : tout compte rattaché à une organisation (une seule).</li>
 *   <li>{@link #ORGANIZATION} : créateur et administrateur de son organisation.</li>
 *   <li>{@link #ADMIN} : administrateur du site entier.</li>
 *   <li>{@link #DESACTIVE} : compte qui n'a plus d'organisation (organisation supprimée ou
 *       collaborateur retiré). Le compte reste actif dans Keycloak et peut être réactivé
 *       par une invitation d'une autre organisation ou par une nouvelle inscription.</li>
 * </ul>
 */
public final class Roles {

    public static final String USER = "USER";
    public static final String COLLABORATOR = "COLLABORATOR";
    public static final String ORGANIZATION = "ORGANIZATION";
    public static final String ADMIN = "ADMIN";
    public static final String DESACTIVE = "DESACTIVE";

    /** Rôles d'un collaborateur. */
    public static final List<String> COLLABORATOR_ROLES = List.of(USER, COLLABORATOR);

    /** Rôles du créateur d'une organisation. */
    public static final List<String> ORGANIZATION_OWNER_ROLES = List.of(USER, COLLABORATOR, ORGANIZATION);

    private Roles() {
    }
}
