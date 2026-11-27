package com.muhend.backend.organization.dto;

import com.muhend.backend.organization.model.BillingPeriod;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;

/**
 * Requête admin/automatisation pour activer un plan tarifaire (1 mois ou 1 an) par virement.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ActivatePlanRequest {

    private Long pricingPlanId;
    private BillingPeriod billingPeriod;
    private LocalDate startDate;
    private Boolean extendFromCurrentEndDate;
    private String paymentReference;
    private String adminNotes;
}
