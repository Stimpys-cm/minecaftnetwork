package com.minecaftnetwork.survival;

/**
 * Regulador de inflación (T1.7), sin Bukkit. Si la masa monetaria crece más rápido que el objetivo semanal, los grifos
 * pagan menos; si crece menos, pagan un poco más: {@code factor = clamp(1 - k × (crecimiento - objetivo), min, max)}.
 */
final class InflationMath {

    private InflationMath() {}

    static double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }

    /** Crecimiento relativo de la masa monetaria en la semana (0.03 = 3 %). Sin dato de hace una semana: 0. */
    static double growth(long supplyNow, long supplyWeekAgo) {
        if (supplyWeekAgo <= 0) {
            return 0;
        }
        return (double) (supplyNow - supplyWeekAgo) / supplyWeekAgo;
    }

    /** Factor para los grifos. Antes de {@code activeAfterDays} de historia, o sin dato de hace una semana: 1.0. */
    static double factor(long supplyNow, long supplyWeekAgo, double historyDays, double activeAfterDays,
                         double target, double k, double min, double max) {
        if (historyDays < activeAfterDays || supplyWeekAgo <= 0) {
            return 1.0;
        }
        double f = 1 - k * (growth(supplyNow, supplyWeekAgo) - target);
        if (Double.isNaN(f)) {
            return 1.0;
        }
        return clamp(f, min, max);
    }

    /** Aplica el factor a un pago en dólares, redondeado a centavos. */
    static double apply(double dollars, double factor) {
        return Math.round(dollars * factor * 100) / 100.0;
    }
}
