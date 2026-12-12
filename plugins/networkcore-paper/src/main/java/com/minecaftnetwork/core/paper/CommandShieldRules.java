package com.minecaftnetwork.core.paper;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Escudo de comandos informativos: decide qué comandos (/?, /help, /plugins, /version...) se ocultan a los jugadores.
 * Clase pura, sin Bukkit, para poder probarla sola.
 */
public final class CommandShieldRules {

    /** Lista de fábrica (la misma que trae config.yml). */
    public static final List<String> DEFAULT_HIDDEN = List.of("?", "help", "plugins", "pl", "version", "ver", "about",
            "icanhasbukkit", "bukkit", "paper", "spigot", "reload", "rl", "ehelp", "essentials", "ess", "eessentials",
            "viaversion", "viaver",
            "lp", "luckperms", "perm", "perms", "permission", "permissions", "we", "worldedit", "papi", "placeholderapi");

    private final Set<String> hidden;

    public CommandShieldRules(List<String> hiddenCommands) {
        this.hidden = Set.copyOf(hiddenCommands.stream().map(s -> s.toLowerCase(Locale.ROOT)).toList());
    }

    /** Nombre del comando de una línea escrita ("/Help 2" -> "help"), o "" si está vacía. */
    public static String commandName(String line) {
        if (line == null) {
            return "";
        }
        String s = line.strip();
        while (s.startsWith("/")) {
            s = s.substring(1);
        }
        int space = s.indexOf(' ');
        if (space >= 0) {
            s = s.substring(0, space);
        }
        return s.toLowerCase(Locale.ROOT);
    }

    /**
     * Si un jugador sin permiso especial no debe poder usar ese comando. Los comandos con "espacio de nombres"
     * (minecraft:help, bukkit:plugins...) también se bloquean: se saltan los permisos del comando normal.
     */
    public boolean isHidden(String name) {
        if (name == null || name.isEmpty()) {
            return false;
        }
        String n = name.toLowerCase(Locale.ROOT);
        return n.indexOf(':') >= 0 || hidden.contains(n);
    }
}
