package com.muhend.backend.auth.service;

import com.muhend.backend.auth.dto.UserRegistrationRequest;
import com.muhend.backend.auth.model.PendingRegistration;
import com.muhend.backend.auth.repository.PendingRegistrationRepository;
import com.muhend.backend.config.Roles;
import com.muhend.backend.email.service.EmailService;
import com.muhend.backend.organization.dto.CreateCollaboratorRequest;
import com.muhend.backend.organization.model.Organization;
import com.muhend.backend.organization.repository.OrganizationRepository;
import com.muhend.backend.organization.repository.OrganizationUserRepository;
import com.muhend.backend.organization.service.CollaboratorService;
import com.muhend.backend.organization.service.OrganizationService;
import com.muhend.backend.pricing.service.PricingPlanService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Service pour gérer les inscriptions en attente de confirmation.
 */
@Service
@Slf4j
public class PendingRegistrationService {
    
    private final PendingRegistrationRepository pendingRegistrationRepository;
    private final OrganizationRepository organizationRepository;
    private final OrganizationService organizationService;
    private final CollaboratorService collaboratorService;
    private final KeycloakAdminService keycloakAdminService;
    private final EmailService emailService;
    private final PricingPlanService pricingPlanService;
    private final OrganizationUserRepository organizationUserRepository;
    private final AccountLifecycleService accountLifecycleService;

    @Value("${registration.confirmation.token.expiration.hours:24}")
    private int tokenExpirationHours;

    @Value("${frontend.url:http://localhost:4200}")
    private String frontendUrl;

    @Value("${registration.default-plan-name:Invité}")
    private String defaultPlanName;
    
    private static final SecureRandom secureRandom = new SecureRandom();
    
    public PendingRegistrationService(
            PendingRegistrationRepository pendingRegistrationRepository,
            OrganizationRepository organizationRepository,
            OrganizationService organizationService,
            CollaboratorService collaboratorService,
            KeycloakAdminService keycloakAdminService,
            EmailService emailService,
            PricingPlanService pricingPlanService,
            OrganizationUserRepository organizationUserRepository,
            AccountLifecycleService accountLifecycleService) {
        this.pendingRegistrationRepository = pendingRegistrationRepository;
        this.organizationRepository = organizationRepository;
        this.organizationService = organizationService;
        this.collaboratorService = collaboratorService;
        this.keycloakAdminService = keycloakAdminService;
        this.emailService = emailService;
        this.pricingPlanService = pricingPlanService;
        this.organizationUserRepository = organizationUserRepository;
        this.accountLifecycleService = accountLifecycleService;
    }

    /**
     * Retourne l'ID du compte Keycloak utilisant cet email (ou ce nom d'utilisateur), sinon null.
     */
    private String findExistingAccountId(String email, String username) {
        String accountId = keycloakAdminService.getUserIdByEmail(email);
        if (accountId == null && username != null && !username.isBlank()) {
            accountId = keycloakAdminService.getUserIdByUsername(username);
        }
        return accountId;
    }

    /**
     * Un compte existant est réutilisable s'il est DESACTIVE et n'a plus aucune organisation
     * (ni rattachement, ni organisation possédée).
     */
    private boolean isReusableAccount(String keycloakUserId) {
        return accountLifecycleService.isDeactivated(keycloakUserId)
                && organizationUserRepository.findByKeycloakUserId(keycloakUserId).isEmpty()
                && organizationRepository.findByKeycloakUserId(keycloakUserId).isEmpty();
    }
    
