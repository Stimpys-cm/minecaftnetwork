package com.minecaftnetwork.survival;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;

/**
 * Bloqueos de escape (T1.8). Un golpe entre jugadores marca a los dos {@code combate.segundos} (15 s). Marcado, o
 * dentro de una mazmorra, no se pueden usar los comandos de {@code combate.comandos-bloqueados} (/home, /tpa, /back,
 * /pay...). Salir del juego marcado = morir (se sueltan las cosas como en una muerte normal), salvo en un duelo, que
 * ya cuenta como derrota sin perder nada. El staff con networksurvival.combate.saltar no se bloquea.
 */
final class CombatTag implements Listener {

    static final String BYPASS = "networksurvival.combate.saltar";

    private final NetworkSurvival plugin;
    private final Map<UUID, Long> until = new HashMap<>();
    private CombatFilter filter = new CombatFilter(List.of());
    private BukkitTask task;

    CombatTag(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    void load() {
        filter = new CombatFilter(plugin.getConfig().getStringList("combate.comandos-bloqueados"));
    }

    void start() {
        stop();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        until.clear();
    }

    private boolean active() {
        return plugin.getConfig().getBoolean("combate.activo", true);
    }

    long secondsLeft(UUID id) {
        Long u = until.get(id);
        return u == null ? 0 : Math.max(0, (u - System.currentTimeMillis() + 999) / 1000);
    }

    boolean tagged(UUID id) {
        return secondsLeft(id) > 0;
    }

    private void tag(Player p) {
        if (p.hasPermission(BYPASS)) {
            return;
        }
        boolean fresh = !tagged(p.getUniqueId());
        until.put(p.getUniqueId(), System.currentTimeMillis() + plugin.getConfig().getLong("combate.segundos", 15) * 1000);
        if (fresh) {
            plugin.send(p, "combat-tagged", "segundos", String.valueOf(plugin.getConfig().getLong("combate.segundos", 15)));
        }
    }

    private void tick() {
        long now = System.currentTimeMillis();
        for (Iterator<Map.Entry<UUID, Long>> it = until.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, Long> e = it.next();
            Player p = Bukkit.getPlayer(e.getKey());
            if (p == null) {
                it.remove();
            } else if (e.getValue() <= now) {
                it.remove();
                plugin.send(p, "combat-untagged");
            } else {
                p.sendActionBar(Botanic.MM.deserialize(plugin.getConfig().getString("combate.barra", "<red>⚔ En combate <dark_gray>· <white><segundos> s <dark_gray>· <gray>no te desconectes")
                        .replace("<segundos>", String.valueOf(secondsLeft(e.getKey())))));
            }
        }
    }

    private static Player attacker(EntityDamageByEntityEvent e) {
        if (e.getDamager() instanceof Player p) {
            return p;
        }
        if (e.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Player p) {
            return p;
        }
        return null;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (!active() || !(e.getEntity() instanceof Player victim)) {
            return;
        }
        Player att = attacker(e);
        if (att == null || att.equals(victim)) {
            return;
        }
        tag(victim);
        tag(att);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        Player p = e.getPlayer();
        if (!active() || p.hasPermission(BYPASS) || !filter.blocked(e.getMessage())) {
            return;
        }
        if (tagged(p.getUniqueId())) {
            e.setCancelled(true);
            plugin.send(p, "combat-blocked", "segundos", String.valueOf(secondsLeft(p.getUniqueId())));
        } else if (plugin.getConfig().getBoolean("combate.bloquear-en-mazmorras", true)
                && plugin.dungeons() != null && plugin.dungeons().isDungeonWorld(p.getWorld())) {
            e.setCancelled(true);
            plugin.send(p, "combat-blocked-instance");
        }
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        until.remove(e.getEntity().getUniqueId());
    }

    /** LOWEST: antes de que los duelos den la derrota y lo saquen de su lista. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        boolean wasTagged = tagged(p.getUniqueId());
        until.remove(p.getUniqueId());
        if (!wasTagged || !active() || !plugin.getConfig().getBoolean("combate.desconexion-muerte", true) || Bukkit.isStopping()) {
            return;
        }
        PlayerQuitEvent.QuitReason r = e.getReason();
        if (r != PlayerQuitEvent.QuitReason.DISCONNECTED && r != PlayerQuitEvent.QuitReason.TIMED_OUT) {
            return;   // expulsado por el staff o por un error del servidor: no se castiga
        }
        if (plugin.duels() != null && plugin.duels().inDuel(p.getUniqueId())) {
            return;   // en un duelo, salir ya es perder (sin soltar nada)
        }
        plugin.getLogger().info(p.getName() + " salió en combate: muere y suelta sus cosas.");
        Bukkit.getOnlinePlayers().forEach(o -> {
            if (!o.equals(p)) {
                plugin.send(o, "combat-logged", "jugador", p.getName());
            }
        });
        if (plugin.graves() != null) {
            plugin.graves().markCombatLogged(p.getUniqueId());   // su tumba queda abierta para todos
        }
        p.setHealth(0);
    }

    /** En combate no se escapa con perlas de ender ni con fruta coral (combate.bloquear-perlas). */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTeleport(org.bukkit.event.player.PlayerTeleportEvent e) {
        org.bukkit.event.player.PlayerTeleportEvent.TeleportCause c = e.getCause();
        if (c != org.bukkit.event.player.PlayerTeleportEvent.TeleportCause.ENDER_PEARL
                && c != org.bukkit.event.player.PlayerTeleportEvent.TeleportCause.CONSUMABLE_EFFECT) {
            return;
        }
        Player p = e.getPlayer();
        if (active() && tagged(p.getUniqueId()) && plugin.getConfig().getBoolean("combate.bloquear-perlas", true)) {
            e.setCancelled(true);
            plugin.send(p, "combat-no-escape", "segundos", String.valueOf(secondsLeft(p.getUniqueId())));
        }
    }

    /** En combate no se puede abrir la élitra para huir volando (combate.bloquear-elitra). */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onGlide(org.bukkit.event.entity.EntityToggleGlideEvent e) {
        if (e.isGliding() && e.getEntity() instanceof Player p && active() && tagged(p.getUniqueId())
                && plugin.getConfig().getBoolean("combate.bloquear-elitra", true)) {
            e.setCancelled(true);
            plugin.send(p, "combat-no-escape", "segundos", String.valueOf(secondsLeft(p.getUniqueId())));
        }
    }
}
