package com.minecaftnetwork.survival;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** Reglas del árbol de talentos (T2.3), sin Bukkit: una elección (A o B) cada 5 niveles de una habilidad. */
final class TalentRules {

    static final int STEP = 5;

    private TalentRules() {}

    /** Los niveles con elección: 5, 10, ..., máximo. */
    static boolean isTierLevel(int level, int max) {
        return level >= STEP && level <= max && level % STEP == 0;
    }

    /** ¿Puede elegir en este escalón? Hace falta el nivel, que el escalón tenga talentos y no haber elegido ya. */
    static boolean canChoose(int skillLevel, int tierLevel, Collection<Integer> configuredTiers, Map<Integer, Character> chosen) {
        return isTierLevel(tierLevel, Integer.MAX_VALUE) && skillLevel >= tierLevel
                && configuredTiers.contains(tierLevel) && !chosen.containsKey(tierLevel);
    }

    /** Escalones que ya puede elegir y aún no eligió, de menor a mayor. */
    static List<Integer> pending(int skillLevel, Collection<Integer> configuredTiers, Map<Integer, Character> chosen) {
        List<Integer> out = new ArrayList<>();
        for (int t : new TreeSet<>(configuredTiers)) {
            if (canChoose(skillLevel, t, configuredTiers, chosen)) {
                out.add(t);
            }
        }
        return out;
    }

    /** ¿La opción existe? 'A' o 'B' (algunos escalones, como la cumbre, tienen solo 'A'). */
    static boolean validChoice(char choice, boolean hasB) {
        return choice == 'A' || (choice == 'B' && hasB);
    }

    /** Costo de reiniciar: gratis una vez por temporada (si hay temporada), si no, el costo en centavos. */
    static long resetCost(String season, String lastFreeSeason, long costCents) {
        boolean free = season != null && !season.isBlank() && !season.equals(lastFreeSeason);
        return free ? 0 : costCents;
    }
}
