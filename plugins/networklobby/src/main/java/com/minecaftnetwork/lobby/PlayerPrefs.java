package com.minecaftnetwork.lobby;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * Datos de cada jugador en el lobby (players.yml): ajustes, cosméticos elegidos y comprados,
 * pétalos, racha de recompensas y PvP del lobby.
 */
public final class PlayerPrefs {

    public static final class Prefs {
        public String name = "";
        public boolean speed = true;
        public boolean doubleJump = true;
        public String trail = "";
        public String hat = "";
        public String pet = "";
        public String gadget = "";
        /** Cosméticos comprados con pétalos ("categoria:id"). */
        public Set<String> owned = new LinkedHashSet<>();
        public long petals;
        public long petalsEarned;
        public int streak;
        public int bestStreak;
        /** Último día (yyyy-MM-dd) en que reclamó la recompensa diaria. */
        public String lastClaim = "";
        public int pvpKills;
        public int pvpDeaths;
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
                p.name = s.getString("name", "");
                p.speed = s.getBoolean("speed", true);
                p.doubleJump = s.getBoolean("double-jump", true);
                p.trail = s.getString("trail", "");
                p.hat = s.getString("hat", "");
                p.pet = s.getString("pet", "");
                p.gadget = s.getString("gadget", "");
                p.owned = new LinkedHashSet<>(s.getStringList("owned"));
                p.petals = Math.max(0, s.getLong("petals", 0));
                p.petalsEarned = Math.max(p.petals, s.getLong("petals-earned", 0));
                p.streak = s.getInt("streak", 0);
                p.bestStreak = Math.max(p.streak, s.getInt("best-streak", 0));
                p.lastClaim = s.getString("last-claim", "");
                p.pvpKills = s.getInt("pvp-kills", 0);
                p.pvpDeaths = s.getInt("pvp-deaths", 0);
                prefs.put(UUID.fromString(key), p);
            } catch (IllegalArgumentException ignored) {
                // clave que no es un UUID
            }
        }
    }

    public Prefs get(UUID id) {
        return prefs.computeIfAbsent(id, k -> new Prefs());
    }

    /** Todos los jugadores guardados (para los tops). */
    public Collection<Map.Entry<UUID, Prefs>> all() {
        return new ArrayList<>(prefs.entrySet());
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
            y.set(k + ".name", p.name);
            y.set(k + ".speed", p.speed);
            y.set(k + ".double-jump", p.doubleJump);
            y.set(k + ".trail", p.trail);
            y.set(k + ".hat", p.hat);
            y.set(k + ".pet", p.pet);
            y.set(k + ".gadget", p.gadget);
            y.set(k + ".owned", new ArrayList<>(p.owned));
            y.set(k + ".petals", p.petals);
            y.set(k + ".petals-earned", p.petalsEarned);
            y.set(k + ".streak", p.streak);
            y.set(k + ".best-streak", p.bestStreak);
            y.set(k + ".last-claim", p.lastClaim);
            y.set(k + ".pvp-kills", p.pvpKills);
            y.set(k + ".pvp-deaths", p.pvpDeaths);
        }
        try {
            y.save(file);
            dirty = false;
        } catch (IOException ex) {
            logger.warning("No se pudo guardar players.yml: " + ex.getMessage());
        }
    }
}
