package com.minecaftnetwork.survival;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * T4.4: reglas puras de Pesadilla I–V: entrada, fuerza de los enemigos, castigo al morir y afijos de la semana.
 * Dinero en centavos. Sin Bukkit: se prueba solo.
 */
final class NightmareRules {

    private NightmareRules() {}

    /** Entrada: base × multiplicador (Pesadilla I) × (1 + incremento × (nivel − 1)). Nivel 0 = Normal. */
    static long entry(long base, int level, double firstMultiplier, double perLevel) {
        if (level <= 0) {
            return base;
        }
        return Math.round(base * firstMultiplier * (1 + perLevel * (level - 1)));
    }

    /** Multiplicador de vida y daño de los enemigos: 1 en Normal; 1 + primero + extra × (nivel − 1) en Pesadilla. */
    static double strength(int level, double first, double perExtra) {
        return level <= 0 ? 1.0 : 1.0 + first + perExtra * (level - 1);
    }

    /** Castigo al morir en Pesadilla: un % del monedero con tope; se destruye (nunca cae al suelo). */
    static long deathPenalty(long wallet, double rate, long cap) {
        long p = Math.round(Math.max(0, wallet) * Math.max(0, Math.min(1, rate)));
        return cap > 0 ? Math.min(p, cap) : p;
    }

    /** Cuántos afijos tiene un nivel: 1 en I–II, 2 en III–IV, 3 en V. */
    static int affixCount(int level, int low, int mid, int high) {
        if (level <= 0) {
            return 0;
        }
        return level <= 2 ? low : level <= 4 ? mid : high;
    }

    /**
     * Afijos de la semana: la lista se baraja con la semana como semilla (igual para todos y toda la semana) y cada nivel
     * toma los primeros que le tocan. Cambia cada semana.
     */
    static List<String> affixes(List<String> all, String isoWeek, int count) {
        List<String> copy = new ArrayList<>(all);
        java.util.Collections.shuffle(copy, new Random(isoWeek.hashCode() * 31L + 7));
        return copy.subList(0, Math.max(0, Math.min(count, copy.size())));
    }

    static String roman(int level) {
        return switch (level) {
            case 1 -> "I";
            case 2 -> "II";
            case 3 -> "III";
            case 4 -> "IV";
            case 5 -> "V";
            default -> String.valueOf(level);
        };
    }

    /** Una victoria en Pesadilla: quién, en qué nivel y en cuánto tiempo. */
    record Clear(java.util.UUID player, int level, long millis) {}

    /**
     * Ranking semanal: la mejor marca de cada jugador (más nivel gana; a igual nivel, menos tiempo) y de mejor a peor.
     * A igual nivel y tiempo, el orden de llegada se mantiene.
     */
    static List<Clear> rank(List<Clear> clears, int limit) {
        java.util.Map<java.util.UUID, Clear> best = new java.util.LinkedHashMap<>();
        java.util.Comparator<Clear> better = java.util.Comparator.comparingInt(Clear::level).reversed().thenComparingLong(Clear::millis);
        for (Clear c : clears) {
            best.merge(c.player(), c, (a, b) -> better.compare(b, a) < 0 ? b : a);
        }
        return best.values().stream().sorted(better).limit(Math.max(0, limit)).toList();
    }
}
