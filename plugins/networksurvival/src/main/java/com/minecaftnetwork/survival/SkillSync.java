package com.minecaftnetwork.survival;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.scheduler.BukkitTask;

/**
 * Habilidades en la tabla {@code skills} con write-behind (T2.2): la experiencia vive en memoria (PlayerStore) y lo
 * que cambió se vuelca cada 30 s en otro hilo. Al encender se toma lo mayor entre la tabla y PlayerStore (nunca se
 * pierde XP). La primera vez (tabla vacía) se pasa a la curva nueva: 100 × nivel^1.6 en vez de 50 × nivel^1.6, así
 * que la XP se duplica y nadie cambia de nivel.
 */
final class SkillSync {

    private record Row(UUID uuid, String skill, long xp, int level) {}

    private final NetworkSurvival plugin;
    private final File marker;
    private final Map<UUID, Set<String>> dirty = new HashMap<>();
    private BukkitTask task;
    private boolean ready;

    SkillSync(NetworkSurvival plugin) {
        this.plugin = plugin;
        this.marker = new File(plugin.getDataFolder(), "habilidades-curva-v2.txt");
    }

    private AsyncDb db() {
        return plugin.dataLayer() == null ? null : plugin.dataLayer().db();
    }

    void changed(UUID id, String skill) {
        dirty.computeIfAbsent(id, k -> new HashSet<>()).add(skill);
    }

    void start() {
        stop();
        AsyncDb db = db();
        if (db == null) {
            plugin.getLogger().warning("Habilidades: sin capa de datos; siguen solo en PlayerStore.");
            return;
        }
        db.onMain(db.query(c -> {
            Map<UUID, Map<String, Long>> out = new HashMap<>();
            try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT uuid, skill, xp FROM skills")) {
                while (rs.next()) {
                    out.computeIfAbsent(EconomyStore.uuid(rs.getBytes(1)), k -> new HashMap<>())
                            .put(rs.getString(2).toLowerCase(Locale.ROOT), rs.getLong(3));
                }
            }
            return out;
        }), table -> {
            ready = true;   // antes de migrar: migrate() vuelca enseguida
            if (table.isEmpty() && !marker.exists()) {
                migrate();
            } else {
                merge(table);
            }
            task = Bukkit.getScheduler().runTaskTimer(plugin, this::flush, 600L, 600L);
        }, "cargar habilidades");
    }

    /** Curva 50 → 100: se duplica la XP guardada (mismo nivel) y se sube todo a la tabla. */
    private void migrate() {
        int players = 0;
        for (Map.Entry<UUID, PlayerStore.Data> e : plugin.fun().store().all()) {
            Map<String, Integer> sk = e.getValue().skills;
            if (sk.isEmpty()) {
                continue;
            }
            players++;
            sk.replaceAll((k, v) -> (int) Math.min(Integer.MAX_VALUE, v * 2L));
            sk.keySet().forEach(k -> changed(e.getKey(), k));
        }
        plugin.fun().store().saveSoon();
        try {
            Files.writeString(marker.toPath(), "Curva de habilidades v2 (100 × nivel^1.6): XP duplicada para " + players
                    + " jugadores el " + new java.util.Date() + ".\nNo borres este archivo: evita duplicarla dos veces.\n", StandardCharsets.UTF_8);
        } catch (IOException ex) {
            plugin.getLogger().severe("Habilidades: no se pudo escribir " + marker.getName() + ": " + ex.getMessage());
        }
        plugin.getLogger().info("Habilidades: curva nueva aplicada; XP duplicada para " + players + " jugadores (mismos niveles).");
        flush();
    }

    private void merge(Map<UUID, Map<String, Long>> table) {
        int fixed = 0;
        for (Map.Entry<UUID, Map<String, Long>> e : table.entrySet()) {
            PlayerStore.Data d = plugin.fun().store().get(e.getKey());
            for (Map.Entry<String, Long> s : e.getValue().entrySet()) {
                int have = d.skills.getOrDefault(s.getKey(), 0);
                if (s.getValue() > have) {
                    d.skills.put(s.getKey(), (int) Math.min(Integer.MAX_VALUE, s.getValue()));
                    fixed++;
                }
            }
        }
        // lo que PlayerStore tiene de más (p. ej. se apagó antes del volcado) se sube en el primer volcado
        for (Map.Entry<UUID, PlayerStore.Data> e : plugin.fun().store().all()) {
            Map<String, Long> t = table.getOrDefault(e.getKey(), Map.of());
            e.getValue().skills.forEach((k, v) -> {
                if (v > t.getOrDefault(k, 0L)) {
                    changed(e.getKey(), k);
                }
            });
        }
        if (fixed > 0) {
            plugin.fun().store().saveSoon();
            plugin.getLogger().info("Habilidades: " + fixed + " valores recuperados de la tabla skills.");
        }
    }

    /** Vuelca lo que cambió (main thread arma las filas; el SQL va en otro hilo). */
    void flush() {
        AsyncDb db = db();
        if (db == null || !ready || dirty.isEmpty()) {
            return;
        }
        List<Row> rows = new ArrayList<>();
        dirty.forEach((id, skills) -> {
            PlayerStore.Data d = plugin.fun().store().get(id);
            for (String s : skills) {
                if (Progress.SKILLS.containsKey(s)) {
                    int xp = d.skills.getOrDefault(s, 0);
                    rows.add(new Row(id, s.toUpperCase(Locale.ROOT), xp, Progress.level(xp)));
                }
            }
        });
        dirty.clear();
        db.transaction(c -> {
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO skills (uuid, skill, xp, level) VALUES (?, ?, ?, ?) "
                    + "ON DUPLICATE KEY UPDATE xp = VALUES(xp), level = VALUES(level)")) {
                for (Row r : rows) {
                    ps.setBytes(1, EconomyStore.bytes(r.uuid()));
                    ps.setString(2, r.skill());
                    ps.setLong(3, r.xp());
                    ps.setInt(4, r.level());
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            return rows.size();
        }).exceptionally(e -> {
            plugin.getLogger().warning("Habilidades: no se pudo volcar (" + AsyncDb.unwrap(e).getMessage() + "); se reintenta en 30 s.");
            Bukkit.getScheduler().runTask(plugin, () -> rows.forEach(r -> changed(r.uuid(), r.skill().toLowerCase(Locale.ROOT))));
            return 0;
        });
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        flush();   // la capa de datos espera las consultas en curso al apagar
    }
}
