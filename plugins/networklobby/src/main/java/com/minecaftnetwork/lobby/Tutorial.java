package com.minecaftnetwork.lobby;

import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Guía para jugadores nuevos: la primera vez que entran, unos pasos cortos con títulos y chat
 * que señalan cada objeto de la barra y el NPC de la recompensa. Al terminar (o saltarla) reciben
 * un regalo de bienvenida una sola vez. Se puede repetir con /guia.
 */
public final class Tutorial {

    /** Un paso: título, subtítulo, mensaje del chat (clave de config) y casilla de la barra que se resalta (-1 = ninguna). */
    private record Step(String title, String subtitle, String message, int slot, boolean pointReward) {}

    private static final List<Step> STEPS = List.of(
            new Step("<color:#4A8B5C><bold>¡Bienvenido!", "<white>Te enseño el lobby en medio minuto", "tutorial-welcome", -1, false),
            new Step("<color:#7EB8D4><bold>Modos de juego", "<white>La brújula te lleva a Survival y SkyWars", "tutorial-compass", 0, false),
            new Step("<color:#F4C430><bold>Tu perfil", "<white>Recompensas, misiones, cajas y amigos", "tutorial-profile", 1, false),
            new Step("<color:#7EB8D4><bold>Cosméticos", "<white>Estelas, sombreros, mascotas y gadgets", "tutorial-cosmetics", 7, false),
            new Step("<color:#7B5EA7><bold>Diversión", "<white>Parkour y PvP mientras esperas", "tutorial-games", 4, false),
            new Step("<color:#F4C430><bold>Recompensa diaria", "<white>Sigue las chispas hasta el NPC", "tutorial-reward", -1, true),
            new Step("<color:#4A8B5C><bold>¡Listo!", "<white>Disfruta BOTÁNICA NETWORK", "tutorial-done", -1, false));

    private final NetworkLobby plugin;
    private final Map<UUID, BukkitTask> running = new ConcurrentHashMap<>();

    public Tutorial(NetworkLobby plugin) {
        this.plugin = plugin;
    }

    public boolean enabled() {
        return plugin.getConfig().getBoolean("tutorial.enabled", true);
    }

    private long stepTicks() {
        return Math.max(60, plugin.getConfig().getLong("tutorial.step-seconds", 5) * 20);
    }

    /** Al entrar: si nunca la vio, empieza sola a los pocos segundos. */
    public void onJoin(Player p) {
        if (!enabled() || plugin.prefs().get(p.getUniqueId()).tutorialDone) {
            return;
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline() && p.getWorld().equals(plugin.world())) {
                start(p);
            }
        }, 80L);
    }

    public boolean isRunning(Player p) {
        return running.containsKey(p.getUniqueId());
    }

    public void start(Player p) {
        stop(p);
        BukkitTask task = new org.bukkit.scheduler.BukkitRunnable() {
            int step = 0;
            long tick = 0;

            @Override
            public void run() {
                if (!p.isOnline() || !p.getWorld().equals(plugin.world())) {
                    cancel();
                    running.remove(p.getUniqueId());
                    return;
                }
                if (tick % stepTicks() == 0) {
                    if (step >= STEPS.size()) {
                        cancel();
                        running.remove(p.getUniqueId());
                        finish(p, false);
                        return;
                    }
                    show(p, step);
                    step++;
                }
                Step current = STEPS.get(Math.max(0, step - 1));
                if (current.pointReward() && tick % 5 == 0) {
                    pointAtReward(p);
                }
                tick++;
            }
        }.runTaskTimer(plugin, 1L, 1L);
        running.put(p.getUniqueId(), task);
    }

    private void show(Player p, int i) {
        Step s = STEPS.get(i);
        p.showTitle(Title.title(Msg.MM.deserialize(s.title()), Msg.MM.deserialize(s.subtitle()),
                Title.Times.times(Duration.ofMillis(250), Duration.ofMillis(stepTicks() * 50 - 700), Duration.ofMillis(400))));
        Msg.send(p, s.message(), "player", p.getName());
        if (i == 0) {
            p.sendMessage(Msg.MM.deserialize(Msg.raw("tutorial-skip-hint")));
        }
        if (s.slot() >= 0 && !plugin.isBuilder(p) && !plugin.parkour().isRunning(p)) {
            p.getInventory().setHeldItemSlot(s.slot());
        }
        p.playSound(p.getLocation(), i == STEPS.size() - 1 ? Sound.UI_TOAST_CHALLENGE_COMPLETE : Sound.BLOCK_NOTE_BLOCK_PLING,
                0.6f, i == STEPS.size() - 1 ? 1f : 1.2f + i * 0.08f);
    }

    /** Chispas que salen del jugador hacia el NPC de la recompensa diaria (solo las ve él). */
    private void pointAtReward(Player p) {
        Location npc = Rewards.parse(plugin, plugin.getConfig().getString("rewards.npc.location", ""));
        if (npc == null || !npc.getWorld().equals(p.getWorld())) {
            return;
        }
        Location from = p.getEyeLocation().subtract(0, 0.4, 0);
        Vector dir = npc.clone().add(0, 1.2, 0).toVector().subtract(from.toVector());
        double len = dir.length();
        if (len < 1.5) {
            return;
        }
        dir.normalize();
        for (double d = 1; d < Math.min(len, 14); d += 0.7) {
            p.spawnParticle(Particle.HAPPY_VILLAGER, from.clone().add(dir.clone().multiply(d)), 1, 0, 0, 0, 0);
        }
    }

    public void stop(Player p) {
        BukkitTask t = running.remove(p.getUniqueId());
        if (t != null) {
            t.cancel();
        }
    }

    /** Termina (o salta) la guía: el regalo de bienvenida solo se da la primera vez. */
    public void finish(Player p, boolean skipped) {
        stop(p);
        PlayerPrefs.Prefs pr = plugin.prefs().get(p.getUniqueId());
        if (skipped) {
            p.clearTitle();
            Msg.send(p, "tutorial-skipped");
        }
        if (pr.tutorialDone) {
            return;
        }
        pr.tutorialDone = true;
        long petals = Math.max(0, plugin.getConfig().getLong("tutorial.petals", 100));
        int boxes = Math.max(0, plugin.getConfig().getInt("tutorial.boxes", 1));
        pr.petals += petals;
        pr.petalsEarned += petals;
        plugin.prefs().changed();
        Msg.send(p, "tutorial-gift", "petals", String.valueOf(petals), "boxes", String.valueOf(boxes));
        if (boxes > 0) {
            plugin.boxes().give(p, boxes, false);
        }
        plugin.achievements().check(p);
    }

    public void forget(UUID id) {
        BukkitTask t = running.remove(id);
        if (t != null) {
            t.cancel();
        }
    }

    public void shutdown() {
        running.values().forEach(BukkitTask::cancel);
        running.clear();
    }
}
