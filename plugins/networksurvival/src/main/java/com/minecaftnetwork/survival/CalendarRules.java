package com.minecaftnetwork.survival;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Map;

/** T5.3: reglas puras del calendario semanal fijo (qué toca cada día y cuándo se lanza). */
final class CalendarRules {

    private CalendarRules() {}

    /** Clave de config del día: lunes, martes, miercoles, jueves, viernes, sabado, domingo. */
    static String dayKey(DayOfWeek d) {
        return switch (d) {
            case MONDAY -> "lunes";
            case TUESDAY -> "martes";
            case WEDNESDAY -> "miercoles";
            case THURSDAY -> "jueves";
            case FRIDAY -> "viernes";
            case SATURDAY -> "sabado";
            case SUNDAY -> "domingo";
        };
    }

    /** Evento del calendario para ese día ("" si ese día solo hay aviso). */
    static String eventOf(Map<String, String> days, DayOfWeek d) {
        String e = days.get(dayKey(d));
        return e == null ? "" : e;
    }

    /**
     * ¿Toca lanzar ahora? Desde la hora fijada y durante la ventana (por si el servidor arrancó un poco tarde), y una sola
     * vez por día (lastDay = día en que ya se lanzó, en días desde 1970).
     */
    static boolean due(LocalDateTime now, LocalTime at, int windowMinutes, long lastDay) {
        if (now.toLocalDate().toEpochDay() == lastDay) {
            return false;
        }
        LocalTime t = now.toLocalTime();
        return !t.isBefore(at) && t.isBefore(at.plusMinutes(Math.max(1, windowMinutes))) && at.plusMinutes(Math.max(1, windowMinutes)).isAfter(at);
    }

    /** La semana del evento elegido por el gremio del mes: los primeros 7 días del mes. */
    static boolean guildWeek(LocalDate d) {
        return d.getDayOfMonth() <= 7;
    }
}
