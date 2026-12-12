package com.minecaftnetwork.survival;

import java.util.ArrayList;
import java.util.List;

/**
 * T5.7: arma la Gaceta Botánica (páginas del libro y texto para Discord) a partir de los datos de la semana. Una
 * sección sin datos no sale. Sin Bukkit: se prueba sola.
 */
final class GazetteRules {

    /** Máximo de líneas por página del libro (el libro muestra ~14 líneas cortas). */
    static final int LINES_PER_PAGE = 12;

    private GazetteRules() {}

    /** Una sección: título y líneas. */
    record Section(String title, List<String> lines) {}

    /** Páginas del libro: portada y luego las secciones, partidas para que quepan. */
    static List<String> pages(String week, List<Section> sections) {
        List<String> pages = new ArrayList<>();
        pages.add("<dark_green><bold>Gaceta Botánica</bold></dark_green>\n<gray>Semana " + week + "\n\n<black>Lo que pasó en Botanic esta semana.");
        for (Section s : sections) {
            if (s.lines().isEmpty()) {
                continue;
            }
            StringBuilder page = new StringBuilder("<dark_green><bold>" + s.title() + "</bold></dark_green>\n");
            int lines = 1;
            for (String l : s.lines()) {
                if (lines >= LINES_PER_PAGE) {
                    pages.add(page.toString());
                    page = new StringBuilder("<dark_green>" + s.title() + " (sigue)</dark_green>\n");
                    lines = 1;
                }
                page.append("<black>").append(l).append("\n");
                lines++;
            }
            pages.add(page.toString());
        }
        return pages;
    }

    /** Texto para Discord (markdown), recortado a max caracteres. */
    static String discord(String week, List<Section> sections, int max) {
        StringBuilder sb = new StringBuilder("**Gaceta Botánica · " + week + "**\n");
        for (Section s : sections) {
            if (s.lines().isEmpty()) {
                continue;
            }
            sb.append("\n__").append(s.title()).append("__\n");
            for (String l : s.lines()) {
                sb.append("• ").append(l).append("\n");
            }
        }
        String out = sb.toString();
        return out.length() <= max ? out : out.substring(0, Math.max(0, max - 1)) + "…";
    }

    /**
     * Índice Botánico de la semana: dinero en circulación al cierre, cambio contra el inicio (si hay foto de entonces)
     * y el factor de los premios. supply en centavos; before &lt;= 0 = sin dato; factor &lt;= 0 = sin foto (sección vacía).
     */
    static List<String> index(long supply, long before, double factor) {
        List<String> out = new ArrayList<>();
        if (factor <= 0) {
            return out;
        }
        out.add("Dinero en circulación: " + money(supply));
        if (before > 0) {
            double pct = (supply - before) * 100.0 / before;
            out.add("Cambio en la semana: " + (pct >= 0 ? "+" : "") + String.format(java.util.Locale.US, "%.1f", pct) + " %");
        }
        out.add("Premios al " + Math.round(factor * 100) + " %" + (factor < 1 ? " (frenando la inflación)" : factor > 1 ? " (hay poco dinero)" : ""));
        return out;
    }

    private static String money(long cents) {
        return "$" + String.format(java.util.Locale.US, "%,d", Math.round(cents / 100.0));
    }
}
