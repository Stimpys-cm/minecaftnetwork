package com.minecaftnetwork.survival;

/**
 * Interés del banco (T1.5), sin Bukkit. Solo cobra quien completó una misión en las últimas 24 h y jugó el tiempo
 * activo mínimo; si no cumple, ese día se pierde (no se acumula para después).
 */
final class BankInterest {

    private BankInterest() {}

    static boolean eligible(boolean missionIn24h, long active24hSeconds, long minActiveSeconds) {
        return missionIn24h && active24hSeconds >= minActiveSeconds;
    }
}
