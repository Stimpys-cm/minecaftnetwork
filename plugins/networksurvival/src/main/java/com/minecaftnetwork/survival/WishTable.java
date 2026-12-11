package com.minecaftnetwork.survival;

import java.util.List;

/** Sorteo de premios de la fuente de los deseos (T1.5), sin Bukkit. */
final class WishTable {

    private WishTable() {}

    /** true si las probabilidades suman 1 (con margen de redondeo). */
    static boolean sumsToOne(List<Double> probs) {
        double sum = 0;
        for (double p : probs) {
            if (p < 0) {
                return false;
            }
            sum += p;
        }
        return Math.abs(sum - 1.0) < 1e-6;
    }

    /** Índice elegido con {@code random01} en [0, 1); los pesos no tienen que sumar 1. */
    static int pick(List<Double> weights, double random01) {
        double total = 0;
        for (double w : weights) {
            total += Math.max(0, w);
        }
        if (weights.isEmpty() || total <= 0) {
            return -1;
        }
        double r = random01 * total;
        for (int i = 0; i < weights.size(); i++) {
            r -= Math.max(0, weights.get(i));
            if (r < 0) {
                return i;
            }
        }
        return weights.size() - 1;
    }

    /** Valor esperado en dinero (para revisar el balance). */
    static double expectedMoney(List<Double> probs, List<Double> money) {
        double ev = 0;
        for (int i = 0; i < probs.size(); i++) {
            ev += probs.get(i) * money.get(i);
        }
        return ev;
    }
}
