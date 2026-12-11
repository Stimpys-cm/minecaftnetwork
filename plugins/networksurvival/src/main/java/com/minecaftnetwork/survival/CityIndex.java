package com.minecaftnetwork.survival;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Índice espacial de ciudades y parcelas (T3.1). Sin Bukkit para poder probarlo. Una ciudad es un cuadrado de radio
 * {@code r} alrededor de su núcleo; su zona reservada es ese cuadrado más {@code buffer} bloques. Las parcelas son AABB.
 * Búsqueda por chunk: chunkKey → ciudades/parcelas que tocan ese chunk; luego se comprueba el borde exacto.
 */
final class CityIndex {

    record Area(int cityId, String world, int cx, int cz, int radius) {
        boolean contains(int x, int z) {
            return Math.abs(x - cx) <= radius && Math.abs(z - cz) <= radius;
        }

        boolean containsWithBuffer(int x, int z, int buffer) {
            return Math.abs(x - cx) <= radius + buffer && Math.abs(z - cz) <= radius + buffer;
        }

        /** ¿Los dos cuadrados (cada uno con su radio + extra) se tocan? */
        boolean overlaps(Area o, int extra) {
            return world.equals(o.world) && Math.abs(cx - o.cx) <= radius + o.radius + extra
                    && Math.abs(cz - o.cz) <= radius + o.radius + extra;
        }
    }

    record Box(int plotId, int cityId, String world, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        Box {
            if (minX > maxX || minY > maxY || minZ > maxZ) {
                throw new IllegalArgumentException("caja al revés");
            }
        }

        boolean contains(int x, int y, int z) {
            return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
        }

        boolean intersects(Box o) {
            return world.equals(o.world) && minX <= o.maxX && maxX >= o.minX && minY <= o.maxY && maxY >= o.minY
                    && minZ <= o.maxZ && maxZ >= o.minZ;
        }

        /** ¿Toda la caja (en planta) está dentro del cuadrado de la ciudad? */
        boolean insideArea(Area a) {
            return world.equals(a.world()) && a.contains(minX, minZ) && a.contains(maxX, maxZ);
        }
    }

    private final int buffer;
    private final Map<Integer, Area> areas = new HashMap<>();
    private final Map<Integer, Box> plots = new HashMap<>();
    /** mundo → chunkKey → ciudades cuya zona reservada toca el chunk. */
    private final Map<String, Map<Long, Set<Integer>>> areaChunks = new HashMap<>();
    /** mundo → chunkKey → parcelas que tocan el chunk. */
    private final Map<String, Map<Long, Set<Integer>>> plotChunks = new HashMap<>();

    CityIndex(int buffer) {
        this.buffer = Math.max(0, buffer);
    }

