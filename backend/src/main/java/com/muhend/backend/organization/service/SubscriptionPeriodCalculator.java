package com.muhend.backend.organization.service;

import com.muhend.backend.organization.model.BillingPeriod;

import java.time.LocalDate;
import java.util.Optional;

/**
 * Utilitaire pur de calcul des périodes d'abonnement (jour j au jour j-1).
 * <ul>
 *   <li>Si j = 1 : mois civil exact (01/MM -> fin de MM).</li>
 *   <li>Pour 1 mois : [S, S.plusMonths(1).minusDays(1)].</li>
 *   <li>Pour 1 an : [S, S.plusYears(1).minusDays(1)], découpé en 12 sous-cycles mensuels ancrés sur S
 *       (zéro dérive sur les fins de mois 29/30/31, zéro trou et zéro chevauchement).</li>
 * </ul>
 */
public final class SubscriptionPeriodCalculator {

    public record DateRange(LocalDate start, LocalDate end) {
    }

    private SubscriptionPeriodCalculator() {
    }

    public static DateRange computeSubscriptionRange(LocalDate startDate, BillingPeriod billingPeriod) {
        if (startDate == null) {
            throw new IllegalArgumentException("La date de début ne peut pas être nulle");
        }
        BillingPeriod effectivePeriod = billingPeriod != null ? billingPeriod : BillingPeriod.MONTHLY;
        LocalDate end = effectivePeriod == BillingPeriod.ANNUAL
                ? startDate.plusYears(1).minusDays(1)
                : startDate.plusMonths(1).minusDays(1);
        return new DateRange(startDate, end);
    }

    public static DateRange computeInitialMonthlyCycle(LocalDate startDate) {
        return computeSubscriptionRange(startDate, BillingPeriod.MONTHLY);
    }

    /**
     * Retourne le sous-cycle mensuel actif pour {@code targetDate} à l'intérieur d'un abonnement annuel
     * ancré sur {@code subscriptionStartDate} et expirant à {@code subscriptionEndDate} inclus.
     */
    public static Optional<DateRange> computeMonthlySubCycleForDate(
            LocalDate subscriptionStartDate,
            LocalDate subscriptionEndDate,
            LocalDate targetDate) {
        if (subscriptionStartDate == null || subscriptionEndDate == null || targetDate == null) {
            return Optional.empty();
        }
        if (targetDate.isBefore(subscriptionStartDate) || targetDate.isAfter(subscriptionEndDate)) {
            return Optional.empty();
        }
        for (int k = 0; k < 12; k++) {
            LocalDate cycleStart = subscriptionStartDate.plusMonths(k);
            LocalDate cycleEnd = subscriptionStartDate.plusMonths(k + 1).minusDays(1);
            if (cycleEnd.isAfter(subscriptionEndDate)) {
                cycleEnd = subscriptionEndDate;
            }
            if (!targetDate.isBefore(cycleStart) && !targetDate.isAfter(cycleEnd)) {
                return Optional.of(new DateRange(cycleStart, cycleEnd));
            }
        }
        return Optional.empty();
    }

    /**
     * Détermine la date effective de début (jour j) lors d'une activation.
     */
    public static LocalDate resolveEffectiveStartDate(
            LocalDate requestedStartDate,
            boolean extendFromCurrentEndDate,
            LocalDate currentEndDate,
            LocalDate today) {
        if (requestedStartDate != null) {
            return requestedStartDate;
        }
        LocalDate referenceToday = today != null ? today : LocalDate.now();
        if (extendFromCurrentEndDate && currentEndDate != null && !currentEndDate.isBefore(referenceToday)) {
            return currentEndDate.plusDays(1);
        }
        return referenceToday;
    }
}
