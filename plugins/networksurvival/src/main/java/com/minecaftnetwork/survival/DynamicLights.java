package com.minecaftnetwork.survival;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Levelled;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;

/**
 * Luz dinámica (Moises: "que las antorchas iluminen"). Quien lleva una antorcha, linterna, piedra luminosa... en la
 * mano ilumina a su alrededor. Cada pocos ticks se manda a los jugadores cercanos un bloque de luz invisible (LIGHT)
 * en la cabeza de quien la lleva; el mundo no cambia (solo lo ve el cliente) y al moverse o guardarla se devuelve el
 * bloque real. Solo en aire; nunca tapa bloques ni agua. Config: luz-dinamica.
 */
final class DynamicLights implements Listener, Module {

    private record Spot(Location loc, int level) {}

    private final NetworkSurvival plugin;
    private final Map<UUID, Spot> spots = new HashMap<>();
    private DynamicLightRules rules = new DynamicLightRules(Map.of());
    private BukkitTask task;
    private int viewDistance = 48;

    DynamicLights(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "luz";
    }

    @Override
    public void enable() {
        reload();
    }

    @Override
    public void disable() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        for (UUID id : spots.keySet().toArray(UUID[]::new)) {
            clear(id);
        }
    }

    @Override
    public void reload() {
        disable();
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("luz-dinamica");
        if (c == null || !c.getBoolean("activo", true)) {
            return;
        }
        Map<String, Integer> levels = new HashMap<>();
        ConfigurationSection items = c.getConfigurationSection("objetos");
        if (items != null) {
            for (String k : items.getKeys(false)) {
                levels.put(k.toLowerCase(Locale.ROOT), items.getInt(k));
            }
        }
        rules = new DynamicLightRules(levels);
        viewDistance = Math.max(16, c.getInt("distancia", 48));
        long every = Math.max(1, c.getLong("cada-ticks", 3));
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, every, every);
    }

    private void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            int level = p.getGameMode() == GameMode.SPECTATOR || p.isInvisible() ? 0
                    : rules.level(p.getInventory().getItemInMainHand().getType().name(),
                    p.getInventory().getItemInOffHand().getType().name());
            Spot old = spots.get(p.getUniqueId());
            if (level <= 0) {
                if (old != null) {
                    clear(p.getUniqueId());
                }
                continue;
            }
            Block head = p.getEyeLocation().getBlock();
            if (!DynamicLightRules.canHoldLight(head.getType().name())) {
                head = p.getLocation().getBlock();   // en un túnel bajo o con la cabeza en un bloque: a los pies
                if (!DynamicLightRules.canHoldLight(head.getType().name())) {
                    if (old != null) {
                        clear(p.getUniqueId());
                    }
                    continue;
                }
            }
            Location loc = head.getLocation();
            if (old != null && old.level() == level && old.loc().equals(loc)) {
                continue;
            }
            if (old != null) {
                restore(old.loc());
            }
            BlockData light = Material.LIGHT.createBlockData();
            ((Levelled) light).setLevel(level);
            send(loc, light);
            spots.put(p.getUniqueId(), new Spot(loc, level));
        }
    }

    private void clear(UUID id) {
        Spot s = spots.remove(id);
        if (s != null) {
            restore(s.loc());
        }
    }

    private void restore(Location loc) {
        if (loc.getWorld() != null && loc.isWorldLoaded()) {
            send(loc, loc.getBlock().getBlockData());
        }
    }

    private void send(Location loc, BlockData data) {
        double max = (double) viewDistance * viewDistance;
        for (Player viewer : loc.getWorld().getPlayers()) {
            if (viewer.getLocation().distanceSquared(loc) <= max) {
                viewer.sendBlockChange(loc, data);
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        clear(e.getPlayer().getUniqueId());
    }
}
