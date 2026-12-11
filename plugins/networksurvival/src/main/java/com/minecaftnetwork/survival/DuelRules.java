package com.minecaftnetwork.survival;

/** Reglas de los duelos con apuesta (T1.6), sin Bukkit. Dinero en centavos. */
final class DuelRules {

    private DuelRules() {}

    /** null si la apuesta vale; si no, la clave del mensaje de error. */
    static String check(long stake, long min, long max, int pairToday, int maxPerPair) {
        if (stake < min || stake > max) {
            return "duel-stake";
        }
        if (pairToday >= maxPerPair) {
            return "duel-pair-limit";
        }
        return null;
    }

    /** Lo que se lleva el ganador: las dos apuestas menos la comisión, que se destruye. */
    static long prize(long stake, double burn) {
        long pot = Math.multiplyExact(stake, 2);
        double b = Math.max(0, Math.min(1, burn));
        return pot - Math.round(pot * b);
    }

    /** ¿Este golpe lo mataría? (vida + absorción). */
    static boolean lethal(double health, double absorption, double finalDamage) {
        return finalDamage >= health + Math.max(0, absorption);
    }
}
