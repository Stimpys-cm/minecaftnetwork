package com.minecaftnetwork.survival;

import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Datos de cada jugador para la recompensa diaria, las misiones y los rankings (plugins/NetworkSurvival/jugadores.yml).
 * Todo vive en memoria; se guarda cada 5 minutos en otro hilo (a un temporal que luego se renombra) y al apagar.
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
    }

    private final NetworkSurvival plugin;
    private final File file;
    private final Map<UUID, Data> data = new HashMap<>();
    private boolean dirty;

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

    void load() {
        data.clear();
        if (!file.exists()) {
            return;
        }
        YamlConfiguration y = new YamlConfiguration();
        try {
            y.load(file);
        } catch (IOException | InvalidConfigurationException e) {
            plugin.getLogger().severe("No se pudo leer jugadores.yml: " + e.getMessage());
            return;
        }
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
            ConfigurationSection keys = s.getConfigurationSection("llaves");
            if (keys != null) {
                for (String k2 : keys.getKeys(false)) {
                    d.keys.put(k2, keys.getInt(k2));
                }
            }
            while (d.progress.size() < d.missions.size()) {
                d.progress.add(0);
            }
            while (d.done.size() < d.missions.size()) {
                d.done.add(false);
            }
            data.put(id, d);
        }
    }

    private String serialize() {
        YamlConfiguration y = new YamlConfiguration();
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

    /** Guardado periódico: se arma el texto aquí (hilo principal) y se escribe en otro hilo. */
    void saveAsync() {
        if (!dirty) {
            return;
        }
        dirty = false;
        String text = serialize();
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            synchronized (this) {
                write(text);
            }
        });
    }

    /** Al apagar: en este mismo hilo. */
    synchronized void saveNow() {
        write(serialize());
        dirty = false;
    }
}
