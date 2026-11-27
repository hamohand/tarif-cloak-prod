package com.muhend.backend.organization.service;

import com.muhend.backend.organization.model.BillingPeriod;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class SubscriptionPeriodCalculatorTest {

    @Test
    void monthlyFirstDayOfMonth_shouldMatchExactCalendarMonth() {
        var march = SubscriptionPeriodCalculator.computeSubscriptionRange(LocalDate.of(2026, 3, 1), BillingPeriod.MONTHLY);
        assertEquals(LocalDate.of(2026, 3, 1), march.start());
        assertEquals(LocalDate.of(2026, 3, 31), march.end());

        var febNonLeap = SubscriptionPeriodCalculator.computeSubscriptionRange(LocalDate.of(2026, 2, 1), BillingPeriod.MONTHLY);
        assertEquals(LocalDate.of(2026, 2, 1), febNonLeap.start());
        assertEquals(LocalDate.of(2026, 2, 28), febNonLeap.end());

        var febLeap = SubscriptionPeriodCalculator.computeSubscriptionRange(LocalDate.of(2028, 2, 1), BillingPeriod.MONTHLY);
        assertEquals(LocalDate.of(2028, 2, 1), febLeap.start());
        assertEquals(LocalDate.of(2028, 2, 29), febLeap.end());
    }

    @Test
    void monthlyMidMonth_shouldRunFromDayJToDayJMinus1NextMonth() {
        var range = SubscriptionPeriodCalculator.computeSubscriptionRange(LocalDate.of(2026, 3, 15), BillingPeriod.MONTHLY);
        assertEquals(LocalDate.of(2026, 3, 15), range.start());
        assertEquals(LocalDate.of(2026, 4, 14), range.end());
    }

    @Test
    void annualSubscription_shouldRunOneYearAndDivideInto12ContiguousMonthlyCyclesWithoutDrift() {
        LocalDate start = LocalDate.of(2026, 1, 31);
        var annual = SubscriptionPeriodCalculator.computeSubscriptionRange(start, BillingPeriod.ANNUAL);
        assertEquals(LocalDate.of(2026, 1, 31), annual.start());
        assertEquals(LocalDate.of(2027, 1, 30), annual.end());

        LocalDate cursor = annual.start();
        int cycleCount = 0;
        while (!cursor.isAfter(annual.end())) {
            Optional<SubscriptionPeriodCalculator.DateRange> subCycle =
                    SubscriptionPeriodCalculator.computeMonthlySubCycleForDate(annual.start(), annual.end(), cursor);
            assertTrue(subCycle.isPresent(), "Expected sub-cycle for date " + cursor);
            assertEquals(cursor, subCycle.get().start(), "Contiguous start mismatch at cycle " + cycleCount);
            cursor = subCycle.get().end().plusDays(1);
            cycleCount++;
        }

        assertEquals(12, cycleCount);
        assertEquals(annual.end().plusDays(1), cursor);
        assertTrue(SubscriptionPeriodCalculator.computeMonthlySubCycleForDate(
                annual.start(), annual.end(), annual.end().plusDays(1)).isEmpty());
    }

    @Test
    void resolveEffectiveStartDate_shouldRespectExtendFlagAndExplicitDate() {
        LocalDate today = LocalDate.of(2026, 11, 27);
        LocalDate activeEnd = LocalDate.of(2026, 12, 10);

        assertEquals(today, SubscriptionPeriodCalculator.resolveEffectiveStartDate(null, false, activeEnd, today));
        assertEquals(LocalDate.of(2026, 12, 11),
                SubscriptionPeriodCalculator.resolveEffectiveStartDate(null, true, activeEnd, today));
        assertEquals(LocalDate.of(2026, 12, 1),
                SubscriptionPeriodCalculator.resolveEffectiveStartDate(LocalDate.of(2026, 12, 1), true, activeEnd, today));
        assertEquals(today,
                SubscriptionPeriodCalculator.resolveEffectiveStartDate(null, true, LocalDate.of(2026, 11, 1), today));
    }
}
