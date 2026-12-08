package com.minecaftnetwork.lobby;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/** Ajustes de cada jugador en el lobby (players.yml): velocidad, doble salto y estela elegida. */
public final class PlayerPrefs {

    public static final class Prefs {
        public boolean speed = true;
        public boolean doubleJump = true;
        public String trail = "";
    }

    private final File file;
    private final Logger logger;
    private final Map<UUID, Prefs> prefs = new ConcurrentHashMap<>();
    private volatile boolean dirty;

    public PlayerPrefs(File dataFolder, Logger logger) {
        this.file = new File(dataFolder, "players.yml");
        this.logger = logger;
    }

    public void load() {
        prefs.clear();
        if (!file.exists()) {
            return;
        }
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        for (String key : y.getKeys(false)) {
            ConfigurationSection s = y.getConfigurationSection(key);
            if (s == null) {
                continue;
            }
            try {
                Prefs p = new Prefs();
                p.speed = s.getBoolean("speed", true);
                p.doubleJump = s.getBoolean("double-jump", true);
                p.trail = s.getString("trail", "");
                prefs.put(UUID.fromString(key), p);
            } catch (IllegalArgumentException ignored) {
                // clave que no es un UUID
            }
        }
    }

    public Prefs get(UUID id) {
        return prefs.computeIfAbsent(id, k -> new Prefs());
    }

    public void changed() {
        dirty = true;
    }

    public void saveIfDirty() {
        if (dirty) {
            save();
        }
    }

    public synchronized void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (var e : prefs.entrySet()) {
            Prefs p = e.getValue();
            String k = e.getKey().toString();
            y.set(k + ".speed", p.speed);
            y.set(k + ".double-jump", p.doubleJump);
            y.set(k + ".trail", p.trail);
        }
        try {
            y.save(file);
            dirty = false;
        } catch (IOException ex) {
            logger.warning("No se pudo guardar players.yml: " + ex.getMessage());
        }
    }
}
