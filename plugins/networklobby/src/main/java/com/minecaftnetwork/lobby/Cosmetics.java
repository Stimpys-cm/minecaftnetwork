package com.minecaftnetwork.lobby;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Estelas de partículas del lobby. Cada una se desbloquea con networklobby.cosmetic.<id>
 * (los rangos la dan en ranks.txt). Solo se ven mientras el jugador camina, salta o vuela.
 */
public final class Cosmetics {

    /** Una estela: partícula, cantidad por tick, dispersión y el rango que la desbloquea (solo para mostrarlo). */
    public record Trail(String id, String name, Material icon, Particle particle, int count, double spread,
                        double speed, String rank) {
        public String permission() {
            return "networklobby.cosmetic." + id;
        }
    }

    public static final Map<String, Trail> TRAILS = new LinkedHashMap<>();

    static {
        add(new Trail("corazones", "<color:#FF6B8B>Corazones", Material.RED_DYE, Particle.HEART, 1, 0.3, 0, "VIP"));
        add(new Trail("notas", "<color:#7EB8D4>Notas musicales", Material.NOTE_BLOCK, Particle.NOTE, 1, 0.4, 1, "VIP"));
        add(new Trail("felicidad", "<color:#4A8B5C>Felicidad", Material.EMERALD, Particle.HAPPY_VILLAGER, 3, 0.3, 0, "MVP"));
        add(new Trail("nubes", "<color:#F5F0E6>Nubes", Material.WHITE_WOOL, Particle.CLOUD, 2, 0.15, 0.01, "MVP"));
        add(new Trail("llamas", "<color:#F4A030>Llamas", Material.BLAZE_POWDER, Particle.FLAME, 3, 0.15, 0.01, "MVP"));
        add(new Trail("cerezo", "<color:#F4B6C8>Pétalos de cerezo", Material.CHERRY_LEAVES, Particle.CHERRY_LEAVES, 3, 0.4, 0, "MVP+"));
        add(new Trail("magia", "<color:#7B5EA7>Magia", Material.AMETHYST_SHARD, Particle.WITCH, 4, 0.3, 0, "MVP+"));
        add(new Trail("estrellas", "<color:#F5F0E6>Estrellas", Material.END_ROD, Particle.END_ROD, 2, 0.2, 0.01, "MVP+"));
        add(new Trail("nieve", "<color:#BFE6FF>Copos de nieve", Material.SNOWBALL, Particle.SNOWFLAKE, 3, 0.3, 0.01, "MVP+"));
        add(new Trail("almas", "<color:#5FD7E0>Fuego de almas", Material.SOUL_LANTERN, Particle.SOUL_FIRE_FLAME, 3, 0.15, 0.01, "MVP+"));
    }

    private static void add(Trail t) {
        TRAILS.put(t.id(), t);
    }

    private final NetworkLobby plugin;
    private final Map<UUID, Location> lastPos = new HashMap<>();

    public Cosmetics(NetworkLobby plugin) {
        this.plugin = plugin;
    }

    public static List<Trail> all() {
        return List.copyOf(TRAILS.values());
    }

    public boolean unlocked(Player p, Trail t) {
        return p.hasPermission(t.permission()) || p.hasPermission("networklobby.cosmetic.*");
    }

    /** La estela activa del jugador, si todavía la tiene desbloqueada. */
    public Trail active(Player p) {
        String id = plugin.prefs().get(p.getUniqueId()).trail;
        Trail t = id == null || id.isEmpty() ? null : TRAILS.get(id);
        return t != null && unlocked(p, t) ? t : null;
    }

    public void select(Player p, Trail t) {
        plugin.prefs().get(p.getUniqueId()).trail = t == null ? "" : t.id();
        plugin.prefs().changed();
    }

    /** Cada 3 ticks: partículas detrás de quien se movió. No se ven si el jugador está oculto o en el parkour. */
    public void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!p.getWorld().equals(plugin.world())) {
                continue;
            }
            Location now = p.getLocation();
            Location before = lastPos.put(p.getUniqueId(), now);
            Trail t = active(p);
            if (t == null || before == null || !before.getWorld().equals(now.getWorld())
                    || before.distanceSquared(now) < 0.0025 || plugin.parkour().isRunning(p)
                    || p.isInvisible() || p.getGameMode() == org.bukkit.GameMode.SPECTATOR) {
                continue;
            }
            Location at = now.clone().add(0, 0.15, 0);
            for (Player viewer : p.getWorld().getPlayers()) {
                if (viewer.equals(p) || viewer.canSee(p)) {
                    viewer.spawnParticle(t.particle(), at, t.count(), t.spread(), 0.1, t.spread(), t.speed());
                }
            }
        }
    }

    public void forget(UUID id) {
        lastPos.remove(id);
    }
}
