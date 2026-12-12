package com.minecaftnetwork.survival;

import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/** T4.6: reglas puras del KOTH (captura de la zona, bandos, participación y parte para la ciudad). Sin Bukkit. */
final class KothRules {

    private KothRules() {}

    /** Quién va ganando la zona y cuántos segundos lleva acumulados. holder null = nadie. */
    record State(String holder, double seconds) {
        static final State EMPTY = new State(null, 0);
    }

    /**
     * Un paso de captura. Un solo bando dentro: si es el que lleva la zona (o no la lleva nadie) suma; si es otro, primero
     * baja el contador del anterior y, al llegar a 0, pasa a ser suyo. Dos o más bandos: disputada, no cambia. Vacía: no cambia.
     */
    static State step(State s, Set<String> sides, double dt) {
        if (sides.size() != 1) {
            return s;
        }
        String side = sides.iterator().next();
        if (s.holder() == null || s.holder().equals(side)) {
            return new State(side, s.seconds() + dt);
        }
        double left = s.seconds() - dt;
        return left > 0 ? new State(s.holder(), left) : new State(side, 0);
    }

    static boolean captured(State s, double required) {
        return s.holder() != null && s.seconds() >= required;
    }

    /** Bando de un jugador: su ciudad, si no su clan, si no él solo. */
    static String side(Integer city, Integer clan, UUID player) {
        if (city != null) {
            return "ciudad:" + city;
        }
        if (clan != null) {
            return "clan:" + clan;
        }
        return "jugador:" + player;
    }

    /** Quienes estuvieron en la zona al menos min segundos. */
    static Set<UUID> participants(Map<UUID, Integer> seconds, int min) {
        Set<UUID> out = new TreeSet<>();
        seconds.forEach((id, s) -> {
            if (s >= min) {
                out.add(id);
            }
        });
        return out;
    }

    /** Parte extra para la tesorería de la ciudad del capturador (no se le resta a él). */
    static long cityShare(long captorCents, double rate) {
        return Math.round(Math.max(0, captorCents) * Math.max(0, rate));
    }

    /** ¿Toca empezar otro KOTH? */
    static boolean due(long lastStart, long intervalMs, long now) {
        return now - lastStart >= intervalMs;
    }
}
