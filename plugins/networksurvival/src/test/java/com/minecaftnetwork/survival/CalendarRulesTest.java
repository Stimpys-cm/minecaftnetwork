package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CalendarRulesTest {

    private static final Map<String, String> DAYS = Map.of("martes", "torneo-de-pesca", "miercoles", "caravana-mercante",
            "jueves", "noche-de-grietas", "lunes", "");

    @Test
    void queTocaCadaDia() {
        assertEquals("torneo-de-pesca", CalendarRules.eventOf(DAYS, DayOfWeek.TUESDAY));
        assertEquals("caravana-mercante", CalendarRules.eventOf(DAYS, DayOfWeek.WEDNESDAY));
        assertEquals("noche-de-grietas", CalendarRules.eventOf(DAYS, DayOfWeek.THURSDAY));
        assertEquals("", CalendarRules.eventOf(DAYS, DayOfWeek.MONDAY), "solo aviso");
        assertEquals("", CalendarRules.eventOf(DAYS, DayOfWeek.SUNDAY), "sin configurar");
        assertEquals("miercoles", CalendarRules.dayKey(DayOfWeek.WEDNESDAY));
        assertEquals("sabado", CalendarRules.dayKey(DayOfWeek.SATURDAY));
    }

    @Test
    void aQueHora() {
        LocalDate tue = LocalDate.of(2026, 12, 15);
        LocalTime at = LocalTime.of(20, 0);
        assertFalse(CalendarRules.due(tue.atTime(19, 59), at, 30, 0), "antes de la hora");
        assertTrue(CalendarRules.due(tue.atTime(20, 0), at, 30, 0));
        assertTrue(CalendarRules.due(tue.atTime(20, 29), at, 30, 0), "arrancó un poco tarde");
        assertFalse(CalendarRules.due(tue.atTime(20, 30), at, 30, 0), "fuera de la ventana");
        assertFalse(CalendarRules.due(tue.atTime(20, 5), at, 30, tue.toEpochDay()), "una vez por día");
        assertTrue(CalendarRules.due(tue.plusDays(1).atTime(20, 5), at, 30, tue.toEpochDay()), "al día siguiente sí");
        assertTrue(CalendarRules.guildWeek(LocalDate.of(2026, 12, 7)));
        assertFalse(CalendarRules.guildWeek(LocalDate.of(2026, 12, 8)));
    }
}
