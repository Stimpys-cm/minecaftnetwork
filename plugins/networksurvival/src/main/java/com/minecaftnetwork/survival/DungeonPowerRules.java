package com.minecaftnetwork.survival;

import java.util.List;
import java.util.random.RandomGenerator;

/**
 * Mazmorras: dificultad por oleada, nota de la partida y botín por pesos. Lógica pura (sin Bukkit) para probarla.
 */
final class DungeonPowerRules {

    private DungeonPowerRules() {
    }

    /**
     * Multiplicador de vida o daño de un monstruo: base de la mazmorra, más un extra por cada oleada después de la
     * primera (el jefe cuenta como la oleada siguiente a la última).
     */
    static double scale(double base, double perWave, int wave) {
        return Math.max(0.1, base) * (1 + Math.max(0, perWave) * Math.max(0, wave - 1));
    }

    /**
     * Nota de la partida: S, A, B o C. Cuenta el tiempo usado (sobre el límite) y las muertes del grupo.
     * S: sin muertes y en menos de la mitad del tiempo. A: sin muertes. B: como mucho una muerte por cada 2 jugadores.
     */
    static String grade(long usedMs, long limitMs, int deaths, int players) {
        double used = limitMs <= 0 ? 1 : (double) usedMs / limitMs;
        if (deaths == 0 && used <= 0.5) {
            return "S";
        }
        if (deaths == 0) {
            return "A";
        }
        if (deaths <= Math.max(1, players / 2)) {
            return "B";
        }
        return "C";
    }

    /** Una entrada de la tabla de botín: qué es (texto de config) y su peso. */
    record Loot(String what, int weight) {
    }

    /** Elige una entrada al azar según el peso; null si la tabla está vacía. */
    static Loot roll(List<Loot> table, RandomGenerator rnd) {
        int total = 0;
        for (Loot l : table) {
            total += Math.max(0, l.weight());
        }
        if (total <= 0) {
            return null;
        }
        int pick = rnd.nextInt(total);
        for (Loot l : table) {
            pick -= Math.max(0, l.weight());
            if (pick < 0) {
                return l;
            }
        }
        return table.getLast();
    }

    /** Tiradas de botín: las de la mazmorra más las extra de la nota, más una por cada élite que cayó (con tope). */
    static int rolls(int base, int gradeExtra, int elites, int maxEliteRolls) {
        return Math.max(0, base) + Math.max(0, gradeExtra) + Math.min(Math.max(0, elites), Math.max(0, maxEliteRolls));
    }
}
