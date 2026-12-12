package com.minecaftnetwork.survival;

import java.util.Map;

/**
 * T3.6: prestigio semanal de una ciudad. Puntos por ciudadano activo (con las horas mínimas en la semana), por parcela
 * ocupada, por pagar el mantenimiento a tiempo, por el Monumento y por lo que llegue de otros sistemas (encargos,
 * KOTH, eventos, objetivos comunitarios). Sin Bukkit: se prueba solo.
 */
final class PrestigeRules {

    record Week(int activeCitizens, int occupiedPlots, boolean paidOnTime, boolean monument, int errands, int koth, int events,
                int contributions) {}

    private PrestigeRules() {}

    /** Puntos de la semana con los valores de config (claves como en ciudades.prestigio.semanal). */
    static int points(Week w, Map<String, Integer> v) {
        return w.activeCitizens() * v.getOrDefault("ciudadano-activo", 10)
                + w.occupiedPlots() * v.getOrDefault("parcela-ocupada", 5)
                + (w.paidOnTime() ? v.getOrDefault("mantenimiento-pagado-a-tiempo", 100) : 0)
                + (w.monument() ? v.getOrDefault("monumento", 50) : 0)
                + w.errands() * v.getOrDefault("encargo-municipal-completado", 15)
                + w.koth() * v.getOrDefault("koth-capturado", 50)
                + w.events() * v.getOrDefault("evento-organizado", 30)
                + w.contributions() * v.getOrDefault("objetivo-comunitario-contribucion", 20);
    }

    /** ¿Cuenta como ciudadano activo? (minutos en la semana ≥ horas mínimas) */
    static boolean active(int minutes, double minHours) {
        return minutes >= Math.round(minHours * 60);
    }
}
