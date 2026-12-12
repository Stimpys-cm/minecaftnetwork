package com.minecaftnetwork.survival;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * T5.8: reglas puras de los jefes vanilla remezclados. Programación de los eventos (una ventana semanal como las de
 * asedio, "SABADO 21:00-21:30", que puede limitarse a una semana del mes) y las cabezas del Wither de Raíces.
 */
final class RemixRules {

    private RemixRules() {}

    /**
     * ¿Ese día cae en la semana pedida del mes? 0 = todas las semanas, 1–4 = la primera a la cuarta vez que sale ese
     * día en el mes, -1 = la última.
     */
    static boolean inWeek(LocalDate d, int week) {
        if (week == 0) {
            return true;
        }
        if (week < 0) {
            return d.plusDays(7).getMonthValue() != d.getMonthValue();
        }
        return (d.getDayOfMonth() - 1) / 7 + 1 == week;
    }

    /** Inicio de la ventana en curso (now dentro de ella), o null. */
    static LocalDateTime current(LocalDateTime now, SiegeRules.Window w, int week) {
        if (w == null) {
            return null;
        }
        LocalDate d = now.toLocalDate();
        LocalDateTime start = d.atTime(w.start());
        LocalDateTime end = d.atTime(w.end());
        boolean on = d.getDayOfWeek() == w.day() && inWeek(d, week) && !now.isBefore(start) && now.isBefore(end);
        return on ? start : null;
    }

    /** Próximo inicio que todavía no llegó (en los próximos 70 días), o null. */
    static LocalDateTime next(LocalDateTime now, SiegeRules.Window w, int week) {
        if (w == null) {
            return null;
        }
        for (int i = 0; i <= 70; i++) {
            LocalDate d = now.toLocalDate().plusDays(i);
            LocalDateTime t = d.atTime(w.start());
            if (d.getDayOfWeek() == w.day() && inWeek(d, week) && t.isAfter(now)) {
                return t;
            }
        }
        return null;
    }

    /** ¿Toca avisar? Falta lo mismo o menos que {@code leadMinutes} para el próximo inicio. */
    static boolean announce(LocalDateTime now, LocalDateTime next, int leadMinutes) {
        return next != null && leadMinutes > 0 && !now.plusMinutes(leadMinutes).isBefore(next);
    }

    /** Vida a la que cae la siguiente cabeza: con 900 de vida y 3 cabezas, 600 y luego 300 (la última es la muerte). */
    static double headThreshold(double max, int heads, int down) {
        if (heads <= 1 || down >= heads - 1) {
            return 0;
        }
        return max * (heads - down - 1) / heads;
    }
}
