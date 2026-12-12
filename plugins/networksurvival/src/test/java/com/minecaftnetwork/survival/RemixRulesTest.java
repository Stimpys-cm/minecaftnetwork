package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

class RemixRulesTest {

    @Test
    void programacionDelEvento() {
        SiegeRules.Window sat = SiegeRules.parse("SABADO 21:00-21:30");
        // Wither de Raíces: primer sábado del mes. El de diciembre de 2026 (día 5) ya pasó: el próximo es el 2 de enero.
        LocalDateTime now = LocalDateTime.of(2026, 12, 12, 10, 0);
        assertEquals(LocalDateTime.of(2027, 1, 2, 21, 0), RemixRules.next(now, sat, 1));
        // último sábado de diciembre de 2026: el 26
        assertEquals(LocalDateTime.of(2026, 12, 26, 21, 0), RemixRules.next(now, sat, -1));
        assertTrue(RemixRules.inWeek(LocalDate.of(2026, 12, 26), -1));
        assertFalse(RemixRules.inWeek(LocalDate.of(2026, 12, 19), -1));
        // dentro de la ventana: el inicio en curso; antes o después: nada
        assertEquals(LocalDateTime.of(2027, 1, 2, 21, 0), RemixRules.current(LocalDateTime.of(2027, 1, 2, 21, 10), sat, 1));
        assertNull(RemixRules.current(LocalDateTime.of(2027, 1, 2, 21, 30), sat, 1));
        assertNull(RemixRules.current(LocalDateTime.of(2027, 1, 9, 21, 10), sat, 1));   // segundo sábado
        // Guardián Profundo: todos los domingos de 17:00 a 20:00
        SiegeRules.Window sun = SiegeRules.parse("DOMINGO 17:00-20:00");
        assertEquals(LocalDateTime.of(2026, 12, 13, 17, 0), RemixRules.current(LocalDateTime.of(2026, 12, 13, 18, 0), sun, 0));
        assertEquals(LocalDateTime.of(2026, 12, 20, 17, 0), RemixRules.next(LocalDateTime.of(2026, 12, 13, 18, 0), sun, 0));
        // aviso 30 min antes, no antes
        LocalDateTime start = LocalDateTime.of(2027, 1, 2, 21, 0);
        assertTrue(RemixRules.announce(LocalDateTime.of(2027, 1, 2, 20, 30), start, 30));
        assertFalse(RemixRules.announce(LocalDateTime.of(2027, 1, 2, 20, 29), start, 30));
        assertFalse(RemixRules.announce(LocalDateTime.of(2027, 1, 2, 20, 50), start, 0));
    }

    @Test
    void cabezasDelWither() {
        assertEquals(600, RemixRules.headThreshold(900, 3, 0), 1e-9);
        assertEquals(300, RemixRules.headThreshold(900, 3, 1), 1e-9);
        assertEquals(0, RemixRules.headThreshold(900, 3, 2), 1e-9);   // la última cabeza: muere normal
        assertEquals(0, RemixRules.headThreshold(900, 1, 0), 1e-9);
    }
}
