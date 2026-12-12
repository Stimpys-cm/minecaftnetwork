package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import org.junit.jupiter.api.Test;

class RaidRulesTest {

    private static final LocalDate START = LocalDate.of(2026, 12, 1);   // martes
    private static final LocalDate END = LocalDate.of(2027, 3, 1);

    @Test
    void semanaDeTemporada() {
        assertEquals(0, RaidRules.seasonWeek(START, START.minusDays(1)));
        assertEquals(1, RaidRules.seasonWeek(START, START));
        assertEquals(1, RaidRules.seasonWeek(START, START.plusDays(6)));
        assertEquals(10, RaidRules.seasonWeek(START, START.plusDays(63)));
    }

    @Test
    void desbloqueoEnLaSemana10() {
        assertFalse(RaidRules.unlocked(START, END, START.plusDays(62), 10));
        assertTrue(RaidRules.unlocked(START, END, START.plusDays(63), 10));
        assertFalse(RaidRules.unlocked(START, END, END, 10), "terminó la temporada");
        assertEquals(LocalDate.of(2027, 2, 2), RaidRules.unlockDate(START, 10));
    }

    @Test
    void proximaRaid() {
        SiegeRules.Window w = new SiegeRules.Window(DayOfWeek.SATURDAY, LocalTime.of(20, 0), LocalTime.of(21, 30));
        // en diciembre todavía no: la primera es el primer sábado desde el 2 de febrero
        assertEquals(LocalDateTime.of(2027, 2, 6, 20, 0), RaidRules.next(LocalDateTime.of(2026, 12, 12, 10, 0), w, START, END, 10));
        assertEquals(LocalDateTime.of(2027, 2, 13, 20, 0), RaidRules.next(LocalDateTime.of(2027, 2, 6, 20, 30), w, START, END, 10));
        assertNull(RaidRules.next(LocalDateTime.of(2027, 2, 28, 10, 0), w, START, END, 10), "no hay otro sábado antes del fin");
    }

    @Test
    void cupoYPremio() {
        assertTrue(RaidRules.room(19, 20));
        assertFalse(RaidRules.room(20, 20));
        assertEquals(2_500_00, RaidRules.payout(10_000_00, 0.25, 0.03));
        assertEquals(0, RaidRules.payout(10_000_00, 0.02, 0.03));
    }
}
