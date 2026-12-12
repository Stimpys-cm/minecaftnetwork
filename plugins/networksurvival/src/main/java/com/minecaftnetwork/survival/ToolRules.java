package com.minecaftnetwork.survival;

import java.util.Collection;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Reglas de las herramientas Botanic (T2.5), sin Bukkit: costo de reparar y bloques que el área nunca rompe. */
final class ToolRules {

    private ToolRules() {}

    /**
     * Costo de reparar en dólares: base del nivel + {@code per1000} por cada 1000 puntos de desgaste (proporcional),
     * con tope. Sin desgaste no cuesta nada (no hay nada que reparar).
     */
    static double repairCost(int tier, int damage, Map<Integer, Double> baseByTier, double per1000, double max) {
        if (damage <= 0) {
            return 0;
        }
        double base = baseByTier.getOrDefault(Math.max(1, Math.min(3, tier)), 0.0);
        double cost = base + per1000 * damage / 1000.0;
        return Math.min(max, Math.round(cost * 100) / 100.0);
    }

    static Set<String> blacklist(Collection<String> names) {
        return names.stream().map(n -> n.trim().toUpperCase(Locale.ROOT)).filter(n -> !n.isEmpty()).collect(Collectors.toUnmodifiableSet());
    }

    /** ¿El área puede romper este bloque? (nombre del Material). Lo que está en la lista negra, nunca. */
    static boolean areaMayBreak(String material, Set<String> blacklist) {
        return material != null && !blacklist.contains(material.toUpperCase(Locale.ROOT));
    }

    /**
     * Huecos del área alrededor del bloque picado (sin el central): {columna, fila}. Columnas centradas en el ancho;
     * filas centradas si el alto es impar y, si es par, desde el bloque picado hacia arriba (2 de alto = túnel para
     * caminar). Ancho y alto de 1 a 5.
     */
    static java.util.List<int[]> areaOffsets(int width, int height) {
        int w = Math.max(1, Math.min(5, width));
        int h = Math.max(1, Math.min(5, height));
        int a0 = -(w - 1) / 2;
        int c0 = -(h - 1) / 2;
        java.util.List<int[]> out = new java.util.ArrayList<>();
        for (int a = a0; a < a0 + w; a++) {
            for (int c = c0; c < c0 + h; c++) {
                if (a != 0 || c != 0) {
                    out.add(new int[] {a, c});
                }
            }
        }
        return out;
    }
}
