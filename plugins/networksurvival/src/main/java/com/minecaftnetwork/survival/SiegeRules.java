package com.minecaftnetwork.survival;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Locale;

/** T5.5: reglas puras de las Guerras de Asedio (ventanas, declaración y resultado). */
final class SiegeRules {

    private SiegeRules() {}

    /** Una ventana semanal: día, inicio y fin ("SABADO 19:00-21:00"). */
    record Window(DayOfWeek day, LocalTime start, LocalTime end) {}

    /** Lee "SABADO 19:00-21:00" (días en español sin acento o en inglés). null si no se entiende. */
    static Window parse(String text) {
        try {
            String[] parts = text.trim().split("\\s+");
            String[] hours = parts[1].split("-");
            DayOfWeek day = null;
            String d = parts[0].toLowerCase(Locale.ROOT).replace("á", "a").replace("é", "e");
            for (DayOfWeek w : DayOfWeek.values()) {
                if (CalendarRules.dayKey(w).equals(d) || w.name().equalsIgnoreCase(d)) {
                    day = w;
                }
            }
            LocalTime s = LocalTime.parse(hours[0]);
            LocalTime e = LocalTime.parse(hours[1]);
            return day == null || !e.isAfter(s) ? null : new Window(day, s, e);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    /** Primer inicio de ventana que quede al menos {@code lead} después de la declaración. */
    static LocalDateTime nextStart(LocalDateTime declared, List<Window> windows, Duration lead) {
        LocalDateTime earliest = declared.plus(lead);
        LocalDateTime best = null;
        for (Window w : windows) {
            for (int i = 0; i <= 14; i++) {
                LocalDateTime t = earliest.toLocalDate().plusDays(i).atTime(w.start());
                if (t.getDayOfWeek() == w.day() && !t.isBefore(earliest)) {
                    if (best == null || t.isBefore(best)) {
                        best = t;
                    }
                    break;
                }
            }
        }
        return best;
    }

    /** Motivo por el que no se puede declarar (null = se puede). */
    static String cannotDeclare(int attacker, int defender, boolean attackerCapital, long treasury, long cost, boolean pending) {
        if (!attackerCapital) {
            return "capital";
        }
        if (attacker == defender || defender <= 0) {
            return "objetivo";
        }
        if (pending) {
            return "pendiente";
        }
        if (treasury < cost) {
            return "tesoreria";
        }
        return null;
    }

    /** Ganador: el atacante si capturó el núcleo; si se acabó el tiempo, el defensor. 0 = sigue. */
    static int winner(int attacker, int defender, boolean captured, boolean timeUp) {
        if (captured) {
            return attacker;
        }
        return timeUp ? defender : 0;
    }
}
