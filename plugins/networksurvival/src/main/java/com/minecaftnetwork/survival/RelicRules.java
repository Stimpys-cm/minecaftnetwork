package com.minecaftnetwork.survival;

import java.util.ArrayList;
import java.util.List;

/** Reliquias y Runas: reglas puras (qué runas cuentan, si cae una reliquia, cuál, esperas). Sin Bukkit. */
final class RelicRules {

    private RelicRules() {}

    /** Runas activas: las primeras {@code max} distintas en el orden de las ranuras (casco, peto, pantalones, botas, mano). */
    static List<String> active(List<String> inSlotOrder, int max) {
        List<String> out = new ArrayList<>();
        for (String r : inSlotOrder) {
            if (out.size() >= Math.max(0, max)) {
                break;
            }
            if (r != null && !r.isBlank() && !out.contains(r)) {
                out.add(r);
            }
        }
        return out;
    }

    /** ¿Hay más runas puestas de las que cuentan? (para avisar) */
    static boolean over(List<String> inSlotOrder, int max) {
        return inSlotOrder.stream().filter(r -> r != null && !r.isBlank()).distinct().count() > Math.max(0, max);
    }

    /** Probabilidad de la Pesadilla: base + por nivel × (nivel − 1), entre 0 y 1. */
    static double nightmareChance(double base, double perLevel, int level) {
        return Math.max(0, Math.min(1, base + perLevel * Math.max(0, level - 1)));
    }

    /** ¿Cae? roll en [0, 1). */
    static boolean drops(double chance, double roll) {
        return roll < chance;
    }

    /** Cuál de la lista (roll en [0, 1)); null si está vacía. */
    static String pick(List<String> ids, double roll) {
        if (ids.isEmpty()) {
            return null;
        }
        int i = (int) Math.floor(Math.max(0, Math.min(0.999999, roll)) * ids.size());
        return ids.get(i);
    }

    /** ¿Pasó la espera? */
    static boolean ready(long last, long now, long waitMillis) {
        return now - last >= waitMillis;
    }
}
