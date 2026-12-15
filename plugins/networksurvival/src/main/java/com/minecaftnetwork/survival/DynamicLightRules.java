package com.minecaftnetwork.survival;

import java.util.Locale;
import java.util.Map;

/**
 * Luz dinámica: cuánta luz da lo que un jugador lleva en las manos. Clase pura (sin Bukkit) para probarla sola.
 * Los nombres son los de Minecraft en minúsculas (torch, lantern...). Nivel de 0 a 15; 0 = no ilumina.
 */
final class DynamicLightRules {

    private final Map<String, Integer> levels;

    DynamicLightRules(Map<String, Integer> levels) {
        this.levels = levels;
    }

    int level(String item) {
        if (item == null) {
            return 0;
        }
        Integer l = levels.get(item.toLowerCase(Locale.ROOT));
        return l == null ? 0 : Math.max(0, Math.min(15, l));
    }

    /** La mano que más ilumina manda. */
    int level(String mainHand, String offHand) {
        return Math.max(level(mainHand), level(offHand));
    }

    /** Solo se pone la luz falsa en aire: nunca tapa un bloque de verdad (ni agua). */
    static boolean canHoldLight(String block) {
        return "air".equalsIgnoreCase(block) || "cave_air".equalsIgnoreCase(block) || "light".equalsIgnoreCase(block);
    }
}
