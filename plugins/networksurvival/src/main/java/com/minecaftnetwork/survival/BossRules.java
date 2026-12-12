package com.minecaftnetwork.survival;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Reglas puras de los Jefes del Mundo (T4.5): reparto por daño en escalones y vida según jugadores. */
final class BossRules {

    enum Tier { TOP1, TOP2_3, PARTICIPANT }

    private BossRules() {}

    /**
     * Escalón de cada jugador según el daño: solo cuenta quien hizo al menos minShare del total. Entre esos, el que más
     * hizo es TOP1, los dos siguientes TOP2_3 y el resto PARTICIPANT. Empates: gana el que aparece primero en el mapa.
     */
    static Map<UUID, Tier> tiers(Map<UUID, Double> damage, double minShare) {
        Map<UUID, Tier> out = new LinkedHashMap<>();
        double total = damage.values().stream().mapToDouble(d -> Math.max(0, d)).sum();
        if (total <= 0) {
            return out;
        }
        List<Map.Entry<UUID, Double>> ok = new ArrayList<>();
        for (Map.Entry<UUID, Double> e : damage.entrySet()) {
            if (Math.max(0, e.getValue()) / total >= minShare) {
                ok.add(e);
            }
        }
        ok.sort(Map.Entry.<UUID, Double>comparingByValue().reversed());
        for (int i = 0; i < ok.size(); i++) {
            out.put(ok.get(i).getKey(), i == 0 ? Tier.TOP1 : i <= 2 ? Tier.TOP2_3 : Tier.PARTICIPANT);
        }
        return out;
    }

    /** Vida del jefe: base × (1 + porJugador × (jugadores − 1)). */
    static double health(double base, int players, double perPlayer) {
        return base * (1 + Math.max(0, perPlayer) * Math.max(0, players - 1));
    }

    /** Siguiente jefe de la rotación (vuelve al principio). */
    static int next(int current, int size) {
        return size <= 0 ? 0 : Math.floorMod(current + 1, size);
    }

    /**
     * T7.1: fase del jefe según la vida que le queda (0 = la primera). Con 3 fases: más de 2/3 → 0, más de 1/3 → 1,
     * el resto → 2. Nunca baja de fase aunque se cure: {@code current} es la fase que ya tenía.
     */
    static int phase(double healthFraction, int phases, int current) {
        if (phases <= 1) {
            return 0;
        }
        int byHealth = (int) Math.floor((1 - Math.max(0, Math.min(1, healthFraction))) * phases);
        return Math.max(current, Math.min(phases - 1, byHealth));
    }
}
