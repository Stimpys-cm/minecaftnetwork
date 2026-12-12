package com.minecaftnetwork.survival;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Reglas del pago por monstruos (T1.4), sin Bukkit:
 * <ul>
 *   <li>El jugador debe haber hecho al menos {@code minShare} de la vida máxima del monstruo.</li>
 *   <li>Anti-granja: el mundo se divide en celdas de {@code cellSize} bloques; si en una celda mueren más de
 *       {@code killsBeforePenalty} monstruos en {@code window}, cada muerte extra paga × {@code penaltyMult}.</li>
 *   <li>Topes por jugador: por hora y por día (centavos).</li>
 * </ul>
 */
final class MobPayout {

    private final double minShare;
    private final int cellSize;
    private final long windowMillis;
    private final int killsBeforePenalty;
    private final double penaltyMult;
    private final long hourCap;
    private final long dayCap;

    private final Map<String, Deque<Long>> cells = new HashMap<>();
    /** uuid → {hora, centavos esta hora, día, centavos hoy} */
    private final Map<UUID, long[]> earned = new HashMap<>();

    MobPayout(double minShare, int cellSize, long windowMillis, int killsBeforePenalty, double penaltyMult,
              long hourCapCents, long dayCapCents) {
        this.minShare = minShare;
        this.cellSize = Math.max(1, cellSize);
        this.windowMillis = windowMillis;
        this.killsBeforePenalty = killsBeforePenalty;
        this.penaltyMult = penaltyMult;
        this.hourCap = hourCapCents;
        this.dayCap = dayCapCents;
    }

    boolean enoughDamage(double playerDamage, double maxHealth) {
        return maxHealth <= 0 || playerDamage >= maxHealth * minShare - 1e-9;
    }

    String cell(String world, int blockX, int blockZ) {
        return world + ":" + Math.floorDiv(blockX, cellSize) + ":" + Math.floorDiv(blockZ, cellSize);
    }

    /** Anota una muerte en la celda y devuelve el multiplicador que le toca (1 o el penalizado). */
    synchronized double densityMult(String cell, long now) {
        Deque<Long> kills = cells.computeIfAbsent(cell, k -> new ArrayDeque<>());
        while (!kills.isEmpty() && now - kills.peekFirst() >= windowMillis) {
            kills.pollFirst();
        }
        kills.addLast(now);
        return kills.size() > killsBeforePenalty ? penaltyMult : 1.0;
    }

    /** Lo que de verdad se paga después de los topes, y lo anota. */
    synchronized long capAndRecord(UUID player, long cents, long hour, long day) {
        long[] e = earned.computeIfAbsent(player, k -> new long[]{hour, 0, day, 0});
        if (e[0] != hour) {
            e[0] = hour;
            e[1] = 0;
        }
        if (e[2] != day) {
            e[2] = day;
            e[3] = 0;
        }
        long pay = Math.max(0, Math.min(cents, Math.min(hourCap - e[1], dayCap - e[3])));
        e[1] += pay;
        e[3] += pay;
        return pay;
    }

    /** Lo ganado hoy que venía guardado en MariaDB (al encender). */
    synchronized void loadDay(UUID player, long day, long cents) {
        earned.put(player, new long[]{-1, 0, day, cents});
    }

    /** Borra celdas viejas para no crecer sin límite. */
    synchronized void purge(long now) {
        cells.values().removeIf(d -> d.isEmpty() || now - d.peekLast() >= windowMillis);
    }
}