    /**
     * Crée une inscription en attente et envoie un email de confirmation.
     * Si l'email appartient à un compte DESACTIVE, ce compte sera réutilisé (et deviendra propriétaire).
     */
    @Transactional
    public PendingRegistration createPendingRegistration(UserRegistrationRequest request) {
        // Vérifier si l'organisation existe déjà
        boolean organizationExists = organizationRepository.existsByEmail(request.getOrganizationEmail());
        if (organizationExists) {
            throw new IllegalArgumentException("Une organisation avec cet email existe déjà. Veuillez vous connecter ou contacter l'administrateur.");
        }

        // Un compte existe déjà avec cet email : seul un compte DESACTIVE (sans organisation) est réutilisable
        String existingAccountId = findExistingAccountId(request.getOrganizationEmail(), request.getUsername());
        if (existingAccountId != null && !isReusableAccount(existingAccountId)) {
            throw new IllegalArgumentException("Un compte existe déjà avec cet email et il est rattaché à une organisation. Veuillez vous connecter.");
        }
        
        // Vérifier si un utilisateur avec cet email est déjà en cours d'inscription (non confirmé et non expiré)
        if (pendingRegistrationRepository.existsByEmailAndNotConfirmed(request.getEmail(), LocalDateTime.now())) {
            throw new IllegalArgumentException("Un utilisateur avec cet email est déjà en cours d'inscription.");
        }
        
        // Vérifier si une inscription en attente existe déjà pour cet email d'organisation (non confirmée)
        if (pendingRegistrationRepository.existsByOrganizationEmailAndNotConfirmed(request.getOrganizationEmail())) {
            throw new IllegalArgumentException("Une inscription en attente existe déjà pour cet email d'organisation.");
        }
        
        // Générer un token de confirmation
        String confirmationToken = generateConfirmationToken();
        
        // Créer l'inscription en attente
        log.info("=== Création PendingRegistration ===");
        log.info("Email utilisateur depuis request: {}", request.getEmail());
        log.info("Email organisation depuis request: {}", request.getOrganizationEmail());
        
        PendingRegistration pending = new PendingRegistration();
        pending.setUsername(request.getUsername());
        pending.setEmail(request.getEmail());
        pending.setFirstName(request.getFirstName());
        pending.setLastName(request.getLastName());
        pending.setPassword(request.getPassword()); // TODO: Hasher le mot de passe si nécessaire
        pending.setOrganizationPassword(request.getOrganizationPassword()); // TODO: Hasher si nécessaire
        pending.setOrganizationName(request.getOrganizationName());
        pending.setOrganizationEmail(request.getOrganizationEmail());
        pending.setOrganizationAddress(request.getOrganizationAddress() != null ? request.getOrganizationAddress().trim() : "");
        if (request.getOrganizationActivityDomain() != null && !request.getOrganizationActivityDomain().trim().isEmpty()) {
            pending.setOrganizationActivityDomain(request.getOrganizationActivityDomain().trim());
        }
        pending.setOrganizationCountry(request.getOrganizationCountry().toUpperCase());
        pending.setOrganizationPhone(request.getOrganizationPhone());
        Long planId = request.getPricingPlanId();
        if (planId == null) {
            String targetMarket = (request.getMarketVersion() != null && !request.getMarketVersion().trim().isEmpty())
                    ? request.getMarketVersion().trim().toUpperCase(java.util.Locale.ROOT)
                    : "DEFAULT";
            planId = pricingPlanService.findByNameAndMarket(defaultPlanName, targetMarket)
                    .map(com.muhend.backend.pricing.dto.PricingPlanDto::getId)
                    .orElse(null);
            if (planId != null) {
                log.info("Plan par défaut '{}' ({}) assigné automatiquement (id={})", defaultPlanName, targetMarket, planId);
            } else {
                log.warn("Plan par défaut '{}' introuvable — inscription sans plan", defaultPlanName);
            }
        }
        pending.setPricingPlanId(planId);
        if (request.getMarketVersion() != null && !request.getMarketVersion().trim().isEmpty()) {
            pending.setMarketVersion(request.getMarketVersion().trim());
        }
        pending.setConfirmationToken(confirmationToken);
        pending.setExpiresAt(LocalDateTime.now().plusHours(tokenExpirationHours));
        pending.setConfirmed(false);
        pending.setExistingKeycloakUserId(existingAccountId);
        
        log.info("Email utilisateur dans pending avant save: {}", pending.getEmail());
        log.info("Email organisation dans pending avant save: {}", pending.getOrganizationEmail());
        
        pending = pendingRegistrationRepository.save(pending);
        
        log.info("Email utilisateur dans pending après save: {}", pending.getEmail());
        log.info("Email organisation dans pending après save: {}", pending.getOrganizationEmail());
        log.info("Inscription en attente créée: id={}, organizationEmail={}, token={}", 
            pending.getId(), pending.getOrganizationEmail(), confirmationToken);
        
        // Envoyer l'email de confirmation
        sendConfirmationEmail(pending, false);
        
        return pending;
    }
    
