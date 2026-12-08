package com.minecaftnetwork.lobby;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

/** Posiciones guardadas (spawn, NPCs, parkour) y récords del parkour, en data.yml. */
public final class LobbyData {

    public record Npc(String mode, Location location, String skin) {}

    public record Record(UUID uuid, String name, long millis) {}

    private final File file;
    private final Logger logger;
    private World world;

    public Location spawn;
    public final List<Npc> npcs = new ArrayList<>();
    public Location parkourStart;
    public Location parkourEnd;
    public final List<Location> checkpoints = new ArrayList<>();
    public Location leaderboard;
    public final Map<UUID, Record> records = new LinkedHashMap<>();

    public LobbyData(File dataFolder, Logger logger) {
        this.file = new File(dataFolder, "data.yml");
        this.logger = logger;
    }

    public static String write(Location l) {
        return String.format(Locale.ROOT, "%.2f,%.2f,%.2f,%.1f,%.1f", l.getX(), l.getY(), l.getZ(), l.getYaw(), l.getPitch());
    }

    public Location read(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        String[] p = s.split(",");
        try {
            return new Location(world, Double.parseDouble(p[0]), Double.parseDouble(p[1]), Double.parseDouble(p[2]),
                    p.length > 3 ? Float.parseFloat(p[3]) : 0f, p.length > 4 ? Float.parseFloat(p[4]) : 0f);
        } catch (RuntimeException e) {
            logger.warning("Posición inválida en data.yml: " + s);
            return null;
        }
    }

    public void load(World world) {
        this.world = world;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        spawn = read(y.getString("spawn"));
        npcs.clear();
        for (Map<?, ?> m : y.getMapList("npcs")) {
            Location l = read(String.valueOf(m.get("location")));
            if (l != null) {
                npcs.add(new Npc(String.valueOf(m.get("mode")), l, m.get("skin") == null ? null : String.valueOf(m.get("skin"))));
            }
        }
        parkourStart = read(y.getString("parkour.start"));
        parkourEnd = read(y.getString("parkour.end"));
        leaderboard = read(y.getString("parkour.leaderboard"));
        checkpoints.clear();
        for (String s : y.getStringList("parkour.checkpoints")) {
            Location l = read(s);
            if (l != null) {
                checkpoints.add(l);
            }
        }
        records.clear();
        ConfigurationSection rec = y.getConfigurationSection("records");
        if (rec != null) {
            for (String key : rec.getKeys(false)) {
                try {
                    UUID id = UUID.fromString(key);
                    records.put(id, new Record(id, rec.getString(key + ".name", "?"), rec.getLong(key + ".millis")));
                } catch (IllegalArgumentException ignored) {
                    // clave inválida
                }
            }
        }
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        if (spawn != null) {
            y.set("spawn", write(spawn));
        }
        List<Map<String, Object>> list = new ArrayList<>();
        for (Npc n : npcs) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("mode", n.mode());
            m.put("location", write(n.location()));
            if (n.skin() != null) {
                m.put("skin", n.skin());
            }
            list.add(m);
        }
        y.set("npcs", list);
        if (parkourStart != null) {
            y.set("parkour.start", write(parkourStart));
        }
        if (parkourEnd != null) {
            y.set("parkour.end", write(parkourEnd));
        }
        if (leaderboard != null) {
            y.set("parkour.leaderboard", write(leaderboard));
        }
        y.set("parkour.checkpoints", checkpoints.stream().map(LobbyData::write).toList());
        for (Record r : records.values()) {
            y.set("records." + r.uuid() + ".name", r.name());
            y.set("records." + r.uuid() + ".millis", r.millis());
        }
        try {
            y.save(file);
        } catch (IOException e) {
            logger.severe("No se pudo guardar data.yml: " + e.getMessage());
        }
    }

    public List<Record> top(int n) {
        return records.values().stream().sorted((a, b) -> Long.compare(a.millis(), b.millis())).limit(n).toList();
    }
}
