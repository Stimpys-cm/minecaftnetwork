package com.minecaftnetwork.survival;

import java.util.List;
import java.util.Map;

/**
 * T5.2: reglas puras de los gremios de oficio. El gremio sale de la vocación; cada acción de la habilidad del gremio
 * (un mineral, un tronco, una cosecha, un pez, un monstruo o un bloque de excavación) suma 1 al Encargo semanal.
 */
final class GuildRules {

    static final List<String> GUILDS = List.of("mineros", "lenadores", "granjeros", "pescadores", "aventureros");

    private GuildRules() {}

    /** Gremio de una vocación (null: sin gremio, como el artesano o sin vocación). */
    static String guildOf(String vocation) {
        return switch (vocation == null ? "" : vocation) {
            case "minero" -> "mineros";
            case "lenador" -> "lenadores";
            case "granjero" -> "granjeros";
            case "pescador" -> "pescadores";
            case "cazador", "explorador" -> "aventureros";
            default -> null;
        };
    }

    /** ¿Esta habilidad cuenta para el Encargo de ese gremio? */
    static boolean counts(String guild, String skill) {
        return switch (guild == null ? "" : guild) {
            case "mineros" -> skill.equals("mineria");
            case "lenadores" -> skill.equals("tala");
            case "granjeros" -> skill.equals("agricultura");
            case "pescadores" -> skill.equals("pesca");
            case "aventureros" -> skill.equals("combate") || skill.equals("excavacion");
            default -> false;
        };
    }

    /** ¿Le toca premio? Solo si el Encargo se cumplió y aportó al menos el mínimo. */
    static boolean rewarded(boolean completed, long contributed, long minimum) {
        return completed && contributed >= Math.max(1, minimum);
    }

    /** Resultado del mes de un gremio: Encargos cumplidos y avance sumado (0..1 por semana). */
    record Month(int completed, double progress) {}

    /** Gremio con mejor mes: más Encargos cumplidos; a igual número, más avance. null si nadie hizo nada. */
    static String best(Map<String, Month> months) {
        String best = null;
        Month top = null;
        for (String g : GUILDS) {
            Month m = months.get(g);
            if (m == null || (m.completed() == 0 && m.progress() <= 0)) {
                continue;
            }
            if (top == null || m.completed() > top.completed() || (m.completed() == top.completed() && m.progress() > top.progress())) {
                best = g;
                top = m;
            }
        }
        return best;
    }
}