    /**
     * Invite un collaborateur pour une organisation existante.
     * <ul>
     *   <li>Email sans compte : un compte sera créé à la confirmation (username = email).</li>
     *   <li>Email d'un compte DESACTIVE sans organisation : le compte sera réactivé et rattaché.</li>
     *   <li>Email d'un compte actif (dans une organisation) : refus, un collaborateur n'appartient qu'à une organisation.</li>
     * </ul>
     */
    @Transactional
    public PendingRegistration inviteCollaborator(String organizationKeycloakUserId,
                                                  CreateCollaboratorRequest request) {
        Organization organization = organizationRepository.findByKeycloakUserId(organizationKeycloakUserId)
                .orElseThrow(() -> new IllegalArgumentException("Aucune organisation associée à ce compte."));
        
        String email = request.getEmail().trim().toLowerCase();
        LocalDateTime now = LocalDateTime.now();
        if (pendingRegistrationRepository.existsByEmailAndNotConfirmed(email, now)) {
            throw new IllegalArgumentException("Une invitation en cours existe déjà pour cet email.");
        }
        String organizationEmail = organization.getEmail();
        if (organizationEmail != null && organizationEmail.equalsIgnoreCase(email)) {
            throw new IllegalArgumentException("L'email du collaborateur doit être différent de celui de l'organisation.");
        }
        
        String existingAccountId = findExistingAccountId(email, email);
        if (existingAccountId != null && !isReusableAccount(existingAccountId)) {
            throw new IllegalArgumentException(
                    "Cet email est déjà associé à un compte rattaché à une organisation. Un collaborateur ne peut appartenir qu'à une seule organisation.");
        }
        
        String confirmationToken = generateConfirmationToken();
        String temporaryPassword = generateTemporaryPassword();
        
        PendingRegistration pending = new PendingRegistration();
        pending.setUsername(email);
        pending.setEmail(email);
        pending.setFirstName(request.getFirstName());
        pending.setLastName(request.getLastName());
        pending.setPassword(temporaryPassword); // inutilisé pour un compte existant (mot de passe conservé)
        pending.setExistingKeycloakUserId(existingAccountId);
        pending.setOrganizationName(organization.getName());
        pending.setOrganizationEmail(organization.getEmail());
        pending.setOrganizationAddress(organization.getAddress() != null ? organization.getAddress() : "");
        if (organization.getActivityDomain() != null && !organization.getActivityDomain().trim().isEmpty()) {
            pending.setOrganizationActivityDomain(organization.getActivityDomain().trim());
        }
        pending.setOrganizationCountry(organization.getCountry());
        pending.setOrganizationPhone(organization.getPhone());
        pending.setOrganizationPassword(null);
        pending.setPricingPlanId(organization.getPricingPlanId());
        pending.setConfirmationToken(confirmationToken);
        pending.setExpiresAt(LocalDateTime.now().plusHours(tokenExpirationHours));
        pending.setConfirmed(false);
        
        pending = pendingRegistrationRepository.save(pending);
        
        sendCollaboratorInvitationEmail(pending, organization);
        return pending;
    }

