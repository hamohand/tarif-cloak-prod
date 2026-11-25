package com.muhend.backend.box;

import com.muhend.backend.auth.service.KeycloakAdminService;
import com.muhend.backend.config.Roles;
import com.muhend.backend.organization.dto.CreateOrganizationRequest;
import com.muhend.backend.organization.dto.OrganizationDto;
import com.muhend.backend.organization.repository.OrganizationRepository;
import com.muhend.backend.organization.service.CollaboratorService;
import com.muhend.backend.organization.service.OrganizationService;
import jakarta.ws.rs.core.Response;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Initialise automatiquement l'organisation cliente unique et son compte propriétaire
 * au premier démarrage de l'édition locale (fonctionne en mode JWT local comme avec Keycloak).
 */
@Component
@ConditionalOnProperty(name = "box.bootstrap.enabled", havingValue = "true")
@RequiredArgsConstructor
@Slf4j
public class BoxBootstrapInitializer implements ApplicationRunner {

    private final OrganizationRepository organizationRepository;
    private final OrganizationService organizationService;
    private final CollaboratorService collaboratorService;
    private final KeycloakAdminService keycloakAdminService;

    @Value("${box.bootstrap.org-name:}")
    private String orgName;

    @Value("${box.bootstrap.org-email:}")
    private String orgEmail;

    @Value("${box.bootstrap.org-password:}")
    private String orgPassword;

    @Value("${box.bootstrap.org-address:Algérie}")
    private String orgAddress;

    @Value("${box.bootstrap.org-phone:+213000000000}")
    private String orgPhone;

    @Value("${box.bootstrap.org-activity-domain:Commerce International}")
    private String orgActivityDomain;

    @Override
    public void run(ApplicationArguments args) {
        if (organizationRepository.count() > 0) {
            log.info("[LOCAL] Organisation déjà initialisée, bootstrap ignoré.");
            return;
        }
        if (isBlank(orgName) || isBlank(orgEmail) || isBlank(orgPassword)) {
            log.warn("[LOCAL] Bootstrap ignoré : ORG_NAME, ORG_EMAIL ou ORG_PASSWORD non renseigné.");
            return;
        }

        String trimmedEmail = orgEmail.trim().toLowerCase(java.util.Locale.ROOT);
        String trimmedName = orgName.trim();
        int maxAttempts = 6;

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                if (organizationRepository.count() > 0) {
                    return;
                }
                String accountId = keycloakAdminService.getUserIdByEmail(trimmedEmail);
                if (accountId == null) {
                    accountId = keycloakAdminService.getUserIdByUsername(trimmedEmail);
                }

                if (accountId == null) {
                    Response response = keycloakAdminService.createUser(
                            trimmedEmail,
                            trimmedEmail,
                            orgPassword,
                            trimmedName,
                            null,
                            true,
                            true,
                            null,
                            Map.of("account_type", List.of(Roles.ORGANIZATION)),
                            false
                    );
                    int status = response.getStatus();
                    if (status >= 200 && status < 300) {
                        accountId = keycloakAdminService.getUserIdFromResponse(response);
                        response.close();
                    } else if (status == Response.Status.CONFLICT.getStatusCode()) {
                        response.close();
                        accountId = keycloakAdminService.getUserIdByEmail(trimmedEmail);
                        if (accountId == null) {
                            accountId = keycloakAdminService.getUserIdByUsername(trimmedEmail);
                        }
                    } else {
                        String err = response.hasEntity() ? response.readEntity(String.class) : "N/A";
                        response.close();
                        throw new IllegalStateException("Auth status=" + status + ", body=" + err);
                    }
                }

                if (accountId == null) {
                    accountId = keycloakAdminService.getUserIdByUsername(trimmedEmail);
                }
                if (accountId == null) {
                    throw new IllegalStateException("Impossible de résoudre l'identifiant pour " + trimmedEmail);
                }

                keycloakAdminService.assignRealmRoles(accountId, Roles.ORGANIZATION_OWNER_ROLES);

                String safeAddress = (!isBlank(orgAddress) && orgAddress.trim().length() >= 5)
                        ? orgAddress.trim()
                        : "Algérie";
                String safePhone = (!isBlank(orgPhone) && orgPhone.trim().length() >= 5)
                        ? orgPhone.trim()
                        : "+213000000000";

                CreateOrganizationRequest req = new CreateOrganizationRequest();
                req.setName(trimmedName);
                req.setEmail(trimmedEmail);
                req.setAddress(safeAddress);
                req.setPhone(safePhone);
                req.setCountry("DZ");
                req.setMarketVersion("DZ");
                req.setActivityDomain(isBlank(orgActivityDomain) ? "Commerce International" : orgActivityDomain.trim());
                req.setOrganizationPassword(orgPassword);
                req.setKeycloakUserId(accountId);

                OrganizationDto created = organizationService.createOrganization(req);
                collaboratorService.addUserToOrganization(created.getId(), accountId);

                log.info("[LOCAL] Organisation initiale '{}' ({}) prête (id={}).",
                        created.getName(), created.getEmail(), created.getId());
                return;
            } catch (Exception e) {
                if (attempt < maxAttempts) {
                    log.warn("[LOCAL] Attente disponibilité auth pour le bootstrap ({}/{}): {}",
                            attempt, maxAttempts, e.getMessage());
                    try {
                        Thread.sleep(3000L);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                } else {
                    log.error("[LOCAL] Erreur lors du bootstrap de l'organisation initiale (non bloquant): {}",
                            e.getMessage(), e);
                }
            }
        }
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
