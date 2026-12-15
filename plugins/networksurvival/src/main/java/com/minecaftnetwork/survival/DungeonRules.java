package com.minecaftnetwork.survival;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Random;

/** T4.3: reglas puras de las mazmorras instanciadas: huecos de instancia, espera entre partidas y el puzle de orden. */
final class DungeonRules {

    enum Click { RIGHT, WRONG, DONE }

    private DungeonRules() {}

    /** Primer hueco libre (0..max-1) o -1 si están todos ocupados. */
    static int freeSlot(Collection<Integer> taken, int max) {
        for (int i = 0; i < max; i++) {
            if (!taken.contains(i)) {
                return i;
            }
        }
        return -1;
    }

    /** Milisegundos que faltan para poder volver a entrar (0 = ya puede). */
    static long cooldownLeft(long lastFinish, long cooldownMs, long now) {
        if (lastFinish <= 0 || cooldownMs <= 0) {
            return 0;
        }
        return Math.max(0, lastFinish + cooldownMs - now);
    }

    /** Orden al azar de n piezas distintas (0..n-1). */
    static List<Integer> sequence(int n, Random r) {
        List<Integer> s = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            s.add(i);
        }
        java.util.Collections.shuffle(s, r);
        return s;
    }

    /** Clic en la pieza clicked con progress aciertos hechos: bien, mal (vuelve a empezar) o terminado. */
    static Click click(List<Integer> sequence, int progress, int clicked) {
        if (progress < 0 || progress >= sequence.size() || sequence.get(progress) != clicked) {
            return Click.WRONG;
        }
        return progress + 1 == sequence.size() ? Click.DONE : Click.RIGHT;
    }
}
