package com.minecaftnetwork.survival;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Quién puede cobrar "grifos" (dinero que crea el servidor) y quién puede pagar a otros (T1.3). Sin Bukkit.
 * <ul>
 *   <li>Por cada conexión (hash de IP) solo las {@code accountsPerIp} personas más antiguas cobran grifos.
 *       Una cuenta Java y una Bedrock vinculadas con Floodgate cuentan como una sola persona.</li>
 *   <li>Misiones, fuente, interés y votos piden un mínimo de juego activo (sin AFK) en las últimas 24 h.</li>
 *   <li>/pagar se bloquea hasta que la cuenta suma cierto tiempo de juego activo.</li>
 * </ul>
 */
final class FaucetPolicy {

    /** Una cuenta que entró desde la misma conexión. person = la cuenta Java vinculada, o la propia. */
    record Account(UUID uuid, UUID person, long firstJoinMillis) {}

    private final int accountsPerIp;
    private final long minActive24hSeconds;
    private final long minActiveForPaySeconds;

    FaucetPolicy(int accountsPerIp, long minActive24hSeconds, long minActiveForPaySeconds) {
        this.accountsPerIp = accountsPerIp;
        this.minActive24hSeconds = minActive24hSeconds;
        this.minActiveForPaySeconds = minActiveForPaySeconds;
    }

    long minActive24h() {
        return minActive24hSeconds;
    }

    long minActiveForPay() {
        return minActiveForPaySeconds;
    }

    /** true si la persona está entre las {@code accountsPerIp} más antiguas de su conexión. */
    boolean ipAllows(UUID person, Collection<Account> sameIp) {
        if (accountsPerIp <= 0) {
            return true;
        }
        // la fecha de una persona es la de su cuenta más antigua
        Map<UUID, Long> first = new HashMap<>();
        for (Account a : sameIp) {
            first.merge(a.person(), a.firstJoinMillis(), Math::min);
        }
        if (!first.containsKey(person)) {
            return true;   // sin datos de conexión: no se castiga
        }
        List<Map.Entry<UUID, Long>> order = new ArrayList<>(first.entrySet());
        order.sort(Map.Entry.<UUID, Long>comparingByValue().thenComparing(e -> e.getKey().toString(), Comparator.naturalOrder()));
        for (int i = 0; i < Math.min(accountsPerIp, order.size()); i++) {
            if (order.get(i).getKey().equals(person)) {
                return true;
            }
        }
        return false;
    }

    boolean activeEnough(long active24hSeconds) {
        return active24hSeconds >= minActive24hSeconds;
    }

    /** Recompensa que pide tiempo activo (misiones, fuente, interés, votos). */
    boolean faucet(UUID person, Collection<Account> sameIp, long active24hSeconds) {
        return activeEnough(active24hSeconds) && ipAllows(person, sameIp);
    }

    boolean canPay(long totalActiveSeconds) {
        return totalActiveSeconds >= minActiveForPaySeconds;
    }

    /**
     * Tiempo activo aproximado en las últimas 24 h con contadores por día: todo lo de hoy más la parte de ayer que
     * todavía cae dentro de las 24 h (proporcional a lo que falta del día).
     */
    static long last24h(long todaySeconds, long yesterdaySeconds, double fractionOfTodayElapsed) {
        double f = Math.max(0, Math.min(1, fractionOfTodayElapsed));
        return todaySeconds + Math.round(yesterdaySeconds * (1 - f));
    }
}
