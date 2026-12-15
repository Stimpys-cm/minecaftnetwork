package com.minecaftnetwork.survival;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Reglas puras del Bestiario, la Bitácora y los logros (T2.7). */
final class BestiaryRules {

    /** El bonus de daño del bestiario nunca pasa de esto, diga lo que diga el config. */
    static final double HARD_MAX_BONUS = 0.05;
    static final int MAX_RANK = 5;

    private BestiaryRules() {}

    /** Rango (0..5) con estas muertes. Umbrales en orden creciente; se usan los 5 primeros. */
    static int rank(long kills, List<Integer> thresholds) {
        int r = 0;
        for (int i = 0; i < thresholds.size() && i < MAX_RANK; i++) {
            if (kills >= thresholds.get(i)) {
                r = i + 1;
            }
        }
        return r;
    }

    /** Bonus de daño contra ese mob: perRank por rango, tope maxBonus y nunca más de 5 %. */
    static double bonus(int rank, double perRank, double maxBonus) {
        double cap = Math.min(Math.max(0, maxBonus), HARD_MAX_BONUS);
        return Math.max(0, Math.min(Math.max(0, rank) * Math.max(0, perRank), cap));
    }

    /** Muertes que faltan para el siguiente rango (-1 si ya está en el máximo). */
    static long toNext(long kills, List<Integer> thresholds) {
        int r = rank(kills, thresholds);
        if (r >= Math.min(MAX_RANK, thresholds.size())) {
            return -1;
        }
        return thresholds.get(r) - kills;
    }

    /** ¿Todos los mobs de la familia llegaron a este rango? */
    static boolean familyComplete(Map<String, Long> kills, Collection<String> mobs, List<Integer> thresholds, int neededRank) {
        if (mobs.isEmpty()) {
            return false;
        }
        for (String m : mobs) {
            if (rank(kills.getOrDefault(m, 0L), thresholds) < neededRank) {
                return false;
            }
        }
        return true;
    }

    /** ¿Encontró todas las páginas del capítulo? */
    static boolean chapterComplete(Collection<String> found, Collection<String> chapter) {
        return !chapter.isEmpty() && found.containsAll(chapter);
    }

    /** Categoría de un logro según su tipo (si el config no la dice): 5 categorías. */
    static String category(String type) {
        String t = type.toLowerCase(Locale.ROOT);
        if (t.startsWith("nivel") || t.equals("minerales")) {
            return "oficios";
        }
        return switch (t) {
            case "monstruos", "bestiario" -> "caza";
            case "misiones", "racha", "cajas" -> "constancia";
            case "ciudad", "clan" -> "comunidad";
            case "paginas", "titulos" -> "exploracion";
            default -> "oficios";
        };
    }
}
