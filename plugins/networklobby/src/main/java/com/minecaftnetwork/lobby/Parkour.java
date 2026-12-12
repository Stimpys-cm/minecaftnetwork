package com.minecaftnetwork.lobby;

import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Parkour del lobby: inicio, checkpoints en orden, meta, tiempo y top de récords. */
public final class Parkour implements Listener {

    private static final class Run {
        long started = System.currentTimeMillis();
        int checkpoint = -1;
    }

    private final NetworkLobby plugin;
    private final Map<UUID, Run> runs = new ConcurrentHashMap<>();
    private Hologram board;

    public Parkour(NetworkLobby plugin) {
        this.plugin = plugin;
    }

    public static String format(long millis) {
        long m = millis / 60000;
        long s = (millis / 1000) % 60;
        long ms = millis % 1000;
        return String.format(Locale.ROOT, "%d:%02d.%03d", m, s, ms);
    }

    public boolean isRunning(Player p) {
        return runs.containsKey(p.getUniqueId());
    }

    private boolean configured() {
        LobbyData d = plugin.data();
        return d.parkourStart != null && d.parkourEnd != null;
    }

    private static boolean same(Block b, Location l) {
        return l != null && b.getWorld().equals(l.getWorld())
                && b.getX() == l.getBlockX() && b.getY() == l.getBlockY() && b.getZ() == l.getBlockZ();
    }

    public void teleportToStart(Player p) {
        if (!configured()) {
            Msg.send(p, "parkour-not-set");
            return;
        }
        Location l = plugin.data().parkourStart.clone();
        p.teleport(l.toCenterLocation().subtract(0, 0.49, 0).setDirection(l.getDirection()));
    }

