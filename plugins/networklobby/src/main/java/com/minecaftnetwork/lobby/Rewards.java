package com.minecaftnetwork.lobby;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;

/**
 * Recompensa diaria: una vez al día da pétalos (la moneda del lobby). La racha sube si se reclama
 * días seguidos; cada 7 días hay premio extra. Los rangos ganan un porcentaje más.
 * Se reclama con /recompensa, desde el perfil o con el NPC del cartero (rewards.npc en config.yml).
 */
public final class Rewards {

    private final NetworkLobby plugin;
    private LivingEntity npc;
    private Hologram hologram;

    public Rewards(NetworkLobby plugin) {
        this.plugin = plugin;
    }

    private ConfigurationSection cfg() {
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("rewards");
        if (s == null && plugin.getConfig().getDefaults() != null) {
            s = plugin.getConfig().getDefaults().getConfigurationSection("rewards");
        }
        return s;
    }

    private long num(String path, long def) {
        ConfigurationSection s = cfg();
        return s == null ? def : s.getLong(path, def);
    }

    public boolean enabled() {
        ConfigurationSection s = cfg();
        return s == null || s.getBoolean("enabled", true);
    }

    private ZoneId zone() {
        return ZoneId.systemDefault();
    }

    private LocalDate today() {
        return LocalDate.now(zone());
    }

    public boolean canClaim(Player p) {
        return enabled() && !today().toString().equals(plugin.prefs().get(p.getUniqueId()).lastClaim);
    }

    /** Racha que tendría si reclama ahora. */
    public int nextStreak(PlayerPrefs.Prefs pr) {
        return today().minusDays(1).toString().equals(pr.lastClaim) ? pr.streak + 1 : 1;
    }

    /** Racha vigente: se pierde si ayer no reclamó (y hoy tampoco). */
    public int currentStreak(PlayerPrefs.Prefs pr) {
        String t = today().toString();
        String y = today().minusDays(1).toString();
        return t.equals(pr.lastClaim) || y.equals(pr.lastClaim) ? pr.streak : 0;
    }

    public int rankBonus(Player p) {
        int best = 0;
        ConfigurationSection s = cfg() == null ? null : cfg().getConfigurationSection("rank-bonus");
        if (s == null) {
            return 0;
        }
        for (String g : s.getKeys(false)) {
            if (p.hasPermission("group." + g)) {
                best = Math.max(best, s.getInt(g, 0));
            }
        }
        return best;
    }

    public long amount(Player p, int streak) {
        long base = num("base", 50);
        long perDay = num("per-day", 10);
        long cap = Math.max(1, num("max-streak-days", 7));
        long total = base + perDay * (Math.min(streak, cap) - 1);
        if (streak > 0 && streak % 7 == 0) {
            total += num("week-bonus", 150);
        }
        return total * (100 + rankBonus(p)) / 100;
    }

    /** Tiempo hasta la medianoche (hora del servidor), por ejemplo "5h 12m". */
    public String timeLeft() {
        ZonedDateTime now = ZonedDateTime.now(zone());
        Duration d = Duration.between(now, now.toLocalDate().plusDays(1).atStartOfDay(zone()));
        long h = d.toHours();
        long m = d.toMinutesPart();
        return h > 0 ? h + "h " + m + "m" : Math.max(1, m) + "m";
    }

    public void claim(Player p) {
        if (!enabled()) {
            Msg.send(p, "reward-disabled");
            return;
        }
        PlayerPrefs.Prefs pr = plugin.prefs().get(p.getUniqueId());
        if (!canClaim(p)) {
            Msg.send(p, "reward-already", "time", timeLeft(), "streak", String.valueOf(pr.streak));
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.6f, 1.0f);
            return;
        }
        int streak = nextStreak(pr);
        long petals = amount(p, streak);
        pr.streak = streak;
        pr.bestStreak = Math.max(pr.bestStreak, streak);
        pr.lastClaim = today().toString();
        pr.petals += petals;
        pr.petalsEarned += petals;
        pr.name = p.getName();
        plugin.prefs().changed();

        Msg.send(p, "reward-claimed", "petals", String.valueOf(petals), "streak", String.valueOf(streak),
                "total", String.valueOf(pr.petals));
        int bonus = rankBonus(p);
        if (bonus > 0) {
            Msg.send(p, "reward-rank-bonus", "bonus", String.valueOf(bonus));
        }
        if (streak % 7 == 0) {
            Msg.send(p, "reward-week", "petals", String.valueOf(num("week-bonus", 150)));
            int weekBoxes = (int) Math.max(0, num("week-boxes", 1));
            if (weekBoxes > 0) {
                plugin.boxes().give(p, weekBoxes, true);
            }
        } else {
            Msg.send(p, "reward-next", "days", String.valueOf(7 - streak % 7));
        }
        p.showTitle(Title.title(Msg.get("reward-title"),
                Msg.get("reward-subtitle", "petals", String.valueOf(petals), "streak", String.valueOf(streak)),
                Title.Times.times(Duration.ofMillis(200), Duration.ofMillis(2200), Duration.ofMillis(600))));
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.6f, 1.2f);
        p.getWorld().spawnParticle(Particle.CHERRY_LEAVES, p.getLocation().add(0, 1.2, 0), 40, 0.6, 0.6, 0.6, 0);
        p.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, p.getLocation().add(0, 1, 0), 30, 0.4, 0.6, 0.4, 0.3);
        plugin.missions().progress(p, "reward", 1);
        plugin.achievements().check(p);
    }

    /** Aviso al entrar si tiene la recompensa lista. */
    public void remind(Player p) {
        if (canClaim(p)) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (p.isOnline() && canClaim(p)) {
                    plugin.joinDigest().add(p, "reward-ready", "streak", String.valueOf(nextStreak(plugin.prefs().get(p.getUniqueId()))));
                }
            }, 60L);
        }
    }

    // ------------------------------------------------------------------ NPC del cartero

    public void spawnNpc() {
        despawnNpc();
        ConfigurationSection s = cfg();
        if (!enabled() || s == null) {
            return;
        }
        Location at = parse(plugin, s.getString("npc.location", ""));
        if (at == null) {
            return;
        }
        at.getChunk().addPluginChunkTicket(plugin);
        npc = plugin.npcs().spawnBody(at, "reward", s.getString("npc.skin", "Dinnerbone"));
        hologram = new Hologram(plugin.npcs().tag(), at.clone().add(0, 2.55, 0));
        List<String> lines = s.getStringList("npc.lines");
        if (lines.isEmpty()) {
            lines = List.of("<color:#F4C430><bold>RECOMPENSA DIARIA", "<gray>Pétalos gratis cada día", "<yellow><bold>¡CLIC PARA RECLAMAR!");
        }
        hologram.set(lines.stream().map(l -> (Component) Msg.MM.deserialize(l)).toList());
    }

    public void despawnNpc() {
        if (npc != null) {
            npc.remove();
            npc = null;
        }
        if (hologram != null) {
            hologram.remove();
            hologram = null;
        }
    }

    /** "x,y,z[,yaw]" en el mundo del lobby, o null si no es válido. */
    static Location parse(NetworkLobby plugin, String s) {
        if (s == null) {
            return null;
        }
        String[] p = s.split(",");
        if (p.length < 3) {
            return null;
        }
        try {
            Location l = new Location(plugin.world(), Double.parseDouble(p[0].trim()), Double.parseDouble(p[1].trim()),
                    Double.parseDouble(p[2].trim()));
            if (p.length > 3) {
                l.setYaw(Float.parseFloat(p[3].trim()));
            }
            return l;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
