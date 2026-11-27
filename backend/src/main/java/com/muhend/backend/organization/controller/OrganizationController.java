package com.muhend.backend.organization.controller;

import com.muhend.backend.organization.dto.ActivatePlanRequest;
import com.muhend.backend.organization.dto.AddUserToOrganizationRequest;
import com.muhend.backend.organization.dto.ChangePricingPlanRequest;
import com.muhend.backend.organization.dto.CreateOrganizationRequest;
import com.muhend.backend.organization.dto.OrganizationDto;
import com.muhend.backend.organization.dto.OrganizationUserDto;
import com.muhend.backend.organization.dto.UpdateOrganizationRequest;
import com.muhend.backend.organization.dto.UpdateQuotaRequest;
import com.muhend.backend.organization.service.CollaboratorService;
import com.muhend.backend.organization.service.OrganizationService;
import com.muhend.backend.organization.service.PlanChangeService;
import com.muhend.backend.organization.service.QuotaService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * Contrôleur pour gérer les organisations.
 * Phase 2 MVP : Association Utilisateur → Entreprise
 * Tous les endpoints nécessitent le rôle ADMIN.
 */
@RestController
@RequestMapping("/admin/organizations")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "Organizations", description = "Gestion des organisations (nécessite le rôle ADMIN)")
public class OrganizationController {
    
    private final OrganizationService organizationService;
    private final CollaboratorService collaboratorService;
    private final QuotaService quotaService;
    private final PlanChangeService planChangeService;
    private final com.muhend.backend.admin.service.OrganizationDeletionService organizationDeletionService;
    
