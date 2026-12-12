package com.minecaftnetwork.survival;

import java.util.Map;
import java.util.UUID;

/** Sorteo de la lotería (T1.5), sin Bukkit: más boletos = más probabilidad. */
final class LotteryDraw {

    private LotteryDraw() {}

    /** Ganador con {@code random01} en [0, 1); null si no hay boletos. El orden del mapa debe ser estable. */
    static UUID pick(Map<UUID, Integer> tickets, double random01) {
        long total = 0;
        for (int t : tickets.values()) {
            total += Math.max(0, t);
        }
        if (total <= 0) {
            return null;
        }
        long r = (long) Math.floor(random01 * total);
        for (Map.Entry<UUID, Integer> e : tickets.entrySet()) {
            r -= Math.max(0, e.getValue());
            if (r < 0) {
                return e.getKey();
            }
        }
        return null;
    }

    /** Premio = bote × porcentaje; lo demás se destruye. */
    static long prize(long potCents, double winnerShare) {
        return Math.round(potCents * Math.max(0, Math.min(1, winnerShare)));
    }
}
