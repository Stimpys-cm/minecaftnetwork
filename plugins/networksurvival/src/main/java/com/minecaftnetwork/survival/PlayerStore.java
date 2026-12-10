package com.minecaftnetwork.survival;

import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Botanic Quests: datos de cada jugador para la recompensa diaria, las misiones, las llaves y los rankings.
 *
 * <p>Todo vive en memoria y se guarda en MariaDB (tablas botanic_players y botanic_player_keys) y además en
 * plugins/NetworkSurvival/jugadores.yml como copia local. Se guarda cada 5 minutos, enseguida cuando cambian llaves o
 * recompensas ({@link #saveSoon()}), y al apagar. Las dos copias llevan la hora del guardado: al encender se carga la
 * más nueva, así nunca se pierde lo que solo llegó a una de las dos.
 */
final class PlayerStore {

    /** Lo que se guarda de un jugador. */
    static final class Data {
        String name = "";
        long dailyDay = -1;          // último día (época) en que cobró la recompensa diaria
        int streak;                  // días seguidos
        int bestStreak;
        long missionDay = -1;        // día de las misiones de abajo
        List<String> missions = new ArrayList<>();
        List<Integer> progress = new ArrayList<>();
        List<Boolean> done = new ArrayList<>();
        boolean bonusPaid;
        int missionsDone;            // total histórico
        int ores;                    // minerales picados (sin contar los puestos por jugadores)
        int kills;                   // monstruos
        Map<String, Integer> keys = new HashMap<>();   // llaves de cajas
        int cratesOpened;
        // Botanic Skills (Fase 5)
        Map<String, Integer> skills = new HashMap<>(); // habilidad → experiencia total
        String profession = "";
        long professionChanged;
        java.util.Set<String> achievements = new java.util.HashSet<>();
        String season = "";
        int seasonPoints;
    }

    private final NetworkSurvival plugin;
    private final File file;
    private final Map<UUID, Data> data = new HashMap<>();
    private boolean dirty;
    private BukkitTask soon;

    PlayerStore(NetworkSurvival plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "jugadores.yml");
    }

    Data get(UUID id) {
        return data.computeIfAbsent(id, k -> new Data());
    }

    Collection<Map.Entry<UUID, Data>> all() {
        return data.entrySet();
    }

    void changed() {
        dirty = true;
    }

    /** Cambió algo que vale dinero u objetos (llaves, recompensa diaria, misión pagada): se guarda en 1 segundo. */
    void saveSoon() {
        dirty = true;
        if (soon == null) {
            soon = Bukkit.getScheduler().runTaskLater(plugin, () -> {
                soon = null;
                saveAsync();
            }, 20L);
        }
    }

    // ------------------------------------------------------------------ cargar

    void load() {
        data.clear();
        YamlConfiguration y = null;
        long yamlAt = -1;
        if (file.exists()) {
            y = new YamlConfiguration();
            try {
                y.load(file);
                yamlAt = y.getLong("_guardado", 0);
            } catch (IOException | InvalidConfigurationException e) {
                plugin.getLogger().severe("No se pudo leer jugadores.yml: " + e.getMessage());
                y = null;
            }
        }
        BotanicDb db = plugin.db();
        if (db.available()) {
            try {
                long dbAt = db.runSync(c -> BotanicDb.savedAt(c, "players_saved_at"), 15);
                if (dbAt >= 0 && dbAt >= yamlAt) {
                    Map<UUID, Data> loaded = db.runSync(PlayerStore::loadDb, 30);
                    data.putAll(loaded);
                    plugin.getLogger().info("Jugadores: " + data.size() + " cargados de MariaDB.");
                    return;
                }
            } catch (SQLException e) {
                plugin.getLogger().severe("No se pudieron leer los jugadores de MariaDB (" + e.getMessage() + "); se usa jugadores.yml.");
            }
        }
        if (y != null) {
            loadYaml(y);
        }
        if (db.available()) {
            // MariaDB vacía o más vieja: se copia lo de jugadores.yml (el archivo no se borra).
            plugin.getLogger().info("Jugadores: " + data.size() + " copiados de jugadores.yml a MariaDB.");
            dirty = true;
            saveAsync();
        }
    }

    private static Map<UUID, Data> loadDb(Connection c) throws SQLException {
        Map<UUID, Data> out = new HashMap<>();
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT * FROM botanic_players")) {
            while (rs.next()) {
                UUID id;
                try {
                    id = UUID.fromString(rs.getString("uuid"));
                } catch (IllegalArgumentException e) {
                    continue;
                }
                Data d = new Data();
                d.name = rs.getString("name");
                d.dailyDay = rs.getLong("daily_day");
                d.streak = rs.getInt("streak");
                d.bestStreak = rs.getInt("best_streak");
                d.missionDay = rs.getLong("mission_day");
                d.missions = splitStrings(rs.getString("missions"));
                for (String v : splitStrings(rs.getString("progress"))) {
                    d.progress.add(parseInt(v));
                }
                for (String v : splitStrings(rs.getString("done"))) {
                    d.done.add("1".equals(v));
                }
                d.bonusPaid = rs.getBoolean("bonus_paid");
                d.missionsDone = rs.getInt("missions_done");
                d.ores = rs.getInt("ores");
                d.kills = rs.getInt("kills");
                d.cratesOpened = rs.getInt("crates_opened");
                pad(d);
                out.put(id, d);
            }
        }
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT uuid, crate, amount FROM botanic_player_keys")) {
            while (rs.next()) {
                try {
                    Data d = out.get(UUID.fromString(rs.getString(1)));
                    if (d != null && rs.getInt(3) > 0) {
                        d.keys.put(rs.getString(2), rs.getInt(3));
                    }
                } catch (IllegalArgumentException ignored) {
                    // uuid dañado
                }
            }
        }
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT uuid, skill, xp FROM botanic_player_skills")) {
            while (rs.next()) {
                Data d = byId(out, rs.getString(1));
                if (d != null) {
                    d.skills.put(rs.getString(2), rs.getInt(3));
                }
            }
        }
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT uuid, achievement FROM botanic_player_achievements")) {
            while (rs.next()) {
                Data d = byId(out, rs.getString(1));
                if (d != null) {
                    d.achievements.add(rs.getString(2));
                }
            }
        }
        try (Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT uuid, profession, profession_changed, season, season_points FROM botanic_player_profile")) {
            while (rs.next()) {
                Data d = byId(out, rs.getString(1));
                if (d != null) {
                    d.profession = rs.getString(2);
                    d.professionChanged = rs.getLong(3);
                    d.season = rs.getString(4);
                    d.seasonPoints = rs.getInt(5);
                }
            }
        }
        return out;
    }

    private static Data byId(Map<UUID, Data> map, String id) {
        try {
            return map.get(UUID.fromString(id));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static List<String> splitStrings(String s) {
        List<String> out = new ArrayList<>();
        if (s != null && !s.isEmpty()) {
            for (String part : s.split(",")) {
                out.add(part);
            }
        }
        return out;
    }

    private static int parseInt(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static void pad(Data d) {
        while (d.progress.size() < d.missions.size()) {
            d.progress.add(0);
        }
        while (d.done.size() < d.missions.size()) {
            d.done.add(false);
        }
    }

    private void loadYaml(YamlConfiguration y) {
        for (String k : y.getKeys(false)) {
            UUID id;
            try {
                id = UUID.fromString(k);
            } catch (IllegalArgumentException e) {
                continue;
            }
            ConfigurationSection s = y.getConfigurationSection(k);
            if (s == null) {
                continue;
            }
            Data d = new Data();
            d.name = s.getString("nombre", "");
            d.dailyDay = s.getLong("diario.dia", -1);
            d.streak = s.getInt("diario.racha");
            d.bestStreak = s.getInt("diario.mejor-racha");
            d.missionDay = s.getLong("misiones.dia", -1);
            d.missions = new ArrayList<>(s.getStringList("misiones.lista"));
            d.progress = new ArrayList<>(s.getIntegerList("misiones.progreso"));
            d.done = new ArrayList<>(s.getBooleanList("misiones.hechas"));
            d.bonusPaid = s.getBoolean("misiones.bonus");
            d.missionsDone = s.getInt("stats.misiones");
            d.ores = s.getInt("stats.minerales");
            d.kills = s.getInt("stats.monstruos");
            d.cratesOpened = s.getInt("stats.cajas");
            ConfigurationSection sk = s.getConfigurationSection("habilidades");
            if (sk != null) {
                for (String k2 : sk.getKeys(false)) {
                    d.skills.put(k2, sk.getInt(k2));
                }
            }
            d.profession = s.getString("profesion.nombre", "");
            d.professionChanged = s.getLong("profesion.cambio");
            d.achievements.addAll(s.getStringList("logros"));
            d.season = s.getString("temporada.nombre", "");
            d.seasonPoints = s.getInt("temporada.puntos");
            ConfigurationSection keys = s.getConfigurationSection("llaves");
            if (keys != null) {
                for (String k2 : keys.getKeys(false)) {
                    d.keys.put(k2, keys.getInt(k2));
                }
            }
            pad(d);
            data.put(id, d);
        }
    }

    // ------------------------------------------------------------------ guardar

    private String serialize(long at) {
        YamlConfiguration y = new YamlConfiguration();
        y.set("_guardado", at);
        for (Map.Entry<UUID, Data> e : data.entrySet()) {
            Data d = e.getValue();
            String k = e.getKey().toString();
            y.set(k + ".nombre", d.name);
            y.set(k + ".diario.dia", d.dailyDay);
            y.set(k + ".diario.racha", d.streak);
            y.set(k + ".diario.mejor-racha", d.bestStreak);
            y.set(k + ".misiones.dia", d.missionDay);
            y.set(k + ".misiones.lista", d.missions);
            y.set(k + ".misiones.progreso", d.progress);
            y.set(k + ".misiones.hechas", d.done);
            y.set(k + ".misiones.bonus", d.bonusPaid);
            y.set(k + ".stats.misiones", d.missionsDone);
            y.set(k + ".stats.minerales", d.ores);
            y.set(k + ".stats.monstruos", d.kills);
            y.set(k + ".stats.cajas", d.cratesOpened);
            for (Map.Entry<String, Integer> key : d.keys.entrySet()) {
                if (key.getValue() > 0) {
                    y.set(k + ".llaves." + key.getKey(), key.getValue());
                }
            }
            for (Map.Entry<String, Integer> sk : d.skills.entrySet()) {
                if (sk.getValue() > 0) {
                    y.set(k + ".habilidades." + sk.getKey(), sk.getValue());
                }
            }
            if (!d.profession.isEmpty()) {
                y.set(k + ".profesion.nombre", d.profession);
                y.set(k + ".profesion.cambio", d.professionChanged);
            }
            if (!d.achievements.isEmpty()) {
                y.set(k + ".logros", new ArrayList<>(d.achievements));
            }
            if (!d.season.isEmpty()) {
                y.set(k + ".temporada.nombre", d.season);
                y.set(k + ".temporada.puntos", d.seasonPoints);
            }
        }
        return y.saveToString();
    }

    private void write(String text) {
        try {
            File dir = file.getParentFile();
            if (!dir.exists() && !dir.mkdirs()) {
                throw new IOException("no se pudo crear " + dir);
            }
            File tmp = new File(dir, file.getName() + ".tmp");
            Files.writeString(tmp.toPath(), text, StandardCharsets.UTF_8);
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            plugin.getLogger().severe("No se pudo guardar jugadores.yml: " + e.getMessage());
        }
    }

    /** Una fila de botanic_players, copiada en el hilo principal para escribirla en otro. */
    private record Row(String uuid, String name, long dailyDay, int streak, int bestStreak, long missionDay,
                       String missions, String progress, String done, boolean bonusPaid, int missionsDone, int ores,
                       int kills, int cratesOpened, Map<String, Integer> keys, Map<String, Integer> skills,
                       String profession, long professionChanged, List<String> achievements, String season, int seasonPoints) {}

    private List<Row> rows() {
        List<Row> out = new ArrayList<>(data.size());
        for (Map.Entry<UUID, Data> e : data.entrySet()) {
            Data d = e.getValue();
            StringBuilder done = new StringBuilder();
            for (Boolean b : d.done) {
                if (!done.isEmpty()) {
                    done.append(',');
                }
                done.append(Boolean.TRUE.equals(b) ? '1' : '0');
            }
            String name = d.name == null ? "" : d.name;
            out.add(new Row(e.getKey().toString(), name.length() > 32 ? name.substring(0, 32) : name, d.dailyDay, d.streak,
                    d.bestStreak, d.missionDay, String.join(",", d.missions),
                    String.join(",", d.progress.stream().map(String::valueOf).toList()), done.toString(), d.bonusPaid,
                    d.missionsDone, d.ores, d.kills, d.cratesOpened, new HashMap<>(d.keys), new HashMap<>(d.skills),
                    d.profession, d.professionChanged, new ArrayList<>(d.achievements), d.season, d.seasonPoints));
        }
        return out;
    }

    /** Escribe todos los jugadores en una transacción. */
    private static Void writeDb(Connection c, List<Row> rows, long at) throws SQLException {
        return BotanicDb.transaction(c, conn -> {
            try (PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO botanic_players (uuid, name, daily_day, streak, best_streak, mission_day, missions, progress,
                      done, bonus_paid, missions_done, ores, kills, crates_opened)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON DUPLICATE KEY UPDATE name = VALUES(name), daily_day = VALUES(daily_day), streak = VALUES(streak),
                      best_streak = VALUES(best_streak), mission_day = VALUES(mission_day), missions = VALUES(missions),
                      progress = VALUES(progress), done = VALUES(done), bonus_paid = VALUES(bonus_paid),
                      missions_done = VALUES(missions_done), ores = VALUES(ores), kills = VALUES(kills),
                      crates_opened = VALUES(crates_opened)""")) {
                for (Row r : rows) {
                    ps.setString(1, r.uuid());
                    ps.setString(2, r.name());
                    ps.setLong(3, r.dailyDay());
                    ps.setInt(4, r.streak());
                    ps.setInt(5, r.bestStreak());
                    ps.setLong(6, r.missionDay());
                    ps.setString(7, r.missions());
                    ps.setString(8, r.progress());
                    ps.setString(9, r.done());
                    ps.setBoolean(10, r.bonusPaid());
                    ps.setInt(11, r.missionsDone());
                    ps.setInt(12, r.ores());
                    ps.setInt(13, r.kills());
                    ps.setInt(14, r.cratesOpened());
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            try (Statement st = conn.createStatement()) {
                st.executeUpdate("DELETE FROM botanic_player_keys");
            }
            try (PreparedStatement ps = conn.prepareStatement("INSERT INTO botanic_player_keys (uuid, crate, amount) VALUES (?, ?, ?)")) {
                for (Row r : rows) {
                    for (Map.Entry<String, Integer> k : r.keys().entrySet()) {
                        if (k.getValue() != null && k.getValue() > 0) {
                            ps.setString(1, r.uuid());
                            ps.setString(2, k.getKey());
                            ps.setInt(3, k.getValue());
                            ps.addBatch();
                        }
                    }
                }
                ps.executeBatch();
            }
            try (Statement st = conn.createStatement()) {
                st.executeUpdate("DELETE FROM botanic_player_skills");
                st.executeUpdate("DELETE FROM botanic_player_achievements");
            }
            try (PreparedStatement ps = conn.prepareStatement("INSERT INTO botanic_player_skills (uuid, skill, xp) VALUES (?, ?, ?)")) {
                for (Row r : rows) {
                    for (Map.Entry<String, Integer> k : r.skills().entrySet()) {
                        if (k.getValue() != null && k.getValue() > 0) {
                            ps.setString(1, r.uuid());
                            ps.setString(2, k.getKey());
                            ps.setInt(3, k.getValue());
                            ps.addBatch();
                        }
                    }
                }
                ps.executeBatch();
            }
            try (PreparedStatement ps = conn.prepareStatement("INSERT INTO botanic_player_achievements (uuid, achievement) VALUES (?, ?)")) {
                for (Row r : rows) {
                    for (String a : r.achievements()) {
                        ps.setString(1, r.uuid());
                        ps.setString(2, a);
                        ps.addBatch();
                    }
                }
                ps.executeBatch();
            }
            try (PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO botanic_player_profile (uuid, profession, profession_changed, season, season_points) VALUES (?, ?, ?, ?, ?)
                    ON DUPLICATE KEY UPDATE profession = VALUES(profession), profession_changed = VALUES(profession_changed),
                      season = VALUES(season), season_points = VALUES(season_points)""")) {
                for (Row r : rows) {
                    ps.setString(1, r.uuid());
                    ps.setString(2, r.profession());
                    ps.setLong(3, r.professionChanged());
                    ps.setString(4, r.season());
                    ps.setInt(5, r.seasonPoints());
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            BotanicDb.setSavedAt(conn, "players_saved_at", at);
            return null;
        });
    }

    /** Guardado normal: se copian los datos aquí (hilo principal) y se escriben en otros hilos. */
    void saveAsync() {
        if (!dirty) {
            return;
        }
        dirty = false;
        long at = System.currentTimeMillis();
        String text = serialize(at);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            synchronized (this) {
                write(text);
            }
        });
        if (plugin.db().available()) {
            List<Row> rows = rows();
            plugin.db().write("jugadores", c -> writeDb(c, rows, at));
        }
    }

    /** Al apagar: se espera a que se escriba todo. */
    synchronized void saveNow() {
        if (soon != null) {
            soon.cancel();
            soon = null;
        }
        long at = System.currentTimeMillis();
        write(serialize(at));
        dirty = false;
        if (plugin.db().available()) {
            List<Row> rows = rows();
            try {
                plugin.db().runSync(c -> writeDb(c, rows, at), 15);
            } catch (SQLException e) {
                plugin.getLogger().severe("No se pudieron guardar los jugadores en MariaDB al apagar (están en jugadores.yml): "
                        + e.getMessage());
            }
        }
    }
}