    private void start(Player p) {
        if (plugin.pvp().inPvp(p)) {
            plugin.pvp().leave(p, true);
        }
        boolean was = runs.containsKey(p.getUniqueId());
        runs.put(p.getUniqueId(), new Run());
        p.setFlying(false);
        p.setAllowFlight(false);
        plugin.movement().applySpeed(p);
        if (!was) {
            plugin.hotbar().giveParkourItems(p);
            Msg.send(p, "parkour-start");
        }
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.8f, 1.5f);
    }

    public void restart(Player p) {
        if (!isRunning(p)) {
            return;
        }
        teleportToStart(p);
        runs.put(p.getUniqueId(), new Run());
    }

    public void toCheckpoint(Player p) {
        Run r = runs.get(p.getUniqueId());
        if (r == null) {
            return;
        }
        Location target = r.checkpoint < 0 ? plugin.data().parkourStart : plugin.data().checkpoints.get(r.checkpoint);
        p.setFallDistance(0);
        p.setVelocity(new org.bukkit.util.Vector());
        p.teleport(target.toCenterLocation().subtract(0, 0.49, 0).setDirection(target.getDirection()));
    }

    public void leave(Player p, boolean toSpawn) {
        if (runs.remove(p.getUniqueId()) == null) {
            return;
        }
        Msg.send(p, "parkour-cancel");
        plugin.hotbar().giveLobbyItems(p);
        if (toSpawn) {
            plugin.toSpawn(p);
        }
        plugin.movement().prepare(p);
    }

    private void finish(Player p, Run r) {
        long time = System.currentTimeMillis() - r.started;
        runs.remove(p.getUniqueId());
        Msg.send(p, "parkour-finish", "time", format(time));
        PlayerPrefs.Prefs pr = plugin.prefs().get(p.getUniqueId());
        pr.parkourRuns++;
        plugin.prefs().changed();
        plugin.missions().progress(p, "parkour", 1);
        plugin.achievements().check(p);
        LobbyData.Record old = plugin.data().records.get(p.getUniqueId());
        if (old == null || time < old.millis()) {
            plugin.data().records.put(p.getUniqueId(), new LobbyData.Record(p.getUniqueId(), p.getName(), time));
            plugin.data().save();
            Msg.send(p, "parkour-record");
            refreshBoard();
        } else {
            Msg.send(p, "parkour-best", "time", format(old.millis()));
        }
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1.0f);
        p.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, p.getLocation().add(0, 1, 0), 60, 0.5, 0.8, 0.5, 0.3);
        plugin.hotbar().giveLobbyItems(p);
        plugin.movement().prepare(p);
        // de vuelta al inicio para intentarlo otra vez (la meta flota en el vacío)
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline() && !isRunning(p) && p.getWorld().equals(plugin.world())) {
                teleportToStart(p);
            }
        }, 50L);
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (AuthGate.locked(e.getPlayer())) {
            return;
        }
        if (!configured()) {
            return;
        }
        Player p = e.getPlayer();
        Run r = runs.get(p.getUniqueId());
        if (r != null) {
            Location cp = r.checkpoint < 0 ? plugin.data().parkourStart : plugin.data().checkpoints.get(r.checkpoint);
            if (e.getTo().getY() < cp.getY() - plugin.getConfig().getInt("parkour.fall-distance", 10)) {
                toCheckpoint(p);
                return;
            }
            if (p.isFlying() || p.isGliding()) {
                toCheckpoint(p);
                return;
            }
        }
        if (e.getFrom().getBlockX() == e.getTo().getBlockX() && e.getFrom().getBlockY() == e.getTo().getBlockY()
                && e.getFrom().getBlockZ() == e.getTo().getBlockZ()) {
            return;
        }
        Block feet = e.getTo().getBlock();
        LobbyData d = plugin.data();
        // También al salir de la placa: quien llega con la pluma aparece encima y sale saltando.
        if (same(feet, d.parkourStart) || (r == null && same(e.getFrom().getBlock(), d.parkourStart))) {
            start(p);
            return;
        }
        if (r == null) {
            return;
        }
        List<Location> cps = d.checkpoints;
        for (int i = 0; i < cps.size(); i++) {
            if (same(feet, cps.get(i))) {
                if (i == r.checkpoint + 1) {
                    r.checkpoint = i;
                    Msg.send(p, "parkour-checkpoint", "number", String.valueOf(i + 1), "total", String.valueOf(cps.size()));
                    p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
                } else if (i > r.checkpoint + 1) {
                    Msg.send(p, "parkour-skip", "number", String.valueOf(r.checkpoint + 2));
                }
                return;
            }
        }
        if (same(feet, d.parkourEnd)) {
            if (r.checkpoint == cps.size() - 1) {
                finish(p, r);
            } else {
                Msg.send(p, "parkour-skip", "number", String.valueOf(r.checkpoint + 2));
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        runs.remove(e.getPlayer().getUniqueId());
    }

    /** Cronómetro en la barra de acción. */
    public void tick() {
        int total = plugin.data().checkpoints.size();
        long now = System.currentTimeMillis();
        for (Map.Entry<UUID, Run> en : runs.entrySet()) {
            Player p = plugin.getServer().getPlayer(en.getKey());
            if (p == null) {
                continue;
            }
            Run r = en.getValue();
            p.sendActionBar(Msg.get("parkour-actionbar", "time", format(now - r.started),
                    "number", String.valueOf(r.checkpoint + 1), "total", String.valueOf(total)));
        }
    }

    public void refreshBoard() {
        if (board != null) {
            board.remove();
            board = null;
        }
        Location at = plugin.data().leaderboard;
        if (at == null || at.getWorld() == null) {
            return;
        }
        at.getChunk().addPluginChunkTicket(plugin);
        board = new Hologram(plugin.npcs().tag(), at);
        List<Component> lines = new ArrayList<>();
        lines.add(Msg.get("leaderboard-title"));
        if (plugin.course() != null && plugin.course().enabled() && plugin.course().number() > 0) {
            lines.add(Msg.get("leaderboard-course", "number", String.valueOf(plugin.course().number()),
                    "minutes", String.valueOf(plugin.course().minutesLeft())));
        }
        List<LobbyData.Record> top = plugin.data().top(plugin.getConfig().getInt("parkour.leaderboard-size", 10));
        if (top.isEmpty()) {
            lines.add(Msg.get("leaderboard-empty"));
        }
        for (int i = 0; i < top.size(); i++) {
            LobbyData.Record r = top.get(i);
            lines.add(Msg.get("leaderboard-line", "rank", String.valueOf(i + 1), "name", r.name(), "time", format(r.millis())));
        }
        board.set(lines);
    }

    public void shutdown() {
        if (board != null) {
            board.remove();
        }
    }
}
