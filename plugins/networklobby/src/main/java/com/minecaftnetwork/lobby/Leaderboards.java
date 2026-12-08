package com.minecaftnetwork.lobby;

import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToLongFunction;

/**
 * Hologramas con el top 10 de la racha diaria, el PvP del lobby y los pétalos ganados.
 * Ubicación en config.yml (leaderboards.<tipo>.location) o con /lobby top <tipo> donde estás.
 * El top del parkour tiene su propio holograma (/lobby parkour leaderboard).
 */
public final class Leaderboards {

    public record Type(String id, String titleKey, String lineKey, ToLongFunction<PlayerPrefs.Prefs> value) {}

    public static final List<Type> TYPES = List.of(
            new Type("racha", "top-streak-title", "top-streak-line", p -> p.bestStreak),
            new Type("pvp", "top-pvp-title", "top-pvp-line", p -> p.pvpKills),
            new Type("petalos", "top-petals-title", "top-petals-line", p -> p.petalsEarned));

    private final NetworkLobby plugin;
    private final NamespacedKey tag;
    private final Map<String, Hologram> boards = new LinkedHashMap<>();

    public Leaderboards(NetworkLobby plugin) {
        this.plugin = plugin;
        this.tag = new NamespacedKey(plugin, "info_hologram");
    }

    public static Type type(String id) {
        for (Type t : TYPES) {
            if (t.id().equalsIgnoreCase(id)) {
                return t;
            }
        }
        return null;
    }

    public void spawnAll() {
        despawnAll();
        for (Type t : TYPES) {
            String path = "leaderboards." + t.id();
            if (!plugin.getConfig().getBoolean(path + ".enabled", false)) {
                continue;
            }
            Location at = parse(plugin.getConfig().getString(path + ".location", ""));
            if (at == null) {
                continue;
            }
            at.getChunk().addPluginChunkTicket(plugin);
            boards.put(t.id(), new Hologram(tag, at));
        }
        refresh();
    }

    public void refresh() {
        int size = Math.max(3, Math.min(10, plugin.getConfig().getInt("leaderboards.size", 10)));
        for (var e : boards.entrySet()) {
            Type t = type(e.getKey());
            List<PlayerPrefs.Prefs> top = new ArrayList<>();
            for (var entry : plugin.prefs().all()) {
                PlayerPrefs.Prefs p = entry.getValue();
                if (t.value().applyAsLong(p) > 0 && p.name != null && !p.name.isEmpty()) {
                    top.add(p);
                }
            }
            top.sort(Comparator.comparingLong(t.value()).reversed());
            List<Component> lines = new ArrayList<>();
            lines.add(Msg.get(t.titleKey()));
            if (top.isEmpty()) {
                lines.add(Msg.get("top-empty"));
            }
            for (int i = 0; i < Math.min(size, top.size()); i++) {
                PlayerPrefs.Prefs p = top.get(i);
                lines.add(Msg.get(t.lineKey(), "rank", String.valueOf(i + 1), "name", p.name,
                        "value", String.valueOf(t.value().applyAsLong(p))));
            }
            e.getValue().set(lines);
        }
    }

    public void despawnAll() {
        boards.values().forEach(Hologram::remove);
        boards.clear();
    }

    /** Guarda la ubicación en config.yml (null = quitarlo) y vuelve a crear los hologramas. */
    public void place(Type t, Location at) {
        String path = "leaderboards." + t.id();
        if (at == null) {
            plugin.getConfig().set(path + ".enabled", false);
        } else {
            plugin.getConfig().set(path + ".enabled", true);
            plugin.getConfig().set(path + ".location",
                    String.format(java.util.Locale.ROOT, "%.1f,%.1f,%.1f", at.getX(), at.getY(), at.getZ()));
        }
        plugin.saveConfig();
        spawnAll();
    }

    private Location parse(String s) {
        String[] p = s.split(",");
        if (p.length < 3) {
            return null;
        }
        try {
            return new Location(plugin.world(), Double.parseDouble(p[0].trim()), Double.parseDouble(p[1].trim()),
                    Double.parseDouble(p[2].trim()));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
