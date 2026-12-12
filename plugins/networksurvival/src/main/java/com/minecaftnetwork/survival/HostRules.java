package com.minecaftnetwork.survival;

/** Kit de Anfitrión: reglas puras (quién puede organizar, premio, duración, zona). Sin Bukkit. */
final class HostRules {

    private HostRules() {}

    /** Motivo por el que no puede organizar, o null si puede. */
    static String check(int reputation, int minReputation, long lastHosted, long now, long waitMillis, int openNow, int maxOpen,
                        boolean hasOpen) {
        if (reputation < minReputation) {
            return "reputacion";
        }
        if (hasOpen) {
            return "ya-tiene";
        }
        if (lastHosted > 0 && now - lastHosted < waitMillis) {
            return "espera";
        }
        if (openNow >= maxOpen) {
            return "lleno";
        }
        return null;
    }

    static boolean validPrize(long cents, long maxCents) {
        return cents >= 0 && cents <= maxCents;
    }

    static int minutes(int asked, int min, int max) {
        return Math.max(min, Math.min(max, asked));
    }

    /** ¿Dentro de la zona? (cuadrado de lado 2·radio+1 alrededor del centro, toda la altura) */
    static boolean inZone(int cx, int cz, int radius, int x, int z) {
        return Math.abs(x - cx) <= radius && Math.abs(z - cz) <= radius;
    }
}
