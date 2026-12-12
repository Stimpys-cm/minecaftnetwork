package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import org.junit.jupiter.api.Test;

class SiegeRulesTest {

    private static final List<SiegeRules.Window> SAT = List.of(SiegeRules.parse("SABADO 19:00-21:00"));

    @Test
    void ventana() {
        SiegeRules.Window w = SAT.get(0);
        assertEquals(DayOfWeek.SATURDAY, w.day());
        assertEquals(LocalTime.of(19, 0), w.start());
        assertEquals(LocalTime.of(21, 0), w.end());
        assertNull(SiegeRules.parse("FERIADO 19:00-21:00"));
        assertNull(SiegeRules.parse("SABADO 21:00-19:00"));
        // miércoles 10:00 + 48 h = viernes 10:00 → sábado 19:00 de esa semana
        assertEquals(LocalDateTime.of(2026, 12, 19, 19, 0), SiegeRules.nextStart(LocalDateTime.of(2026, 12, 16, 10, 0), SAT, Duration.ofHours(48)));
        // viernes 10:00 + 48 h = domingo → el sábado siguiente
        assertEquals(LocalDateTime.of(2026, 12, 26, 19, 0), SiegeRules.nextStart(LocalDateTime.of(2026, 12, 18, 10, 0), SAT, Duration.ofHours(48)));
        // justo 48 h antes: entra
        assertEquals(LocalDateTime.of(2026, 12, 19, 19, 0), SiegeRules.nextStart(LocalDateTime.of(2026, 12, 17, 19, 0), SAT, Duration.ofHours(48)));
    }

    @Test
    void declaracionYResultado() {
        assertNull(SiegeRules.cannotDeclare(1, 2, true, 6_000_000, 5_000_000, false));
        assertEquals("capital", SiegeRules.cannotDeclare(1, 2, false, 6_000_000, 5_000_000, false));
        assertEquals("objetivo", SiegeRules.cannotDeclare(1, 1, true, 6_000_000, 5_000_000, false));
        assertEquals("pendiente", SiegeRules.cannotDeclare(1, 2, true, 6_000_000, 5_000_000, true));
        assertEquals("tesoreria", SiegeRules.cannotDeclare(1, 2, true, 4_999_999, 5_000_000, false));
        assertEquals(1, SiegeRules.winner(1, 2, true, false));
        assertEquals(2, SiegeRules.winner(1, 2, false, true));
        assertEquals(0, SiegeRules.winner(1, 2, false, false));
    }
}