    /**
     * Crée ou réactive immédiatement un collaborateur en mode local (sans SMTP ni confirmation par email).
     * Retourne un mot de passe temporaire copiable en un clic avec changement obligatoire à la première connexion.
     */
    @Transactional
    public Map<String, Object> createCollaboratorDirectOnPrem(
            String organizationKeycloakUserId,
            CreateCollaboratorRequest request,
            Integer maxUsersLimit) {
        Organization organization = organizationRepository.findByKeycloakUserId(organizationKeycloakUserId)
                .orElseThrow(() -> new IllegalArgumentException("Aucune organisation associée à ce compte."));

        if (maxUsersLimit != null) {
            int currentCount = organizationUserRepository.findByOrganizationId(organization.getId()).size();
            if (currentCount >= maxUsersLimit) {
                throw new IllegalArgumentException(
                        "Plafond d'utilisateurs de votre licence atteint (" + maxUsersLimit + " utilisateurs maximum).");
            }
        }

        String email = request.getEmail().trim().toLowerCase(Locale.ROOT);
        String organizationEmail = organization.getEmail();
        if (organizationEmail != null && organizationEmail.equalsIgnoreCase(email)) {
            throw new IllegalArgumentException("L'email du collaborateur doit être différent de celui de l'organisation.");
        }

        String existingAccountId = findExistingAccountId(email, email);
        String tempPassword = generateStrongTemporaryPassword(10);

        if (existingAccountId != null) {
            if (!isReusableAccount(existingAccountId)) {
                throw new IllegalArgumentException(
                        "Cet email est déjà associé à un compte rattaché à une organisation. Un collaborateur ne peut appartenir qu'à une seule organisation.");
            }
            collaboratorService.addUserToOrganization(organization.getId(), existingAccountId);
            keycloakAdminService.updateUserAttributes(existingAccountId, Map.of(
                    "account_type", List.of(Roles.COLLABORATOR),
                    "organization_email", List.of(organization.getEmail())
            ));
            accountLifecycleService.reactivate(existingAccountId, false);
            keycloakAdminService.resetPassword(existingAccountId, tempPassword, true);
        } else {
            jakarta.ws.rs.core.Response response = keycloakAdminService.createUser(
                    email,
                    email,
                    tempPassword,
                    request.getFirstName(),
                    request.getLastName(),
                    true,
                    true,
                    List.of("UPDATE_PASSWORD"),
                    Map.of(
                            "account_type", List.of(Roles.COLLABORATOR),
                            "organization_email", List.of(organization.getEmail())
                    ),
                    true
            );

            int status = response.getStatus();
            String keycloakUserId;
            if (status >= 200 && status < 300) {
                keycloakUserId = keycloakAdminService.getUserIdFromResponse(response);
                if (keycloakUserId == null) {
                    keycloakUserId = keycloakAdminService.getUserIdByUsername(email);
                }
                response.close();
            } else if (status == jakarta.ws.rs.core.Response.Status.CONFLICT.getStatusCode()) {
                response.close();
                throw new IllegalArgumentException("Un utilisateur avec cet email existe déjà.");
            } else {
                String errorBody = response.hasEntity() ? response.readEntity(String.class) : "N/A";
                response.close();
                throw new RuntimeException("Erreur lors de la création du compte (status=" + status + ", body=" + errorBody + ")");
            }

            if (keycloakUserId == null) {
                throw new RuntimeException("Impossible de récupérer l'identifiant du collaborateur créé.");
            }

            keycloakAdminService.assignRealmRoles(keycloakUserId, Roles.COLLABORATOR_ROLES);
            collaboratorService.addUserToOrganization(organization.getId(), keycloakUserId);
        }

        if (emailService.isEmailDeliveryEnabled()) {
            try {
                emailService.sendCollaboratorInvitationEmail(
                        email,
                        request.getFirstName(),
                        request.getLastName(),
                        email,
                        organization.getName(),
                        organization.getEmail(),
                        frontendUrl,
                        tempPassword
                );
            } catch (Exception e) {
                log.warn("[LOCAL] Email facultatif non envoyé à {} (collaborateur créé directement): {}",
                        email, e.getMessage());
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("message", "Collaborateur créé immédiatement. Transmettez-lui son email et son mot de passe temporaire (à modifier à la première connexion).");
        result.put("directCreated", true);
        result.put("username", email);
        result.put("collaboratorEmail", email);
        result.put("temporaryPassword", tempPassword);
        result.put("mustChangePassword", true);
        return result;
    }

    private String generateStrongTemporaryPassword(int length) {
        final String upper = "ABCDEFGHJKLMNPQRSTUVWXYZ";
        final String lower = "abcdefghjkmnpqrstuvwxyz";
        final String digits = "23456789";
        final String special = "!@#$%";
        final String all = upper + lower + digits + special;

        StringBuilder sb = new StringBuilder(length);
        sb.append(upper.charAt(secureRandom.nextInt(upper.length())));
        sb.append(lower.charAt(secureRandom.nextInt(lower.length())));
        sb.append(digits.charAt(secureRandom.nextInt(digits.length())));
        sb.append(special.charAt(secureRandom.nextInt(special.length())));
        for (int i = 4; i < length; i++) {
            sb.append(all.charAt(secureRandom.nextInt(all.length())));
        }
        return sb.toString();
    }
    
    /**
     * Envoie un OTP au collaborateur lorsqu'il clique sur le lien de confirmation.
     * L'OTP est généré à ce moment précis et envoyé à l'email du collaborateur.
     */
    @Transactional
    public String sendConfirmationOtp(String token) {
        PendingRegistration pending = pendingRegistrationRepository
                .findByConfirmationToken(token)
                .orElseThrow(() -> new IllegalArgumentException("Token de confirmation invalide"));

        if (pending.getConfirmed()) {
            throw new IllegalStateException("Cette invitation a déjà été utilisée");
        }
        if (pending.getExpiresAt().isBefore(LocalDateTime.now())) {
            throw new IllegalStateException("Le lien d'invitation a expiré");
        }

        String otp = generateOtp();
        pending.setOtpCode(otp);
        pending.setOtpExpiresAt(LocalDateTime.now().plusMinutes(10));
        pendingRegistrationRepository.save(pending);

        emailService.sendOtpEmail(pending.getEmail(), pending.getFirstName(), otp);
        log.info("OTP envoyé à {} pour la confirmation du token {}", pending.getEmail(), token);

        // Retourner l'email masqué pour l'affichage frontend
        return maskEmail(pending.getEmail());
    }

    /**
     * Confirme une inscription en attente et crée l'utilisateur et l'organisation.
     */
    @Transactional
    public void confirmRegistration(String token, String otp) {
        Optional<PendingRegistration> pendingOpt = pendingRegistrationRepository
            .findByConfirmationToken(token);

        if (pendingOpt.isEmpty()) {
            throw new IllegalArgumentException("Token de confirmation invalide");
        }

        PendingRegistration pending = pendingOpt.get();

        // Vérifier si déjà confirmé
        if (pending.getConfirmed()) {
            throw new IllegalStateException("Cette inscription a déjà été confirmée");
        }

        // Vérifier si le token a expiré
        if (pending.getExpiresAt().isBefore(LocalDateTime.now())) {
            throw new IllegalStateException("Le token de confirmation a expiré");
        }

        // --- OTP VÉRIFICATION SIMPLIFIÉE POUR MVP ---
        // Le contrôle par code OTP est temporairement désactivé.
        // L'utilisateur valide uniquement avec son lien.
        
        // Vérifier si l'organisation existe déjà
        Optional<Organization> existingOrg = organizationRepository
            .findByEmail(pending.getOrganizationEmail());
        
        if (existingOrg.isPresent()) {
            // Organisation existe déjà : créer uniquement l'utilisateur et l'associer
            log.info("Organisation existante trouvée: {}", existingOrg.get().getEmail());
            createUserAndAssociateToOrganization(pending, existingOrg.get().getId());
        } else {
            // Organisation n'existe pas : créer l'organisation et l'utilisateur
            log.info("Création d'une nouvelle organisation: {}", pending.getOrganizationEmail());
            createOrganizationAndUser(pending);
        }
        
        // Marquer comme confirmé
        pending.setConfirmed(true);
        pendingRegistrationRepository.save(pending);
        
        log.info("Inscription confirmée avec succès: token={}", token);
    }
    
    /**
     * Crée une organisation et un utilisateur.
     * Si l'inscription porte sur un compte DESACTIVE existant, ce compte est réutilisé.
     */
    private void createOrganizationAndUser(PendingRegistration pending) {
        if (pending.getExistingKeycloakUserId() != null) {
            createOrganizationForExistingAccount(pending);
            return;
        }
        try {
            log.info("=== Création du compte organisation ===");
            jakarta.ws.rs.core.Response orgResponse = keycloakAdminService.createUser(
                    pending.getOrganizationEmail(),
                    pending.getOrganizationEmail(),
                    pending.getOrganizationPassword(),
                    pending.getOrganizationName(),
                    null,
                    true,
                    true,
                    null,  // Pas d'action requise - l'utilisateur peut utiliser le mot de passe envoyé par email
                    java.util.Map.of("account_type", java.util.List.of(Roles.ORGANIZATION))
            );

            int orgStatus = orgResponse.getStatus();
            String organizationKeycloakUserId = null;
            if (orgStatus == jakarta.ws.rs.core.Response.Status.CREATED.getStatusCode()) {
                organizationKeycloakUserId = keycloakAdminService.getUserIdFromResponse(orgResponse);
                if (organizationKeycloakUserId == null) {
                    organizationKeycloakUserId = keycloakAdminService.getUserIdByUsername(pending.getOrganizationEmail());
                }
                orgResponse.close();
            } else if (orgStatus == jakarta.ws.rs.core.Response.Status.CONFLICT.getStatusCode()) {
                orgResponse.close();
                throw new IllegalStateException("Un compte existe déjà avec l'email " + pending.getOrganizationEmail()
                        + " et il est rattaché à une organisation.");
            } else {
                String errorBody = orgResponse.hasEntity() ? orgResponse.readEntity(String.class) : "N/A";
                orgResponse.close();
                throw new RuntimeException("Erreur lors de la création du compte organisation dans Keycloak (status="
                        + orgStatus + ", body=" + errorBody + ")");
            }

            if (organizationKeycloakUserId == null) {
                throw new RuntimeException("Impossible de récupérer l'ID Keycloak du compte organisation");
            }
            log.info("Compte Keycloak organisation créé/retourné: {}", organizationKeycloakUserId);

            // Rôles du créateur de l'organisation : ORGANIZATION + USER + COLLABORATOR
            keycloakAdminService.assignRealmRoles(organizationKeycloakUserId, Roles.ORGANIZATION_OWNER_ROLES);

            createOrganizationRecord(pending, organizationKeycloakUserId);

        } catch (Exception e) {
            log.error("Erreur lors de la création de l'organisation: {}", e.getMessage(), e);
            throw new RuntimeException("Erreur lors de la création: " + e.getMessage(), e);
        }
    }

    /**
     * Inscription publique avec l'email d'un compte DESACTIVE : le compte devient propriétaire
     * de la nouvelle organisation, avec le mot de passe saisi à l'inscription.
     */
    private void createOrganizationForExistingAccount(PendingRegistration pending) {
        String accountId = pending.getExistingKeycloakUserId();
        try {
            if (!isReusableAccount(accountId)) {
                throw new IllegalStateException("Ce compte a été rattaché à une organisation entre-temps.");
            }
            log.info("=== Réactivation du compte {} comme propriétaire d'une nouvelle organisation ===", accountId);

            createOrganizationRecord(pending, accountId);

            keycloakAdminService.resetPassword(accountId, pending.getOrganizationPassword());
            keycloakAdminService.updateUserAttributes(accountId, java.util.Map.of(
                    "account_type", java.util.List.of(Roles.ORGANIZATION),
                    "organization_email", java.util.List.of(pending.getOrganizationEmail())));
            accountLifecycleService.reactivate(accountId, true);
        } catch (Exception e) {
            log.error("Erreur lors de la réactivation du compte {}: {}", accountId, e.getMessage(), e);
            throw new RuntimeException("Erreur lors de la création: " + e.getMessage(), e);
        }
    }

    /**
     * Crée l'organisation en base et y rattache le compte propriétaire.
     */
    private Long createOrganizationRecord(PendingRegistration pending, String ownerKeycloakUserId) {
        com.muhend.backend.organization.dto.CreateOrganizationRequest orgRequest =
                new com.muhend.backend.organization.dto.CreateOrganizationRequest();
        orgRequest.setName(pending.getOrganizationName());
        orgRequest.setEmail(pending.getOrganizationEmail());
        orgRequest.setAddress(pending.getOrganizationAddress() != null ? pending.getOrganizationAddress().trim() : "");
        if (pending.getOrganizationActivityDomain() != null && !pending.getOrganizationActivityDomain().trim().isEmpty()) {
            orgRequest.setActivityDomain(pending.getOrganizationActivityDomain().trim());
        }
        orgRequest.setCountry(pending.getOrganizationCountry());
        orgRequest.setPhone(pending.getOrganizationPhone());
        orgRequest.setOrganizationPassword(pending.getOrganizationPassword());
        orgRequest.setKeycloakUserId(ownerKeycloakUserId);
        orgRequest.setPricingPlanId(pending.getPricingPlanId());
        if (pending.getMarketVersion() != null && !pending.getMarketVersion().trim().isEmpty()) {
            orgRequest.setMarketVersion(pending.getMarketVersion().trim());
        }

        var organizationDto = organizationService.createOrganization(orgRequest);
        log.info("Organisation créée: id={}, name={}", organizationDto.getId(), organizationDto.getName());

        // Associer le compte propriétaire à l'entité Organisation (pour les quotas/reporting)
        collaboratorService.addUserToOrganization(organizationDto.getId(), ownerKeycloakUserId);
        log.info("Compte organisation {} associé à l'organisation {}", ownerKeycloakUserId, organizationDto.getId());
        return organizationDto.getId();
    }
    
    /**
     * Crée un utilisateur et l'associe à une organisation existante.
     * Si l'invitation porte sur un compte DESACTIVE existant, ce compte est réactivé (mot de passe conservé).
     */
    private void createUserAndAssociateToOrganization(PendingRegistration pending, Long organizationId) {
        if (pending.getExistingKeycloakUserId() != null) {
            reactivateAccountAsCollaborator(pending, organizationId);
            return;
        }
        try {
            // 1. Créer l'utilisateur dans Keycloak
            log.info("=== Création utilisateur pour organisation existante ===");
            log.info("Email utilisateur depuis PendingRegistration: {}", pending.getEmail());
            log.info("Email organisation depuis PendingRegistration: {}", pending.getOrganizationEmail());
            
            jakarta.ws.rs.core.Response response = keycloakAdminService.createUser(
                    pending.getUsername(),
                    pending.getEmail(),
                    pending.getPassword(),
                    pending.getFirstName(),
                    pending.getLastName(),
                    true,
                    false,
                    null,  // Pas d'action requise - l'utilisateur peut utiliser le mot de passe envoyé par email
                    java.util.Map.of(
                            "account_type", java.util.List.of(Roles.COLLABORATOR),
                            "organization_email", java.util.List.of(pending.getOrganizationEmail())
                    )
            );
            int status = response.getStatus();
            String keycloakUserId = null;
            if (status == jakarta.ws.rs.core.Response.Status.CREATED.getStatusCode()) {
                keycloakUserId = keycloakAdminService.getUserIdFromResponse(response);
                if (keycloakUserId == null) {
                    keycloakUserId = keycloakAdminService.getUserIdByUsername(pending.getUsername());
                }
                response.close();
            } else if (status == jakarta.ws.rs.core.Response.Status.CONFLICT.getStatusCode()) {
                response.close();
                throw new IllegalStateException("Un compte existe déjà avec l'email " + pending.getEmail()
                        + " et il est rattaché à une organisation.");
            } else {
                String errorBody = response.hasEntity() ? response.readEntity(String.class) : "N/A";
                response.close();
                throw new RuntimeException("Erreur lors de la création de l'utilisateur dans Keycloak (status="
                        + status + ", body=" + errorBody + ")");
            }
            
            if (keycloakUserId == null) {
                throw new RuntimeException("Impossible de récupérer l'ID Keycloak de l'utilisateur créé");
            }
            
            log.info("Utilisateur Keycloak créé: {}", keycloakUserId);

            keycloakAdminService.assignRealmRoles(keycloakUserId, Roles.COLLABORATOR_ROLES);
            
            // 3. Associer l'utilisateur à l'organisation existante
            collaboratorService.addUserToOrganization(organizationId, keycloakUserId);
            log.info("Utilisateur {} associé à l'organisation existante {}", keycloakUserId, organizationId);
            
        } catch (Exception e) {
            log.error("Erreur lors de la création de l'utilisateur et de l'association: {}", e.getMessage(), e);
            throw new RuntimeException("Erreur lors de la création: " + e.getMessage(), e);
        }
    }

    /**
     * Invitation d'un compte DESACTIVE : rattachement à l'organisation et réactivation (mot de passe conservé).
     */
    private void reactivateAccountAsCollaborator(PendingRegistration pending, Long organizationId) {
        String accountId = pending.getExistingKeycloakUserId();
        try {
            if (!isReusableAccount(accountId)) {
                throw new IllegalStateException("Ce compte a été rattaché à une organisation entre-temps.");
            }
            log.info("=== Réactivation du compte {} comme collaborateur de l'organisation {} ===", accountId, organizationId);

            collaboratorService.addUserToOrganization(organizationId, accountId);

            keycloakAdminService.updateUserAttributes(accountId, java.util.Map.of(
                    "account_type", java.util.List.of(Roles.COLLABORATOR),
                    "organization_email", java.util.List.of(pending.getOrganizationEmail())));
            accountLifecycleService.reactivate(accountId, false);
        } catch (Exception e) {
            log.error("Erreur lors de la réactivation du compte {}: {}", accountId, e.getMessage(), e);
            throw new RuntimeException("Erreur lors de la réactivation: " + e.getMessage(), e);
        }
    }
    
    /**
     * Génère un token de confirmation sécurisé.
     */
    private String generateConfirmationToken() {
        byte[] randomBytes = new byte[32];
        secureRandom.nextBytes(randomBytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
    }
    
    private String generateTemporaryPassword() {
        // 8 chiffres aléatoires, ex: 47291836
        int code = 10_000_000 + secureRandom.nextInt(90_000_000);
        return String.valueOf(code);
    }
    
    /**
     * Envoie un email de confirmation.
     */
    private void sendConfirmationEmail(PendingRegistration pending, boolean organizationExists) {
        try {
            log.info("Tentative d'envoi d'email de confirmation pour l'inscription en attente id={}, organizationEmail={}", 
                pending.getId(), pending.getOrganizationEmail());
            
            String confirmationUrl = frontendUrl + "/auth/confirm-registration?token=" + pending.getConfirmationToken();
            log.debug("URL de confirmation générée: {}", confirmationUrl);
            
            if (organizationExists) {
                // Email pour rejoindre une organisation existante
                log.info("Envoi d'email pour rejoindre une organisation existante: {}", pending.getOrganizationName());
                emailService.sendRegistrationConfirmationEmail(
                    pending.getOrganizationEmail(),
                    pending.getEmail(),
                    pending.getOrganizationName(),
                    confirmationUrl,
                    true // isExistingOrganization
                );
            } else {
                // Email pour créer une nouvelle organisation
                log.info("Envoi d'email pour créer une nouvelle organisation: {}", pending.getOrganizationName());
                emailService.sendRegistrationConfirmationEmail(
                    pending.getOrganizationEmail(),
                    pending.getEmail(),
                    pending.getOrganizationName(),
                    confirmationUrl,
                    false // isExistingOrganization
                );
            }
            
            log.info("✓ Email de confirmation envoyé avec succès à: {}", pending.getOrganizationEmail());
        } catch (IllegalStateException e) {
            // Erreur de configuration SMTP
            log.error("✗ ERREUR DE CONFIGURATION SMTP lors de l'envoi de l'email de confirmation: {}", e.getMessage());
            log.error("✗ Détails: {}", e.getCause() != null ? e.getCause().getMessage() : "Aucun détail supplémentaire");
            // Ne pas faire échouer la création de l'inscription en attente, mais logger l'erreur
            throw new RuntimeException("Impossible d'envoyer l'email de confirmation. Configuration SMTP manquante ou incorrecte: " + e.getMessage(), e);
        } catch (Exception e) {
            log.error("✗ ERREUR lors de l'envoi de l'email de confirmation à {}: {}", 
                pending.getOrganizationEmail(), e.getMessage(), e);
            log.error("✗ Type d'exception: {}", e.getClass().getName());
            if (e.getCause() != null) {
                log.error("✗ Cause: {}", e.getCause().getMessage());
            }
            // Ne pas faire échouer la création de l'inscription en attente si l'email échoue
            // mais lever une exception pour que l'utilisateur soit informé
            throw new RuntimeException("Impossible d'envoyer l'email de confirmation: " + e.getMessage(), e);
        }
    }
    
    private void sendCollaboratorInvitationEmail(PendingRegistration pending, Organization organization) {
        try {
            log.info("Envoi d'une invitation collaborateur pour l'organisation {} ({})", organization.getName(), organization.getEmail());
            String confirmationUrl = frontendUrl + "/auth/confirm-registration?token=" + pending.getConfirmationToken();
            if (pending.getExistingKeycloakUserId() != null) {
                emailService.sendAccountReactivationInvitationEmail(
                        pending.getEmail(),
                        pending.getFirstName(),
                        organization.getName(),
                        confirmationUrl
                );
                return;
            }
            emailService.sendCollaboratorInvitationEmail(
                    pending.getEmail(),
                    pending.getFirstName(),
                    pending.getLastName(),
                    pending.getUsername(),
                    organization.getName(),
                    organization.getEmail(),
                    confirmationUrl,
                    pending.getPassword()
            );
        } catch (Exception e) {
            log.error("Erreur lors de l'envoi de l'invitation collaborateur à {}: {}", pending.getEmail(), e.getMessage(), e);
            throw new RuntimeException("Impossible d'envoyer l'invitation collaborateur: " + e.getMessage(), e);
        }
    }
    
    /**
     * Nettoie les inscriptions expirées (peut être appelé par un scheduled task).
     */
    @Transactional
    public void cleanupExpiredRegistrations() {
        LocalDateTime now = LocalDateTime.now();
        List<PendingRegistration> expired = pendingRegistrationRepository.findExpiredUnconfirmed(now);
        log.info("Nettoyage de {} inscriptions expirées", expired.size());
        pendingRegistrationRepository.deleteExpiredUnconfirmed(now);
    }
    
    /**
     * Tâche planifiée pour nettoyer automatiquement les inscriptions expirées.
     * Exécutée tous les jours à 2h du matin.
     */
    @Scheduled(cron = "0 0 2 * * ?") // Tous les jours à 2h du matin
    @Transactional
    public void scheduledCleanupExpiredRegistrations() {
        log.info("=== Nettoyage automatique des inscriptions expirées ===");
        try {
            cleanupExpiredRegistrations();
            log.info("✓ Nettoyage automatique terminé avec succès");
        } catch (Exception e) {
            log.error("✗ Erreur lors du nettoyage automatique des inscriptions expirées", e);
        }
    }
    
    /**
     * Supprime toutes les inscriptions en attente (non confirmées).
     * Méthode utilisée pour vider manuellement la liste des inscriptions en attente.
     * 
     * @return Le nombre d'inscriptions supprimées
     */
    @Transactional
    public long deleteAllPendingRegistrations() {
        long count = pendingRegistrationRepository.count();
        log.info("Suppression de toutes les inscriptions en attente ({} inscriptions)", count);
        pendingRegistrationRepository.deleteAll();
        log.info("✓ Toutes les inscriptions en attente ont été supprimées");
        return count;
    }

    /**
     * Récupère toutes les inscriptions en attente (non confirmées)
     * Inclut les inscriptions expirées pour que l'admin puisse les voir
     */
    public List<PendingRegistration> getAllPendingRegistrations() {
        return pendingRegistrationRepository.findAll().stream()
            .filter(pr -> pr.getConfirmed() == null || !pr.getConfirmed()) // Gérer les cas où confirmed pourrait être null
            .sorted((a, b) -> b.getCreatedAt().compareTo(a.getCreatedAt())) // Plus récentes en premier
            .collect(Collectors.toList());
    }
    
    /**
     * Supprime une inscription en attente spécifique par son ID
     * @param id ID de l'inscription en attente à supprimer
     * @throws IllegalArgumentException si l'inscription n'existe pas ou si l'ID est null
     */
    @Transactional
    public void deletePendingRegistration(Long id) {
        if (id == null) {
            throw new IllegalArgumentException("L'ID de l'inscription en attente ne peut pas être null");
        }
        Optional<PendingRegistration> pendingOpt = pendingRegistrationRepository.findById(id);
        if (pendingOpt.isEmpty()) {
            throw new IllegalArgumentException("Inscription en attente non trouvée avec l'ID: " + id);
        }
        pendingRegistrationRepository.deleteById(id);
        log.info("Inscription en attente supprimée: id={}", id);
    }

    private String generateOtp() {
        int code = 100000 + new SecureRandom().nextInt(900000);
        return String.valueOf(code);
    }

    private String maskEmail(String email) {
        int at = email.indexOf('@');
        if (at <= 1) return email;
        String local = email.substring(0, at);
        String domain = email.substring(at);
        String masked = local.charAt(0) + "*".repeat(Math.min(local.length() - 1, 4)) + domain;
        return masked;
    }
}

