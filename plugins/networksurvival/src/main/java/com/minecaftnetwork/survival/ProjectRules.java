package com.minecaftnetwork.survival;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * T5.1: reglas puras de los Proyectos de la Aldea. Cada requisito (un material, una esencia o dinero en centavos) pesa
 * igual; el avance es el promedio de lo cubierto de cada uno. Las fases se abren al llegar a k/fases del avance.
 */
final class ProjectRules {

    private ProjectRules() {}

    /** Cuánto se acepta de una donación: nunca más de lo que falta. */
    static long accept(long needed, long have, long offered) {
        return Math.max(0, Math.min(offered, needed - have));
    }

    /** Avance 0..1: promedio de min(1, tiene/necesita) de cada requisito. */
    static double progress(Map<String, Long> needed, Map<String, Long> have) {
        if (needed.isEmpty()) {
            return 0;
        }
        double sum = 0;
        for (Map.Entry<String, Long> e : needed.entrySet()) {
            long n = Math.max(1, e.getValue());
            sum += Math.min(1.0, (double) Math.max(0, have.getOrDefault(e.getKey(), 0L)) / n);
        }
        return sum / needed.size();
    }

    /** Fase alcanzada (0 = ninguna; fases = terminado). */
    static int phase(double progress, int phases) {
        if (phases <= 0) {
            return 0;
        }
        return (int) Math.min(phases, Math.floor(progress * phases + 1e-9));
    }

    /** Puntos de donante: parte del proyecto que cubre esta donación, en diezmilésimas (el proyecto entero = 10,000). */
    static long points(long amount, long needed, int requirements) {
        if (needed <= 0 || requirements <= 0) {
            return 0;
        }
        return Math.round(10_000.0 * amount / needed / requirements);
    }

    /** Los mayores donantes (más puntos primero; a igual puntos, el orden de entrada). */
    static List<UUID> top(Map<UUID, Long> points, int n) {
        return points.entrySet().stream().sorted(Map.Entry.<UUID, Long>comparingByValue(Comparator.reverseOrder()))
                .limit(Math.max(0, n)).map(Map.Entry::getKey).toList();
    }
}
