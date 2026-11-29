package com.muhend.backend.organization.model;

/**
 * Périodicité d'activation d'un abonnement payant.
 */
public enum BillingPeriod {
    MONTHLY,
    ANNUAL;

    public String getFrenchLabel() {
        return this == ANNUAL ? "1 an" : "1 mois";
    }

    public static BillingPeriod fromString(String value) {
        if (value == null || value.isBlank()) {
            return MONTHLY;
        }
        String normalized = value.trim().toUpperCase();
        if ("1_AN".equals(normalized) || "YEARLY".equals(normalized) || "AN".equals(normalized)) {
            return ANNUAL;
        }
        if ("1_MOIS".equals(normalized) || "MOIS".equals(normalized)) {
            return MONTHLY;
        }
        return BillingPeriod.valueOf(normalized);
    }
}