    @PostMapping
    @Operation(
        summary = "Créer une organisation",
        description = "Crée une nouvelle organisation. Nécessite le rôle ADMIN.",
        security = @SecurityRequirement(name = "bearerAuth")
    )
    public ResponseEntity<OrganizationDto> createOrganization(@Valid @RequestBody CreateOrganizationRequest request) {
        OrganizationDto organization = organizationService.createOrganization(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(organization);
    }
    
    @GetMapping
    @Operation(
        summary = "Lister toutes les organisations",
        description = "Retourne la liste de toutes les organisations avec le nombre d'utilisateurs. Nécessite le rôle ADMIN.",
        security = @SecurityRequirement(name = "bearerAuth")
    )
    public ResponseEntity<List<OrganizationDto>> getAllOrganizations() {
        List<OrganizationDto> organizations = organizationService.getAllOrganizations();
        return ResponseEntity.ok(organizations);
    }
    
    @GetMapping("/{id}")
    @Operation(
        summary = "Récupérer une organisation",
        description = "Retourne les détails d'une organisation. Nécessite le rôle ADMIN.",
        security = @SecurityRequirement(name = "bearerAuth")
    )
    public ResponseEntity<OrganizationDto> getOrganization(@PathVariable Long id) {
        OrganizationDto organization = organizationService.getOrganizationById(id);
        return ResponseEntity.ok(organization);
    }
    
    @PostMapping("/{id}/users")
    @Operation(
        summary = "Ajouter un utilisateur à une organisation",
        description = "Associe un utilisateur Keycloak à une organisation. Nécessite le rôle ADMIN.",
        security = @SecurityRequirement(name = "bearerAuth")
    )
    public ResponseEntity<OrganizationUserDto> addUserToOrganization(
            @PathVariable Long id,
            @Valid @RequestBody AddUserToOrganizationRequest request) {
        OrganizationUserDto organizationUser = collaboratorService.addUserToOrganization(id, request.getKeycloakUserId());
        return ResponseEntity.status(HttpStatus.CREATED).body(organizationUser);
    }
    
    @DeleteMapping("/{id}/users/{keycloakUserId}")
    @Operation(
        summary = "Retirer un utilisateur d'une organisation",
        description = "Retire un utilisateur d'une organisation. Nécessite le rôle ADMIN.",
        security = @SecurityRequirement(name = "bearerAuth")
    )
    public ResponseEntity<Map<String, String>> removeUserFromOrganization(
            @PathVariable Long id,
            @PathVariable String keycloakUserId) {
        collaboratorService.removeUserFromOrganization(id, keycloakUserId);
        return ResponseEntity.ok(Map.of(
            "message", "Utilisateur retiré de l'organisation avec succès",
            "organizationId", id.toString(),
            "keycloakUserId", keycloakUserId
        ));
    }
    
    @GetMapping("/{id}/users")
    @Operation(
        summary = "Lister les utilisateurs d'une organisation",
        description = "Retourne la liste de tous les utilisateurs d'une organisation. Nécessite le rôle ADMIN.",
        security = @SecurityRequirement(name = "bearerAuth")
    )
    public ResponseEntity<List<OrganizationUserDto>> getUsersByOrganization(@PathVariable Long id) {
        List<OrganizationUserDto> users = organizationService.getUsersByOrganization(id);
        return ResponseEntity.ok(users);
    }
    
    @GetMapping("/user/{keycloakUserId}")
    @Operation(
        summary = "Lister les organisations d'un utilisateur",
        description = "Retourne la liste de toutes les organisations d'un utilisateur. Nécessite le rôle ADMIN.",
        security = @SecurityRequirement(name = "bearerAuth")
    )
    public ResponseEntity<List<OrganizationDto>> getOrganizationsByUser(@PathVariable String keycloakUserId) {
        List<OrganizationDto> organizations = organizationService.getOrganizationsByUser(keycloakUserId);
        return ResponseEntity.ok(organizations);
    }
    
    @PutMapping("/{id}")
    @Operation(
        summary = "Mettre à jour une organisation",
        description = "Met à jour le nom et/ou l'email d'une organisation. " +
                     "Nécessite le rôle ADMIN.",
        security = @SecurityRequirement(name = "bearerAuth")
    )
    public ResponseEntity<OrganizationDto> updateOrganization(
            @PathVariable Long id,
            @Valid @RequestBody UpdateOrganizationRequest request) {
        OrganizationDto organization = organizationService.updateOrganization(
                id, request);
        return ResponseEntity.ok(organization);
    }
    
    @PutMapping("/{id}/quota")
    @Operation(
        summary = "Mettre à jour le quota mensuel d'une organisation",
        description = "Met à jour le quota mensuel d'une organisation. " +
                     "Si monthlyQuota est null, le quota devient illimité. " +
                     "Nécessite le rôle ADMIN. Phase 4 MVP : Quotas Basiques",
        security = @SecurityRequirement(name = "bearerAuth")
    )
    public ResponseEntity<OrganizationDto> updateMonthlyQuota(
            @PathVariable Long id,
            @Valid @RequestBody UpdateQuotaRequest request) {
        OrganizationDto organization = quotaService.updateMonthlyQuota(id, request.getMonthlyQuota());
        return ResponseEntity.ok(organization);
    }
    
    @PutMapping("/{id}/pricing-plan")
    @Operation(
        summary = "Changer le plan tarifaire d'une organisation",
        description = "Change le plan tarifaire d'une organisation. " +
                     "Le quota mensuel sera mis à jour selon le plan sélectionné. " +
                     "Nécessite le rôle ADMIN.",
        security = @SecurityRequirement(name = "bearerAuth")
    )
    public ResponseEntity<OrganizationDto> changePricingPlan(
            @PathVariable Long id,
            @Valid @RequestBody ChangePricingPlanRequest request) {
        OrganizationDto organization = planChangeService.changePricingPlan(id, request.getPricingPlanId());
        return ResponseEntity.ok(organization);
    }

    @PostMapping("/{id}/activate-plan")
    @Operation(
        summary = "Activer un plan tarifaire (virement 1 mois ou 1 an)",
        description = "Active immédiatement ou à partir d'une date donnée un plan tarifaire pour une durée d'un mois (MONTHLY) " +
                     "ou d'un an (ANNUAL) avec calcul de période jour j à jour j-1. Nécessite le rôle ADMIN.",
        security = @SecurityRequirement(name = "bearerAuth")
    )
    public ResponseEntity<OrganizationDto> activatePlan(
            @PathVariable Long id,
            @RequestBody ActivatePlanRequest request) {
        if (request == null || request.getPricingPlanId() == null) {
            return ResponseEntity.badRequest().build();
        }
        OrganizationDto organization = planChangeService.activatePlan(
                id,
                request.getPricingPlanId(),
                request.getBillingPeriod(),
                request.getStartDate(),
                Boolean.TRUE.equals(request.getExtendFromCurrentEndDate()),
                request.getPaymentReference());
        return ResponseEntity.ok(organization);
    }

    @PutMapping("/{id}/reset-plan")
    @Operation(
        summary = "Renouveler la période d'essai",
        description = "Renouvelle la période d'essai d'une organisation (+durée du plan d'essai, 30j par défaut), " +
                     "remet la consommation et les alertes de quota à zéro, réactive l'organisation et incrémente le compteur trialRenewCount. " +
                     "Nécessite le rôle ADMIN.",
        security = @SecurityRequirement(name = "bearerAuth")
    )
    public ResponseEntity<OrganizationDto> resetPlan(@PathVariable Long id) {
        OrganizationDto organization = planChangeService.resetPlan(id);
        return ResponseEntity.ok(organization);
    }

    @PutMapping("/{id}/disable")
    @Operation(
        summary = "Désactiver une organisation",
        description = "Désactive une organisation. Tous les collaborateurs de cette organisation " +
                     "ne pourront plus utiliser l'application tant qu'elle est désactivée. " +
                     "Nécessite le rôle ADMIN.",
        security = @SecurityRequirement(name = "bearerAuth")
    )
    public ResponseEntity<OrganizationDto> disableOrganization(@PathVariable Long id) {
        OrganizationDto organization = organizationService.disableOrganization(id);
        return ResponseEntity.ok(organization);
    }

    @PutMapping("/{id}/enable")
    @Operation(
        summary = "Réactiver une organisation",
        description = "Réactive une organisation précédemment désactivée. " +
                     "Les collaborateurs pourront à nouveau utiliser l'application. " +
                     "Nécessite le rôle ADMIN.",
        security = @SecurityRequirement(name = "bearerAuth")
    )
    public ResponseEntity<OrganizationDto> enableOrganization(@PathVariable Long id) {
        OrganizationDto organization = organizationService.enableOrganization(id);
        return ResponseEntity.ok(organization);
    }

    @DeleteMapping("/{id}")
    @Operation(
        summary = "Supprimer une organisation",
        description = "Supprime définitivement une organisation et toutes ses données (factures, paiements, collaborateurs, etc.). Action irréversible. Nécessite le rôle ADMIN.",
        security = @SecurityRequirement(name = "bearerAuth")
    )
    public ResponseEntity<Void> deleteOrganization(@PathVariable Long id) {
        organizationDeletionService.deleteOrganization(id);
        return ResponseEntity.noContent().build();
    }
}

