package com.muhend.backend.pricing.dto;

import com.muhend.backend.organization.model.BillingPeriod;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * DTO pour créer une demande de devis ou d'activation par virement.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CreateQuoteRequestDto {

    private Long organizationId;

    @NotBlank(message = "Le nom du contact est requis")
    private String contactName;

    @NotBlank(message = "L'email du contact est requis")
    @Email(message = "L'email doit être valide")
    private String contactEmail;

    private String message; // Optionnel

    private Long pricingPlanId; // Optionnel : plan demandé pour activation par virement
    private BillingPeriod billingPeriod; // Optionnel : MONTHLY ou ANNUAL

    public CreateQuoteRequestDto(Long organizationId, String contactName, String contactEmail, String message) {
        this.organizationId = organizationId;
        this.contactName = contactName;
        this.contactEmail = contactEmail;
        this.message = message;
    }
}

