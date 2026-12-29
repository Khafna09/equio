package com.equio.backend.insights.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import static org.junit.jupiter.api.Assertions.*;

class RadarCadenceCalculatorTest {
    private final RadarCadenceCalculator calculator = new RadarCadenceCalculator();

    @Test
    void validatesCanonicalIanaTimezonesAndRejectsAmbiguousShortNames() {
        assertEquals(ZoneId.of("America/Lima"), calculator.requireValidIanaZone("America/Lima"));
        assertEquals(ZoneId.of("UTC"), calculator.requireValidIanaZone("UTC"));
        assertThrows(IllegalArgumentException.class, () -> calculator.requireValidIanaZone(""));
        assertThrows(IllegalArgumentException.class, () -> calculator.requireValidIanaZone("EST"));
        assertThrows(IllegalArgumentException.class, () -> calculator.requireValidIanaZone("Invalid/Nowhere"));
    }

    @Test
    void monthlyCadencePreservesDay31AnchorAcrossFebruaryAndLeapYears() {
        LocalDate anchor = LocalDate.of(2026, 1, 31);
        LocalDate feb2026 = calculator.stepOnce(RadarTypes.RadarFrequency.MONTHLY, anchor, anchor);
        assertEquals(LocalDate.of(2026, 2, 28), feb2026);
        LocalDate mar2026 = calculator.stepOnce(RadarTypes.RadarFrequency.MONTHLY, anchor, feb2026);
        assertEquals(LocalDate.of(2026, 3, 31), mar2026);

        LocalDate leapAnchor = LocalDate.of(2024, 1, 31);
        LocalDate feb2024 = calculator.stepOnce(RadarTypes.RadarFrequency.MONTHLY, leapAnchor, leapAnchor);
        assertEquals(LocalDate.of(2024, 2, 29), feb2024);
        LocalDate mar2024 = calculator.stepOnce(RadarTypes.RadarFrequency.MONTHLY, leapAnchor, feb2024);
        assertEquals(LocalDate.of(2024, 3, 31), mar2024);
    }

    @Test
    void handlesWeeklyBiweeklyDstAndSinglePeriodDowntimeRecovery() {
        ZoneId ny = ZoneId.of("America/New_York");
        // Biweekly = strictly 14 days, not 1st/15th.
        assertEquals(LocalDate.of(2026, 3, 21),
                calculator.stepOnce(RadarTypes.RadarFrequency.BIWEEKLY, LocalDate.of(2026, 3, 7), LocalDate.of(2026, 3, 7)));

        // DST spring-forward date in New York (2026-03-08): 00:05 local time is well-defined.
        Instant dstRun = calculator.executionInstantAfterClose(LocalDate.of(2026, 3, 7), ny);
        ZonedDateTime localDstRun = dstRun.atZone(ny);
        assertEquals(LocalDate.of(2026, 3, 8), localDstRun.toLocalDate());
        assertEquals(0, localDstRun.getHour());
        assertEquals(5, localDstRun.getMinute());

        // Downtime recovery: completed Jan 7, now is Feb 20 -> jumps straight to most recent overdue weekly close (Feb 18)
        Instant nowAfterDowntime = ZonedDateTime.of(2026, 2, 20, 12, 0, 0, 0, ZoneId.of("America/Lima")).toInstant();
        var slot = calculator.advanceAfterEvaluation(
                RadarTypes.RadarFrequency.WEEKLY,
                ZoneId.of("America/Lima"),
                LocalDate.of(2026, 1, 7),
                LocalDate.of(2026, 1, 7),
                nowAfterDowntime
        );
        assertEquals(LocalDate.of(2026, 2, 18), slot.nextLogicalDate());
    }
}
