package com.minecaftnetwork.survival;

import java.util.List;

/** Reglas puras de la cadena tutorial "Brote" (T2.8). Los pasos se cumplen en orden; cada uno tiene un disparador. */
final class TutorialRules {

    private TutorialRules() {}

    /** Progreso nuevo si el evento cumple el paso actual; -1 si no avanza (otro evento, ya terminado o progreso raro). */
    static int advance(int progress, String event, List<String> triggers) {
        if (progress < 0 || progress >= triggers.size() || event == null) {
            return -1;
        }
        return triggers.get(progress).equalsIgnoreCase(event) ? progress + 1 : -1;
    }

    static boolean done(int progress, int steps) {
        return steps > 0 && progress >= steps;
    }

    /** ¿Empieza solo al entrar? Solo la primera vez que alguien entra al servidor. */
    static boolean autoStart(boolean hasRow, boolean playedBefore, boolean enabled) {
        return enabled && !hasRow && !playedBefore;
    }
}