    static long chunkKey(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) | (chunkZ & 0xffffffffL);
    }

    private static void eachChunk(int minX, int minZ, int maxX, int maxZ, java.util.function.LongConsumer f) {
        for (int x = minX >> 4; x <= maxX >> 4; x++) {
            for (int z = minZ >> 4; z <= maxZ >> 4; z++) {
                f.accept(chunkKey(x, z));
            }
        }
    }

    // ------------------------------------------------------------------ ciudades

    void putCity(Area a) {
        removeCity(a.cityId());
        areas.put(a.cityId(), a);
        int r = a.radius() + buffer;
        Map<Long, Set<Integer>> m = areaChunks.computeIfAbsent(a.world(), k -> new HashMap<>());
        eachChunk(a.cx() - r, a.cz() - r, a.cx() + r, a.cz() + r, key -> m.computeIfAbsent(key, k -> new HashSet<>()).add(a.cityId()));
    }

    void removeCity(int cityId) {
        Area old = areas.remove(cityId);
        if (old == null) {
            return;
        }
        int r = old.radius() + buffer;
        Map<Long, Set<Integer>> m = areaChunks.get(old.world());
        eachChunk(old.cx() - r, old.cz() - r, old.cx() + r, old.cz() + r, key -> {
            Set<Integer> s = m.get(key);
            if (s != null) {
                s.remove(cityId);
                if (s.isEmpty()) {
                    m.remove(key);
                }
            }
        });
        new ArrayList<>(plots.values()).stream().filter(b -> b.cityId() == cityId).forEach(b -> removePlot(b.plotId()));
    }

    Area city(int id) {
        return areas.get(id);
    }

    Collection<Area> cities() {
        return areas.values();
    }

    private Set<Integer> candidates(String world, int x, int z) {
        Map<Long, Set<Integer>> m = areaChunks.get(world);
        Set<Integer> s = m == null ? null : m.get(chunkKey(x >> 4, z >> 4));
        return s == null ? Set.of() : s;
    }

    /** Ciudad cuyo territorio contiene el punto, o null. */
    Integer cityAt(String world, int x, int z) {
        for (int id : candidates(world, x, z)) {
            if (areas.get(id).contains(x, z)) {
                return id;
            }
        }
        return null;
    }

    /** Ciudad cuyo territorio o zona reservada contiene el punto, o null. */
    Integer reservedAt(String world, int x, int z) {
        for (int id : candidates(world, x, z)) {
            if (areas.get(id).containsWithBuffer(x, z, buffer)) {
                return id;
            }
        }
        return null;
    }

    /** Ciudades cuya zona reservada toca un rectángulo (para terrenos de GriefPrevention). */
    Set<Integer> reservedTouching(String world, int minX, int minZ, int maxX, int maxZ) {
        Set<Integer> out = new HashSet<>();
        Map<Long, Set<Integer>> m = areaChunks.get(world);
        if (m == null) {
            return out;
        }
        eachChunk(minX, minZ, maxX, maxZ, key -> {
            for (int id : m.getOrDefault(key, Set.of())) {
                Area a = areas.get(id);
                int r = a.radius() + buffer;
                if (minX <= a.cx() + r && maxX >= a.cx() - r && minZ <= a.cz() + r && maxZ >= a.cz() - r) {
                    out.add(id);
                }
            }
        });
        return out;
    }

    /** ¿Una ciudad nueva aquí quedaría a menos de minDistance del borde de otra? */
    boolean tooClose(Area candidate, int minDistance) {
        for (Area a : areas.values()) {
            if (a.cityId() != candidate.cityId() && a.overlaps(candidate, minDistance)) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ parcelas

    /** Añade la parcela si está dentro de su ciudad y no pisa otra. Devuelve false si no se puede. */
    boolean putPlot(Box b) {
        Area a = areas.get(b.cityId());
        if (a == null || !b.insideArea(a) || overlapsPlot(b)) {
            return false;
        }
        plots.put(b.plotId(), b);
        Map<Long, Set<Integer>> m = plotChunks.computeIfAbsent(b.world(), k -> new HashMap<>());
        eachChunk(b.minX(), b.minZ(), b.maxX(), b.maxZ(), key -> m.computeIfAbsent(key, k -> new HashSet<>()).add(b.plotId()));
        return true;
    }

    void removePlot(int plotId) {
        Box b = plots.remove(plotId);
        if (b == null) {
            return;
        }
        Map<Long, Set<Integer>> m = plotChunks.get(b.world());
        eachChunk(b.minX(), b.minZ(), b.maxX(), b.maxZ(), key -> {
            Set<Integer> s = m.get(key);
            if (s != null) {
                s.remove(plotId);
                if (s.isEmpty()) {
                    m.remove(key);
                }
            }
        });
    }

    Box plot(int id) {
        return plots.get(id);
    }

    /** ¿Pisa alguna parcela existente (que no sea ella misma)? */
    boolean overlapsPlot(Box b) {
        Map<Long, Set<Integer>> m = plotChunks.get(b.world());
        if (m == null) {
            return false;
        }
        Set<Integer> seen = new HashSet<>();
        boolean[] hit = {false};
        eachChunk(b.minX(), b.minZ(), b.maxX(), b.maxZ(), key -> {
            for (int id : m.getOrDefault(key, Set.of())) {
                if (!hit[0] && id != b.plotId() && seen.add(id) && plots.get(id).intersects(b)) {
                    hit[0] = true;
                }
            }
        });
        return hit[0];
    }

    /** Parcela que contiene el punto, o null. */
    Box plotAt(String world, int x, int y, int z) {
        Map<Long, Set<Integer>> m = plotChunks.get(world);
        if (m == null) {
            return null;
        }
        for (int id : m.getOrDefault(chunkKey(x >> 4, z >> 4), Set.of())) {
            Box b = plots.get(id);
            if (b.contains(x, y, z)) {
                return b;
            }
        }
        return null;
    }

    List<Box> plotsOf(int cityId) {
        return plots.values().stream().filter(b -> b.cityId() == cityId).toList();
    }
}
