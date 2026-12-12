package com.minecaftnetwork.survival;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** T5.6: reglas puras del Pase de temporada (niveles por XP y niveles ya reclamados como bits). */
final class PassRules {

    private PassRules() {}

    /** Nivel alcanzado: XP / XP por nivel, con tope. */
    static int tier(long xp, int perLevel, int max) {
        if (perLevel <= 0) {
            return 0;
        }
        return (int) Math.min(max, Math.max(0, xp) / perLevel);
    }

    /** XP que falta para el siguiente nivel (0 en el tope). */
    static long toNext(long xp, int perLevel, int max) {
        int t = tier(xp, perLevel, max);
        return t >= max ? 0 : (long) (t + 1) * perLevel - Math.max(0, xp);
    }

    static boolean claimed(byte[] bits, int level) {
        int i = level - 1;
        return i >= 0 && i / 8 < bits.length && (bits[i / 8] & (1 << (i % 8))) != 0;
    }

    static byte[] mark(byte[] bits, int level) {
        int i = level - 1;
        byte[] out = Arrays.copyOf(bits, Math.max(bits.length, i / 8 + 1));
        out[i / 8] |= (byte) (1 << (i % 8));
        return out;
    }

    /** Niveles alcanzados que aún no se reclamaron, en orden. */
    static List<Integer> claimable(byte[] bits, int tier) {
        List<Integer> out = new ArrayList<>();
        for (int l = 1; l <= tier; l++) {
            if (!claimed(bits, l)) {
                out.add(l);
            }
        }
        return out;
    }

    /** Qué tipo de premio gratis toca en un nivel: cada 10 un título, cada 5 una llave, el resto polvo. */
    static String freeKind(int level) {
        if (level % 10 == 0) {
            return "titulo";
        }
        return level % 5 == 0 ? "llave" : "polvo";
    }
}
