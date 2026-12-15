package com.minecaftnetwork.survival;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/** Bienvenida de regreso y Pase sin presión: reglas puras. */
final class WelcomeRules {

    private WelcomeRules() {}

    /** Días completos fuera (0 si no hay dato). */
    static long daysAway(long previousSeen, long now) {
        return previousSeen <= 0 || now <= previousSeen ? 0 : (now - previousSeen) / 86_400_000L;
    }

    /** ¿Cuenta como regreso? */
    static boolean returning(long previousSeen, long now, int minDays) {
        return previousSeen > 0 && daysAway(previousSeen, now) >= Math.max(1, minDays);
    }

    /** ¿Siguen abiertas las misiones de regreso? */
    static boolean open(long start, long now, int days) {
        return start > 0 && now - start < Math.max(1, days) * 86_400_000L;
    }

    /** Progreso como texto "2,0,1" ↔ arreglo; lo que falte o no se lea cuenta 0. */
    static int[] parse(String s, int n) {
        int[] out = new int[n];
        if (s == null || s.isBlank()) {
            return out;
        }
        String[] parts = s.split(",");
        for (int i = 0; i < n && i < parts.length; i++) {
            try {
                out[i] = Math.max(0, Integer.parseInt(parts[i].strip()));
            } catch (NumberFormatException ignored) {
                // se queda en 0
            }
        }
        return out;
    }

    static String format(int[] progress) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < progress.length; i++) {
            sb.append(i == 0 ? "" : ",").append(progress[i]);
        }
        return sb.toString();
    }

    static boolean allDone(int[] progress, int[] need) {
        for (int i = 0; i < need.length; i++) {
            if (i >= progress.length || progress[i] < need[i]) {
                return false;
            }
        }
        return true;
    }

    /** Multiplicador de XP del Pase: {@code mult} en los últimos {@code lastDays} días antes del fin; si no, 1. */
    static double passMultiplier(LocalDate today, LocalDate end, int lastDays, double mult) {
        if (end == null || lastDays <= 0 || !today.isBefore(end)) {
            return 1;
        }
        return ChronoUnit.DAYS.between(today, end) <= lastDays ? Math.max(1, mult) : 1;
    }
}
