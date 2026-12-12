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
        if (!spawnOnly(line)) {
            return false;
        }
        Village.Placed v = plugin.placedVillage();
        if (v == null || v.contains(p.getLocation())) {
            return false;   // sin pueblo construido no hay spawn al que mandar a nadie
        }
        plugin.send(p, "spawn-only");
        return true;
    }

    /** ¿Ese comando está en solo-spawn.comandos? (para avisarlo en los menús) */
    boolean spawnOnly(String line) {
        String[] parts = line.trim().replaceFirst("^/", "").toLowerCase(Locale.ROOT).split("\\s+");
        if (parts.length == 0 || parts[0].isEmpty()) {
            return false;
        }
        String label = parts[0].substring(parts[0].indexOf(':') + 1);   // networksurvival:tienda → tienda
        String name = canonical(label);
        String sub = parts.length > 1 ? parts[1] : "";
        for (String entry : plugin.getConfig().getStringList("solo-spawn.comandos")) {
            String[] e = entry.trim().toLowerCase(Locale.ROOT).split("\\s+");
            if (e.length > 0 && (e[0].equals(name) || e[0].equals(label)) && (e.length == 1 || e[1].equals(sub))) {
                return true;
            }
        }
        return false;
    }

    /** Nombre real del comando de este plugin para un alias (/shop → tienda). Si no es nuestro, el mismo texto. */
    private String canonical(String label) {
        Command c = Bukkit.getCommandMap().getCommand(label);
        if (c instanceof PluginCommand pc && pc.getPlugin() == plugin) {
            return pc.getName().toLowerCase(Locale.ROOT);
        }
        return label;
    }

    // ------------------------------------------------------------------ aviso al entrar y salir del pueblo

    /** Quién está dentro del pueblo ahora (para avisar solo al cruzar el borde). */
    private final java.util.Set<java.util.UUID> inside = new java.util.HashSet<>();

    private void check(Player p, org.bukkit.Location to, boolean announce) {
        Village.Placed v = plugin.placedVillage();
        boolean in = v != null && v.contains(to);
        boolean was = inside.contains(p.getUniqueId());
        if (in == was) {
            return;
        }
        if (in) {
            inside.add(p.getUniqueId());
        } else {
            inside.remove(p.getUniqueId());
        }
        if (!announce || !plugin.getConfig().getBoolean("aviso-pueblo.activo", true)) {
            return;
        }
        String k = in ? "entrar" : "salir";
        net.kyori.adventure.title.Title t = net.kyori.adventure.title.Title.title(
                Botanic.MM.deserialize(plugin.getConfig().getString("aviso-pueblo." + k + ".titulo", "")),
                Botanic.MM.deserialize(plugin.getConfig().getString("aviso-pueblo." + k + ".subtitulo", "")),
                net.kyori.adventure.title.Title.Times.times(java.time.Duration.ofMillis(300),
                        java.time.Duration.ofMillis(2000), java.time.Duration.ofMillis(600)));
        p.showTitle(t);
        p.playSound(p.getLocation(), in ? org.bukkit.Sound.BLOCK_NOTE_BLOCK_CHIME : org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.6f, in ? 1.4f : 0.8f);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR)
    public void onMove(org.bukkit.event.player.PlayerMoveEvent e) {
        if (e.hasChangedBlock()) {
            check(e.getPlayer(), e.getTo(), true);
        }
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR)
    public void onTeleport(org.bukkit.event.player.PlayerTeleportEvent e) {
        check(e.getPlayer(), e.getTo(), true);
    }

    @EventHandler
    public void onRespawn(org.bukkit.event.player.PlayerRespawnEvent e) {
        check(e.getPlayer(), e.getRespawnLocation(), false);   // reaparecer en el spawn no necesita aviso
    }

    @EventHandler
    public void onJoin(org.bukkit.event.player.PlayerJoinEvent e) {
        check(e.getPlayer(), e.getPlayer().getLocation(), false);   // al entrar ya hay mensaje de bienvenida
    }

    @EventHandler
    public void onQuit(org.bukkit.event.player.PlayerQuitEvent e) {
        inside.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.LOW)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        if (deny(e.getPlayer(), e.getMessage())) {
            e.setCancelled(true);
        }
    }
}
