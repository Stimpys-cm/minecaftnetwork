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
 * pétalos, racha de recompensas, PvP del lobby, cajas misteriosas, misiones, logros, regalos de Navidad y la guía.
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
        /** Cajas misteriosas sin abrir y abiertas en total. */
        public int boxes;
        public int boxesOpened;
        /** Día (yyyy-MM-dd) de las misiones actuales, su progreso y las ya completadas hoy. */
        public String missionsDay = "";
        public Map<String, Integer> missionProgress = new java.util.LinkedHashMap<>();
        public Set<String> missionsDone = new LinkedHashSet<>();
        public boolean missionsBonus;
        public int missionsTotal;
        /** Logros conseguidos (ids). */
        public Set<String> achievements = new LinkedHashSet<>();
        public int parkourRuns;
        public int gadgetUses;
        /** Regalos de Navidad encontrados ("año:número"). */
        public Set<String> giftsFound = new LinkedHashSet<>();
        public boolean tutorialDone;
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
                p.boxes = Math.max(0, s.getInt("boxes", 0));
                p.boxesOpened = s.getInt("boxes-opened", 0);
                p.missionsDay = s.getString("missions.day", "");
                ConfigurationSection mp = s.getConfigurationSection("missions.progress");
                if (mp != null) {
                    for (String m : mp.getKeys(false)) {
                        p.missionProgress.put(m, mp.getInt(m));
                    }
                }
                p.missionsDone = new LinkedHashSet<>(s.getStringList("missions.done"));
                p.missionsBonus = s.getBoolean("missions.bonus", false);
                p.missionsTotal = s.getInt("missions.total", 0);
                p.achievements = new LinkedHashSet<>(s.getStringList("achievements"));
                p.parkourRuns = s.getInt("parkour-runs", 0);
                p.gadgetUses = s.getInt("gadget-uses", 0);
                p.giftsFound = new LinkedHashSet<>(s.getStringList("gifts-found"));
                p.tutorialDone = s.getBoolean("tutorial-done", false);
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
            y.set(k + ".boxes", p.boxes);
            y.set(k + ".boxes-opened", p.boxesOpened);
            y.set(k + ".missions.day", p.missionsDay);
            for (var m : p.missionProgress.entrySet()) {
                y.set(k + ".missions.progress." + m.getKey(), m.getValue());
            }
            y.set(k + ".missions.done", new ArrayList<>(p.missionsDone));
            y.set(k + ".missions.bonus", p.missionsBonus);
            y.set(k + ".missions.total", p.missionsTotal);
            y.set(k + ".achievements", new ArrayList<>(p.achievements));
            y.set(k + ".parkour-runs", p.parkourRuns);
            y.set(k + ".gadget-uses", p.gadgetUses);
            y.set(k + ".gifts-found", new ArrayList<>(p.giftsFound));
            y.set(k + ".tutorial-done", p.tutorialDone);
        }
        try {
            y.save(file);
            dirty = false;
        } catch (IOException ex) {
            logger.warning("No se pudo guardar players.yml: " + ex.getMessage());
        }
    }
}
