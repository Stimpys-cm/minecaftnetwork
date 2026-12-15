package com.minecaftnetwork.survival;

import java.util.Map;

/** T5.4: reglas puras de las naciones nuevas (tributo, requisitos y Maravillas). Dinero en centavos. */
final class NationRules {

    private NationRules() {}

    /** Tributo semanal de una ciudad miembro: un % de su mantenimiento; una parte se destruye y el resto va a la nación. */
    record Tribute(long total, long kept, long destroyed) {}

    static Tribute tribute(long upkeep, double rate, double destroyedShare) {
        long total = Math.round(Math.max(0, upkeep) * Math.max(0, rate));
        long destroyed = Math.round(total * Math.max(0, Math.min(1, destroyedShare)));
        return new Tribute(total, total - destroyed, destroyed);
    }

    /** El tributo siempre dentro del rango permitido. */
    static double clampRate(double rate, double min, double max) {
        return Math.max(min, Math.min(max, rate));
    }

    /** Motivo por el que no se puede fundar (null = se puede). */
    static String cannotFound(int capitalLevel, int minLevel, long treasury, long cost, int stars, int needStars, boolean alreadyInNation) {
        if (alreadyInNation) {
            return "ya-en-nacion";
        }
        if (capitalLevel < minLevel) {
            return "nivel";
        }
        if (treasury < cost) {
            return "tesoreria";
        }
        if (stars < needStars) {
            return "estrellas";
        }
        return null;
    }

    /** La nación funciona (tributo y Maravillas) cuando tiene el mínimo de ciudades. */
    static boolean active(int cities, int minimum) {
        return cities >= Math.max(1, minimum);
    }

    /** ¿Puede entrar esta ciudad? (nivel mínimo y no estar en otra nación) */
    static boolean canJoin(int cityLevel, int minLevel, boolean inNation) {
        return !inNation && cityLevel >= minLevel;
    }

    /** ¿Está terminada la Maravilla? (todo requisito cubierto) */
    static boolean complete(Map<String, Long> required, Map<String, Long> donated) {
        if (required.isEmpty()) {
            return false;
        }
        for (Map.Entry<String, Long> e : required.entrySet()) {
            if (donated.getOrDefault(e.getKey(), 0L) < e.getValue()) {
                return false;
            }
        }
        return true;
    }
}
