package com.minecaftnetwork.survival;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Reglas puras de las Grietas de la Marchitez (T4.2): dónde pueden salir, cómo crecen y cómo se reparte. */
final class RiftRules {

    enum Spot { OK, WRONG_WORLD, OUTSIDE_BORDER, NEAR_SPAWN, IN_CITY, IN_CLAIM, NEAR_RIFT, BAD_GROUND }

    record Center(String world, int x, int z) {}

    private RiftRules() {}

    /**
     * ¿Puede salir una grieta aquí? La zona entera (radio) tiene que quedar fuera de ciudades y reclamos: inCity e
     * inClaim ya vienen calculados para el centro y los bordes. ground: el bloque de suelo es sólido y no es agua/lava.
     */
    static Spot check(String world, int x, int z, Collection<String> worlds, int borderRadius, int spawnX, int spawnZ,
                      int minFromSpawn, boolean inCity, boolean inClaim, boolean ground, Collection<Center> others, int minBetween) {
        if (!worlds.contains(world)) {
            return Spot.WRONG_WORLD;
        }
        if (borderRadius > 0 && (Math.abs(x) > borderRadius || Math.abs(z) > borderRadius)) {
            return Spot.OUTSIDE_BORDER;
        }
        if (dist2(x, z, spawnX, spawnZ) < (long) minFromSpawn * minFromSpawn) {
            return Spot.NEAR_SPAWN;
        }
        if (inCity) {
            return Spot.IN_CITY;
        }
        if (inClaim) {
            return Spot.IN_CLAIM;
        }
        for (Center c : others) {
            if (c.world().equals(world) && dist2(x, z, c.x(), c.z()) < (long) minBetween * minBetween) {
                return Spot.NEAR_RIFT;
            }
        }
        return ground ? Spot.OK : Spot.BAD_GROUND;
    }

    private static long dist2(int x1, int z1, int x2, int z2) {
        long dx = x1 - x2;
        long dz = z1 - z2;
        return dx * dx + dz * dz;
    }

    /** Nivel actual: empieza en start y sube 1 cada growMs sin limpiarse, hasta max. */
    static int level(int start, long createdAt, long now, long growMs, int max) {
        if (growMs <= 0 || now <= createdAt) {
            return Math.min(start, max);
        }
        long grown = (now - createdAt) / growMs;
        return (int) Math.min(max, start + grown);
    }

    /**
     * Reparto por participación (daño hecho). Recibe quien hizo al menos minShare del total; cada uno se lleva
     * pot × su parte (redondeo hacia abajo, al menos 1). Devuelve jugador → cantidad.
     */
    static Map<UUID, Integer> share(Map<UUID, Double> damage, int pot, double minShare) {
        Map<UUID, Integer> out = new LinkedHashMap<>();
        double total = damage.values().stream().mapToDouble(d -> Math.max(0, d)).sum();
        if (total <= 0 || pot <= 0) {
            return out;
        }
        damage.entrySet().stream().sorted(Map.Entry.<UUID, Double>comparingByValue().reversed()).forEach(e -> {
            double part = Math.max(0, e.getValue()) / total;
            if (part >= minShare) {
                out.put(e.getKey(), Math.max(1, (int) Math.floor(pot * part)));
            }
        });
        return out;
    }

    /** Monstruos por oleada: base + nivel + jugadores cerca, con tope. */
    static int waveSize(int base, int level, int players, int cap) {
        return Math.max(1, Math.min(cap, base + level + Math.max(0, players - 1)));
    }
}
