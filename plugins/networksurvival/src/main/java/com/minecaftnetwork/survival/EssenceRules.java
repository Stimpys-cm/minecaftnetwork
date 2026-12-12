package com.minecaftnetwork.survival;

import java.time.LocalDate;
import java.time.temporal.IsoFields;

/** Reglas de las esencias virtuales (T2.4), sin Bukkit. */
final class EssenceRules {

    private EssenceRules() {}

    /** Estrellas que se pueden dar ahora sin pasar el tope semanal (las de conversión de polvo no cuentan). */
    static int starsAllowed(int earnedThisWeek, int want, int weeklyCap) {
        if (want <= 0) {
            return 0;
        }
        return Math.max(0, Math.min(want, weeklyCap - Math.max(0, earnedThisWeek)));
    }

    /** Multiplicadores apilados (Trébol ×2, booster ×1.5...) con tope: nunca más que {@code max}. */
    static double stack(double max, double... multipliers) {
        double m = 1;
        for (double x : multipliers) {
            if (x > 0) {
                m *= x;
            }
        }
        return Math.min(max, m);
    }

    /** Semana ISO, p. ej. "2026-W50" (la del 31 de diciembre puede ser W01 del año siguiente). */
    static String isoWeek(LocalDate d) {
        return String.format("%d-W%02d", d.get(IsoFields.WEEK_BASED_YEAR), d.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR));
    }

    /** Cuántas estrellas salen de este polvo, y cuánto polvo queda. */
    static int[] dustToStars(int dust, int perStar) {
        if (perStar <= 0 || dust < perStar) {
            return new int[] {0, Math.max(0, dust)};
        }
        return new int[] {dust / perStar, dust % perStar};
    }
}
