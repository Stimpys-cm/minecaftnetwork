package com.minecaftnetwork.survival;

/**
 * Curva de experiencia de las habilidades (T2.2), sin Bukkit: para pasar del nivel l-1 al l hacen falta
 * {@code round(base × l^exponente)} puntos (100 × l^1.6 por defecto), hasta el nivel máximo.
 */
record SkillCurve(double base, double exponent, int maxLevel) {

    static final SkillCurve DEFAULT = new SkillCurve(100, 1.6, 50);

    /** Experiencia para pasar del nivel l-1 al l. */
    int need(int level) {
        return (int) Math.round(base * Math.pow(Math.max(1, level), exponent));
    }

    /** Experiencia total para llegar al nivel l desde 0. */
    long total(int level) {
        long sum = 0;
        for (int l = 1; l <= Math.min(level, maxLevel); l++) {
            sum += need(l);
        }
        return sum;
    }

    int level(long xp) {
        int l = 0;
        long left = xp;
        while (l < maxLevel && left >= need(l + 1)) {
            left -= need(l + 1);
            l++;
        }
        return l;
    }

    /** Experiencia que lleva dentro del nivel actual. */
    long into(long xp) {
        return xp - total(level(xp));
    }
}
