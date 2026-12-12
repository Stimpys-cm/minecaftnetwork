package com.minecaftnetwork.survival;

import java.util.Collection;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/** ¿Este comando sirve para escapar? (T1.8). Sin Bukkit: "/Essentials:HOME casa" → "home". */
final class CombatFilter {

    private final Set<String> blocked;

    CombatFilter(Collection<String> commands) {
        this.blocked = commands.stream().map(CombatFilter::root).filter(s -> !s.isEmpty()).collect(Collectors.toUnmodifiableSet());
    }

    /** Nombre del comando sin "/", sin el prefijo "plugin:" y en minúsculas. */
    static String root(String line) {
        if (line == null) {
            return "";
        }
        String s = line.trim();
        while (s.startsWith("/")) {
            s = s.substring(1);
        }
        int space = s.indexOf(' ');
        String first = (space < 0 ? s : s.substring(0, space)).toLowerCase(Locale.ROOT);
        return first.substring(first.indexOf(':') + 1);
    }

    boolean blocked(String line) {
        return blocked.contains(root(line));
    }
}
