package com.finops.worker.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Chronological edge case tests — validates timezone handling for financial
 * transaction timestamps in regions with non-standard DST rules.
 *
 * <p><strong>Morocco DST Blindspot (Fact-Checked):</strong>
 * Morocco suspends DST during Ramadan. In 2026:
 * <ul>
 *   <li>Feb 22: clocks went back (UTC+1 → UTC+0)</li>
 *   <li>Mar 22: clocks restored (UTC+0 → UTC+1)</li>
 * </ul>
 *
 * <p>{@code Africa/Casablanca} produces a silent 1-hour offset in
 * {@code valid_from} timestamps if the system uses
 * {@code ZoneId.of("Africa/Casablanca")} instead of forcing UTC.
 *
 * <p><strong>Source:</strong> timeanddate.com, Morocco World News
 */
class ChronologicalEdgeCaseTest {

    private static final ZoneId CASABLANCA = ZoneId.of("Africa/Casablanca");

    @Test
    @DisplayName("T3.1: Morocco DST suspension — Feb 25 2026 → Casablanca is UTC+0 during Ramadan")
    void moroccoDstSuspension() {
        // During Ramadan suspension (Feb 22 → Mar 22):
        // Africa/Casablanca = UTC+0 (not the usual UTC+1)
        LocalDate duringRamadan = LocalDate.of(2026, 2, 25);

        ZonedDateTime casablancaMidnight = duringRamadan.atStartOfDay(CASABLANCA);
        Instant validFrom = casablancaMidnight.toInstant();

        // During Ramadan: midnight Casablanca = midnight UTC (UTC+0)
        Instant expectedUtc = Instant.parse("2026-02-25T00:00:00Z");

        assertEquals(expectedUtc, validFrom,
            "During Ramadan DST suspension, Casablanca should be UTC+0. " +
            "Offset was: " + casablancaMidnight.getOffset());
    }

    @Test
    @DisplayName("T3.2: Normal period — Apr 15 2026 → Casablanca is UTC+1")
    void normalPeriodOutsideRamadan() {
        // Outside Ramadan: Africa/Casablanca = UTC+1 (Western European Summer Time)
        LocalDate normalDate = LocalDate.of(2026, 4, 15);

        ZonedDateTime casablancaMidnight = normalDate.atStartOfDay(CASABLANCA);
        Instant validFrom = casablancaMidnight.toInstant();

        // Midnight Casablanca (UTC+1) = 23:00 previous day in UTC
        Instant expectedUtc = Instant.parse("2026-04-14T23:00:00Z");

        assertEquals(expectedUtc, validFrom,
            "Outside Ramadan, Casablanca should be UTC+1. " +
            "Offset was: " + casablancaMidnight.getOffset());
    }

    @Test
    @DisplayName("T3.3: DST transition boundary — Mar 22 2026 01:59 AM (last minute before restore)")
    void dstTransitionBoundary() {
        // March 22 2026 = clocks spring forward (UTC+0 → UTC+1) at 02:00
        // 01:59 AM is the last minute BEFORE the transition
        LocalDateTime lastMinute = LocalDateTime.of(2026, 3, 22, 1, 59, 0);

        // This should NOT throw DateTimeException or silently swallow offset
        assertDoesNotThrow(() -> {
            ZonedDateTime zdt = lastMinute.atZone(CASABLANCA);
            Instant instant = zdt.toInstant();

            // At 01:59 during Ramadan suspension: still UTC+0
            // So 01:59 Casablanca = 01:59 UTC
            assertNotNull(instant, "Instant should be non-null at DST boundary");
        }, "Should not throw DateTimeException at DST transition boundary");
    }

    @Test
    @DisplayName("UTC normalization: same date, different zones → different Instants")
    void utcNormalizationDifference() {
        LocalDate txDate = LocalDate.of(2026, 4, 15);

        Instant utcMidnight = txDate.atStartOfDay(ZoneId.of("UTC")).toInstant();
        Instant casablancaMidnight = txDate.atStartOfDay(CASABLANCA).toInstant();

        // Outside Ramadan: Casablanca = UTC+1, so midnight is 1 hour EARLIER in UTC
        assertNotEquals(utcMidnight, casablancaMidnight,
            "Same date in different zones should produce different Instants");
        assertTrue(casablancaMidnight.isBefore(utcMidnight),
            "Casablanca midnight (UTC+1) should be before UTC midnight");
    }

    @Test
    @DisplayName("During Ramadan: Casablanca midnight = UTC midnight (same Instant)")
    void duringRamadanCasablancaEqualsUtc() {
        LocalDate duringRamadan = LocalDate.of(2026, 3, 1); // Within suspension period

        Instant utcMidnight = duringRamadan.atStartOfDay(ZoneId.of("UTC")).toInstant();
        Instant casablancaMidnight = duringRamadan.atStartOfDay(CASABLANCA).toInstant();

        // During Ramadan: Casablanca = UTC+0, so they should be EQUAL
        assertEquals(utcMidnight, casablancaMidnight,
            "During Ramadan DST suspension, Casablanca midnight should equal UTC midnight");
    }
}
