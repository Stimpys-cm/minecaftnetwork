package com.minecaftnetwork.lobby;

import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerToggleFlightEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Doble salto, launch pads y rescate del vacío. */
public final class Movement implements Listener {

    private final NetworkLobby plugin;
    private final Map<UUID, Long> lastJump = new HashMap<>();

    public Movement(NetworkLobby plugin) {
        this.plugin = plugin;
    }

    private boolean doubleJumpAllowed(Player p) {
        GameMode gm = p.getGameMode();
        return plugin.getConfig().getBoolean("double-jump.enabled", true)
                && (gm == GameMode.ADVENTURE || gm == GameMode.SURVIVAL)
                && !plugin.isBuilder(p) && !plugin.isFlying(p) && !plugin.parkour().isRunning(p)
                && !plugin.pvp().inPvp(p)
                && plugin.prefs().get(p.getUniqueId()).doubleJump
                && !p.hasPermission("networklobby.fly.keep");
    }

    /** Velocidad del lobby: se quita en el parkour, en modo construcción o si el jugador la apaga. */
    public void applySpeed(Player p) {
        boolean want = plugin.getConfig().getBoolean("speed.enabled", true)
                && plugin.prefs().get(p.getUniqueId()).speed
                && !plugin.parkour().isRunning(p) && !plugin.isBuilder(p);
        PotionEffect current = p.getPotionEffect(PotionEffectType.SPEED);
        int amplifier = Math.max(0, plugin.getConfig().getInt("speed.amplifier", 0));
        if (want) {
            if (current == null || current.getAmplifier() != amplifier) {
                p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, PotionEffect.INFINITE_DURATION, amplifier,
                        false, false, false));
            }
        } else if (current != null) {
            p.removePotionEffect(PotionEffectType.SPEED);
        }
    }

    public void prepare(Player p) {
        applySpeed(p);
        if (plugin.isFlying(p) && !plugin.parkour().isRunning(p)) {
            p.setAllowFlight(true);
            return;
        }
        if (doubleJumpAllowed(p)) {
            p.setFlying(false);
            p.setAllowFlight(true);
        }
    }

    @EventHandler
    public void onToggleFlight(PlayerToggleFlightEvent e) {
        if (AuthGate.locked(e.getPlayer())) {
            return;
        }
        Player p = e.getPlayer();
        if (!doubleJumpAllowed(p)) {
            if (plugin.parkour().isRunning(p) && e.isFlying()) {
                e.setCancelled(true);
                p.setAllowFlight(false);
            }
            return;
        }
        e.setCancelled(true);
        p.setFlying(false);
        p.setAllowFlight(false);
        long now = System.currentTimeMillis();
        long cd = plugin.getConfig().getLong("double-jump.cooldown-ms", 900);
        Long last = lastJump.get(p.getUniqueId());
        if (last != null && now - last < cd) {
            return;
        }
        lastJump.put(p.getUniqueId(), now);
        double power = plugin.getConfig().getDouble("double-jump.power", 1.0);
        double height = plugin.getConfig().getDouble("double-jump.height", 0.85);
        Vector v = p.getLocation().getDirection().setY(0).normalize().multiply(power).setY(height);
        p.setVelocity(v);
        p.playSound(p.getLocation(), Sound.ENTITY_BAT_TAKEOFF, 0.5f, 1.4f);
        p.getWorld().spawnParticle(Particle.CLOUD, p.getLocation(), 12, 0.3, 0.05, 0.3, 0.02);
        plugin.missions().progress(p, "jump", 1);
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (AuthGate.locked(e.getPlayer())) {
            return;
        }
        Player p = e.getPlayer();
        if (e.getTo().getY() < plugin.getConfig().getInt("void-y", 40)) {
            plugin.rescue(p);
            return;
        }
        if (e.getFrom().getBlockY() == e.getTo().getBlockY() && e.getFrom().getBlockX() == e.getTo().getBlockX()
                && e.getFrom().getBlockZ() == e.getTo().getBlockZ()) {
            return;
        }
        if (!p.getAllowFlight() && doubleJumpAllowed(p)
                && p.getLocation().subtract(0, 0.2, 0).getBlock().getType().isSolid()) {
            p.setAllowFlight(true);
        }
    }

    @EventHandler
    public void onPad(PlayerInteractEvent e) {
        if (AuthGate.locked(e.getPlayer())) {
            return;
        }
        if (e.getAction() != Action.PHYSICAL || e.getClickedBlock() == null) {
            return;
        }
        Material pad = Material.matchMaterial(plugin.getConfig().getString("launch-pad.block", "LIGHT_WEIGHTED_PRESSURE_PLATE"));
        if (e.getClickedBlock().getType() != pad || plugin.parkour().isRunning(e.getPlayer())) {
            return;
        }
        e.setCancelled(true);
        Player p = e.getPlayer();
        double power = plugin.getConfig().getDouble("launch-pad.power", 2.4);
        double height = plugin.getConfig().getDouble("launch-pad.height", 1.0);
        p.setVelocity(p.getLocation().getDirection().setY(0).normalize().multiply(power).setY(height));
        p.playSound(p.getLocation(), Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 0.8f, 1.0f);
        p.getWorld().spawnParticle(Particle.FIREWORK, p.getLocation(), 20, 0.3, 0.1, 0.3, 0.05);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        lastJump.remove(e.getPlayer().getUniqueId());
    }
}
