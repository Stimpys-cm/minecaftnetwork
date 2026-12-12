package com.minecaftnetwork.lobby;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * PvP opcional del lobby: mantener la espada en la mano unos segundos activa el PvP con armadura.
 * Solo se pueden pegar quienes lo tienen activo. Al "morir" vuelves al spawn sin perder nada.
 */
public final class Pvp implements Listener {

    private final NetworkLobby plugin;
    private final Set<UUID> active = ConcurrentHashMap.newKeySet();
    private final Map<UUID, BukkitTask> pending = new HashMap<>();

    public Pvp(NetworkLobby plugin) {
        this.plugin = plugin;
    }

    public boolean enabled() {
        return plugin.getConfig().getBoolean("pvp.enabled", true);
    }

    public int slot() {
        return Math.max(0, Math.min(8, plugin.getConfig().getInt("pvp.slot", 5)));
    }

    private int holdSeconds() {
        return Math.max(1, Math.min(10, plugin.getConfig().getInt("pvp.hold-seconds", 3)));
    }

    public boolean inPvp(Player p) {
        return active.contains(p.getUniqueId());
    }

    private boolean holdingSword(Player p) {
        return Hotbar.PVP.equals(plugin.hotbar().idOf(p.getInventory().getItemInMainHand()));
    }

    private void cancelPending(Player p) {
        BukkitTask t = pending.remove(p.getUniqueId());
        if (t != null) {
            t.cancel();
        }
    }

    @EventHandler
    public void onHeld(PlayerItemHeldEvent e) {
        if (AuthGate.locked(e.getPlayer())) {
            return;
        }
        Player p = e.getPlayer();
        if (!enabled() || !p.getWorld().equals(plugin.world())) {
            return;
        }
        ItemStack next = p.getInventory().getItem(e.getNewSlot());
        boolean sword = Hotbar.PVP.equals(plugin.hotbar().idOf(next));
        cancelPending(p);
        if (inPvp(p) && !sword) {
            countdown(p, false);
        } else if (!inPvp(p) && sword) {
            countdown(p, true);
        }
    }

    /** Cuenta atrás para entrar (si sigue con la espada) o salir (si sigue sin ella). */
    private void countdown(Player p, boolean entering) {
        int[] left = {holdSeconds()};
        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!p.isOnline() || holdingSword(p) != entering) {
                cancelPending(p);
                return;
            }
            if (left[0] <= 0) {
                cancelPending(p);
                if (entering) {
                    enter(p);
                } else {
                    leave(p, true);
                }
                return;
            }
            p.sendActionBar(Msg.get(entering ? "pvp-entering" : "pvp-leaving", "seconds", String.valueOf(left[0])));
            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.6f, entering ? 1.6f : 0.8f);
            left[0]--;
        }, 0L, 20L);
        pending.put(p.getUniqueId(), task);
    }

    private ItemStack armor(Material m) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.setUnbreakable(true);
        meta.addItemFlags(ItemFlag.HIDE_UNBREAKABLE);
        it.setItemMeta(meta);
        return it;
    }

    public void enter(Player p) {
        if (plugin.parkour().isRunning(p) || plugin.isBuilder(p) || p.getGameMode() == GameMode.SPECTATOR) {
            return;
        }
        if (plugin.isFlying(p)) {
            plugin.toggleFly(p);
        }
        active.add(p.getUniqueId());
        p.setFlying(false);
        p.setAllowFlight(false);
        var inv = p.getInventory();
        inv.setHelmet(armor(Material.IRON_HELMET));
        inv.setChestplate(armor(Material.IRON_CHESTPLATE));
        inv.setLeggings(armor(Material.IRON_LEGGINGS));
        inv.setBoots(armor(Material.IRON_BOOTS));
        Msg.send(p, "pvp-on");
        p.playSound(p.getLocation(), Sound.ITEM_ARMOR_EQUIP_IRON, 1f, 1f);
        plugin.pets().update(p);
    }

    public void leave(Player p, boolean message) {
        cancelPending(p);
        if (!active.remove(p.getUniqueId())) {
            return;
        }
        var inv = p.getInventory();
        inv.setChestplate(null);
        inv.setLeggings(null);
        inv.setBoots(null);
        inv.setHelmet(null);
        plugin.cosmetics().applyHat(p);
        var max = p.getAttribute(Attribute.MAX_HEALTH);
        p.setHealth(max == null ? 20 : max.getValue());
        plugin.movement().prepare(p);
        if (message) {
            Msg.send(p, "pvp-off");
        }
    }

    private Player attacker(Entity damager) {
        if (damager instanceof Player p) {
            return p;
        }
        if (damager instanceof Projectile pr && pr.getShooter() instanceof Player p) {
            return p;
        }
        return null;
    }

    /** Va después de Protection (que cancela todo el daño): solo se permite entre jugadores con PvP activo. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onDamage(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof Player victim) || !victim.getWorld().equals(plugin.world())) {
            return;
        }
        Player attacker = attacker(e.getDamager());
        if (attacker == null || attacker.equals(victim) || !inPvp(victim) || !inPvp(attacker)) {
            return;
        }
        e.setCancelled(false);
        if (victim.getHealth() - e.getFinalDamage() <= 0.0) {
            e.setCancelled(true);
            kill(attacker, victim);
        }
    }

    private void kill(Player killer, Player victim) {
        PlayerPrefs.Prefs k = plugin.prefs().get(killer.getUniqueId());
        PlayerPrefs.Prefs v = plugin.prefs().get(victim.getUniqueId());
        k.pvpKills++;
        k.name = killer.getName();
        v.pvpDeaths++;
        v.name = victim.getName();
        plugin.prefs().changed();
        victim.getWorld().spawnParticle(Particle.CLOUD, victim.getLocation().add(0, 1, 0), 20, 0.3, 0.5, 0.3, 0.05);
        leave(victim, false);
        plugin.toSpawn(victim);
        victim.getInventory().setHeldItemSlot(0);
        var max = killer.getAttribute(Attribute.MAX_HEALTH);
        killer.setHealth(Math.min(max == null ? 20 : max.getValue(), killer.getHealth() + 6));
        Msg.send(victim, "pvp-died", "killer", killer.getName());
        Msg.send(killer, "pvp-killed", "victim", victim.getName(), "kills", String.valueOf(k.pvpKills));
        killer.playSound(killer.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.6f, 1.6f);
        plugin.missions().progress(killer, "pvp", 1);
        plugin.achievements().check(killer);
        for (Player near : killer.getWorld().getPlayers()) {
            if (inPvp(near) && !near.equals(killer)) {
                Msg.send(near, "pvp-broadcast", "killer", killer.getName(), "victim", victim.getName());
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        cancelPending(e.getPlayer());
        active.remove(e.getPlayer().getUniqueId());
    }

    public void shutdown() {
        for (UUID id : Set.copyOf(active)) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                leave(p, false);
            }
        }
        pending.values().forEach(BukkitTask::cancel);
        pending.clear();
    }
}
