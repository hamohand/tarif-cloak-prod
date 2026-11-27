package com.muhend.backend.pricing.dto;

import com.muhend.backend.organization.model.BillingPeriod;
import com.muhend.backend.pricing.model.QuoteRequest;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * DTO pour les demandes de devis et d'activation par virement.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class QuoteRequestDto {

    private Long id;
    private Long organizationId;
    private String organizationName;
    private LocalDate organizationCurrentEndDate;
    private String contactName;
    private String contactEmail;
    private String message;
    private QuoteRequest.QuoteStatus status;
    private String adminNotes;
    private Long pricingPlanId;
    private String pricingPlanName;
    private BillingPeriod billingPeriod;
    private BigDecimal amount;
    private String currency;
    private String paymentReference;
    private LocalDateTime activatedAt;
    private LocalDate activatedStartDate;
    private LocalDate activatedEndDate;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private LocalDateTime respondedAt;
}

