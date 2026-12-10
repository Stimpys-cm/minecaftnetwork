package com.minecaftnetwork.survival;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;

import java.util.Locale;

/**
 * Botanic Spawn: los servicios del Survival (tienda, herramientas, mejoras, accesorios, banco, subastas, cajas,
 * premio diario, mazmorras) solo se usan en el pueblo del spawn, donde están los aldeanos que los atienden.
 * Así el spawn sigue siendo el centro del servidor.
 *
 * <p>La lista está en config (solo-spawn.comandos). Cada entrada es un comando ("tienda") o un comando con su
 * primera palabra ("mazmorra entrar"); los alias cuentan igual. El staff (networksurvival.admin) no tiene límite.
 * Los comandos que lanzan los aldeanos no pasan por aquí, y además están en el pueblo.
 */
final class SpawnRules implements Listener {

    private final NetworkSurvival plugin;

    SpawnRules(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    /** ¿Ese comando está prohibido para el jugador donde está ahora? Si lo está, se le avisa. */
    boolean deny(Player p, String line) {
        if (!plugin.getConfig().getBoolean("solo-spawn.activo", true) || p.hasPermission(Commands.ADMIN)) {
            return false;
        }
        String[] parts = line.trim().replaceFirst("^/", "").toLowerCase(Locale.ROOT).split("\\s+");
        if (parts.length == 0 || parts[0].isEmpty()) {
            return false;
        }
        String label = parts[0].contains(":") ? parts[0].substring(parts[0].indexOf(':') + 1) : parts[0];
        String name = canonical(label);
        String sub = parts.length > 1 ? parts[1] : "";
        boolean listed = false;
        for (String entry : plugin.getConfig().getStringList("solo-spawn.comandos")) {
            String[] e = entry.trim().toLowerCase(Locale.ROOT).split("\\s+");
            if (e.length == 0 || !(e[0].equals(name) || e[0].equals(label))) {
                continue;
            }
            if (e.length == 1 || e[1].equals(sub)) {
                listed = true;
                break;
            }
        }
        if (!listed) {
            return false;
        }
        Village.Placed v = plugin.placedVillage();
        if (v == null || v.contains(p.getLocation())) {
            return false;   // sin pueblo construido no hay spawn al que mandar a nadie
        }
        plugin.send(p, "spawn-only");
        return true;
    }

    /** Nombre real del comando de este plugin para un alias (/shop → tienda). Si no es nuestro, el mismo texto. */
    private String canonical(String label) {
        Command c = Bukkit.getCommandMap().getCommand(label);
        if (c instanceof PluginCommand pc && pc.getPlugin() == plugin) {
            return pc.getName().toLowerCase(Locale.ROOT);
        }
        return label;
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.LOW)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        if (deny(e.getPlayer(), e.getMessage())) {
            e.setCancelled(true);
        }
    }
}
