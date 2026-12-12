package com.minecaftnetwork.lobby;

import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.attribute.Attribute;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Lobby de Botanic Network: Java y Bedrock tienen las mismas funciones. */
public final class NetworkLobby extends JavaPlugin implements Listener {

    private final Map<String, Mode> modes = new LinkedHashMap<>();
    private final Set<UUID> builders = ConcurrentHashMap.newKeySet();
    private final Set<UUID> flyers = ConcurrentHashMap.newKeySet();
    private World world;
    private LobbyData data;
    private ServerLink link;
    private Hotbar hotbar;
    private Npcs npcs;
    private Parkour parkour;
    private ParkourCourse course;
    private Movement movement;
    private PlayerPrefs prefs;
    private Cosmetics cosmetics;
    private Menus menus;
    private InfoHolograms infoHolograms;
    private Rewards rewards;
    private JoinDigest joinDigest;
    private Leaderboards leaderboards;
    private Pets pets;
    private Gadgets gadgets;
    private Pvp pvp;
    private MysteryBoxes boxes;
    private Missions missions;
    private Achievements achievements;
    private Christmas christmas;
    private Tutorial tutorial;
    private boolean floodgate;
    private volatile boolean pasting;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadSettings();
        world = createWorld();
        data = new LobbyData(getDataFolder(), getLogger());
        data.load(world);
        prefs = new PlayerPrefs(getDataFolder(), getLogger());
        prefs.load();

        link = new ServerLink(this);
        link.register();
        hotbar = new Hotbar(this);
        npcs = new Npcs(this);
        parkour = new Parkour(this);
        course = new ParkourCourse(this);
        movement = new Movement(this);
        cosmetics = new Cosmetics(this);
        menus = new Menus(this);
        infoHolograms = new InfoHolograms(this);
        joinDigest = new JoinDigest(this);
        rewards = new Rewards(this);
        leaderboards = new Leaderboards(this);
        pets = new Pets(this);
        gadgets = new Gadgets(this);
        pvp = new Pvp(this);
        boxes = new MysteryBoxes(this);
        missions = new Missions(this);
        achievements = new Achievements(this);
        christmas = new Christmas(this);
        christmas.load();
        tutorial = new Tutorial(this);
        floodgate = Bukkit.getPluginManager().isPluginEnabled("floodgate");

        var pm = Bukkit.getPluginManager();
        pm.registerEvents(this, this);
        pm.registerEvents(hotbar, this);
        pm.registerEvents(npcs, this);
        pm.registerEvents(parkour, this);
        pm.registerEvents(movement, this);
        pm.registerEvents(new Protection(this), this);
        pm.registerEvents(gadgets, this);
        pm.registerEvents(pvp, this);
        pm.registerEvents(christmas, this);
        if (pm.isPluginEnabled("PlaceholderAPI")) {
            try {
                new LobbyPlaceholders(this).register();
            } catch (RuntimeException | LinkageError e) {
                getLogger().warning("No se pudieron registrar los placeholders %lobby_...%: " + e);
            }
        }

        LobbyCommand cmd = new LobbyCommand(this);
        getCommand("lobby").setExecutor(cmd);
        getCommand("lobby").setTabCompleter(cmd);
        getCommand("build").setExecutor(cmd);
        getCommand("spawn").setExecutor(cmd);
        getCommand("fly").setExecutor(cmd);
        getCommand("recompensa").setExecutor(cmd);
        getCommand("cajas").setExecutor(cmd);
        getCommand("misiones").setExecutor(cmd);
        getCommand("guia").setExecutor(cmd);
        getCommand("guia").setTabCompleter(cmd);

        var sched = Bukkit.getScheduler();
        sched.runTask(this, () -> {
            npcs.purge(world);
            npcs.spawnAll();
            infoHolograms.spawnAll();
            rewards.spawnNpc();
            boxes.spawnNpc();
            leaderboards.spawnAll();
            course.startup();
            parkour.refreshBoard();
            christmas.startup();
        });
        sched.runTaskTimer(this, course::tick, 100L, 20L);
        sched.runTaskTimer(this, parkour::refreshBoard, 1200L, 1200L);
        sched.runTaskTimer(this, () -> link.poll(modes.values().stream().map(Mode::server).distinct().toList()), 40L, 60L);
        sched.runTaskTimer(this, npcs::refresh, 60L, 40L);
        sched.runTaskTimer(this, infoHolograms::refresh, 80L, 40L);
        sched.runTaskTimer(this, cosmetics::tick, 40L, 3L);
        sched.runTaskTimer(this, prefs::saveIfDirty, 1200L, 1200L);
        sched.runTaskTimer(this, pets::tick, 40L, 10L);
        sched.runTaskTimer(this, leaderboards::refresh, 200L, 1200L);
        sched.runTaskTimer(this, npcs::lookAtPlayers, 20L, 4L);
        sched.runTaskTimer(this, parkour::tick, 20L, 3L);
        sched.runTaskTimer(this, () -> lockWorld(world), 20L, 100L);
        sched.runTaskTimer(this, missions::tickMinute, 1200L, 1200L);
        sched.runTaskTimer(this, christmas::apply, 1200L, 1200L);
        sched.runTaskTimer(this, christmas::tickSnow, 60L, 5L);
        sched.runTaskTimer(this, christmas::tickHints, 60L, 20L);
        getLogger().info("NetworkLobby activo en el mundo " + world.getName()
                + (floodgate ? " (menús Bedrock con Floodgate)" : " (sin Floodgate: solo menús Java)"));
    }

    @Override
    public void onDisable() {
        if (npcs != null) {
            npcs.despawnAll();
        }
        if (infoHolograms != null) {
            infoHolograms.despawnAll();
        }
        if (pvp != null) {
            pvp.shutdown();
        }
        if (pets != null) {
            pets.removeAll();
        }
        if (rewards != null) {
            rewards.despawnNpc();
        }
        if (boxes != null) {
            boxes.shutdown();
        }
        if (tutorial != null) {
            tutorial.shutdown();
        }
        if (christmas != null) {
            // quita la decoración para que el mundo se guarde limpio (vuelve a ponerse al arrancar)
            christmas.shutdown();
        }
        if (leaderboards != null) {
            leaderboards.despawnAll();
        }
        if (prefs != null) {
            prefs.save();
        }
        if (parkour != null) {
            parkour.shutdown();
        }
        if (data != null) {
            data.save();
        }
    }

    void loadSettings() {
        reloadConfig();
        Msg.load(getConfig().getConfigurationSection("messages"));
        modes.clear();
        ConfigurationSection sec = getConfig().getConfigurationSection("modes");
        if (sec != null) {
            for (String id : sec.getKeys(false)) {
                modes.put(id, Mode.from(id, sec.getConfigurationSection(id)));
            }
        }
    }

    private World createWorld() {
        String name = getConfig().getString("world", "mcn_lobby");
        World w = Bukkit.getWorld(name);
        if (w == null) {
            w = new WorldCreator(name)
                    .generator(new VoidGenerator(getConfig().getString("biome", "minecraft:jungle")))
                    .generateStructures(false)
                    .createWorld();
        }
        w.setDifficulty(org.bukkit.Difficulty.PEACEFUL);
        setRule(w, false, "doDaylightCycle", "advance_time");
        setRule(w, false, "doWeatherCycle", "advance_weather");
        setRule(w, false, "doMobSpawning", "spawn_mobs");
        setRule(w, false, "doFireTick", "spread_fire");
        setRule(w, false, "announceAdvancements", "show_advancement_messages");
        // PvP del lobby: el mundo lo permite, pero NetworkLobby solo deja pegar a quien activó la espada.
        setRule(w, true, "pvp");
        try {
            w.setPVP(true);
        } catch (RuntimeException ignored) {
            // en versiones nuevas basta con la regla
        }
        lockWorld(w);
        return w;
    }

    /** Las reglas cambiaron de nombre en 1.21.11; se prueba con ambos nombres. */
    @SuppressWarnings({"unchecked", "deprecation"})
    private void setRule(World w, boolean value, String... names) {
        for (String n : names) {
            GameRule<?> rule = GameRule.getByName(n);
            if (rule == null) {
                rule = GameRule.getByName("minecraft:" + n);
            }
            if (rule != null && rule.getType() == Boolean.class) {
                w.setGameRule((GameRule<Boolean>) rule, value);
                return;
            }
        }
    }


    private void lockWorld(World w) {
        w.setTime(getConfig().getLong("time", 1000));
        if (w.hasStorm()) {
            w.setStorm(false);
        }
        w.setThundering(false);
    }

    // ------------------------------------------------------------------ accesos

    public World world() {
        return world;
    }

    public LobbyData data() {
        return data;
    }

    public ServerLink link() {
        return link;
    }

    public Hotbar hotbar() {
        return hotbar;
    }

    public Npcs npcs() {
        return npcs;
    }

    public Parkour parkour() {
        return parkour;
    }

    public ParkourCourse course() {
        return course;
    }

    public Movement movement() {
        return movement;
    }

    public PlayerPrefs prefs() {
        return prefs;
    }

    public Cosmetics cosmetics() {
        return cosmetics;
    }

    public Menus menus() {
        return menus;
    }

    public InfoHolograms infoHolograms() {
        return infoHolograms;
    }

    JoinDigest joinDigest() {
        return joinDigest;
    }

    public Rewards rewards() {
        return rewards;
    }

    public Leaderboards leaderboards() {
        return leaderboards;
    }

    public Pets pets() {
        return pets;
    }

    public Gadgets gadgets() {
        return gadgets;
    }

    public MysteryBoxes boxes() {
        return boxes;
    }

    public Missions missions() {
        return missions;
    }

    public Achievements achievements() {
        return achievements;
    }

    public Christmas christmas() {
        return christmas;
    }

    public Tutorial tutorial() {
        return tutorial;
    }

    public Pvp pvp() {
        return pvp;
    }

    public boolean floodgate() {
        return floodgate;
    }

    public List<Mode> modes() {
        return new ArrayList<>(modes.values());
    }

    public Mode mode(String id) {
        return id == null ? null : modes.get(id);
    }

    public boolean isPasting() {
        return pasting;
    }

    void setPasting(boolean pasting) {
        this.pasting = pasting;
    }

    public boolean isBuilder(Player p) {
        return builders.contains(p.getUniqueId());
    }

    // ------------------------------------------------------------------ acciones

    public Location spawn() {
        if (data.spawn != null) {
            return data.spawn;
        }
        Location def = new Location(world, 0.5, 101, 0.5);
        // Sin mapa todavía: plataforma mínima para no caer al vacío.
        if (def.clone().subtract(0, 1, 0).getBlock().getType().isAir()) {
            for (int x = -2; x <= 2; x++) {
                for (int z = -2; z <= 2; z++) {
                    world.getBlockAt(x, 99, z).setType(Material.SMOOTH_STONE, false);
                }
            }
        }
        return def;
    }

    public void toSpawn(Player p) {
        p.setFallDistance(0);
        p.teleport(spawn());
    }

    public void rescue(Player p) {
        if (parkour.isRunning(p)) {
            parkour.toCheckpoint(p);
        } else {
            toSpawn(p);
        }
    }

    public void join(Player p, Mode m) {
        missions.progress(p, "play", 1);
        p.sendActionBar(Msg.get("connecting", "server", Msg.legacy(m.name())));
        p.playSound(p.getLocation(), org.bukkit.Sound.BLOCK_PORTAL_TRIGGER, 0.25f, 1.8f);
        link.connect(p, m.server());
    }

    public boolean isFlying(Player p) {
        return flyers.contains(p.getUniqueId());
    }

    /** /fly: vuelo libre en el lobby (se apaga el doble salto mientras está activo). */
    public boolean toggleFly(Player p) {
        if (flyers.remove(p.getUniqueId())) {
            if (p.getGameMode() != GameMode.CREATIVE && p.getGameMode() != GameMode.SPECTATOR) {
                p.setFlying(false);
                p.setAllowFlight(false);
            }
            movement.prepare(p);
            return false;
        }
        parkour.leave(p, false);
        pvp.leave(p, true);
        flyers.add(p.getUniqueId());
        p.setAllowFlight(true);
        p.setFlying(true);
        return true;
    }

    public boolean toggleBuild(Player p) {
        if (builders.remove(p.getUniqueId())) {
            p.setGameMode(GameMode.ADVENTURE);
            hotbar.giveLobbyItems(p);
            movement.prepare(p);
            pets.update(p);
            if (isFlying(p)) {
                p.setAllowFlight(true);
                p.setFlying(true);
            }
            return false;
        }
        parkour.leave(p, false);
        pvp.leave(p, false);
        builders.add(p.getUniqueId());
        pets.update(p);
        p.getInventory().clear();
        p.setGameMode(GameMode.CREATIVE);
        movement.applySpeed(p);
        return true;
    }

    private void prepare(Player p) {
        p.setGameMode(GameMode.ADVENTURE);
        var maxHealth = p.getAttribute(Attribute.MAX_HEALTH);
        p.setHealth(maxHealth == null ? 20 : maxHealth.getValue());
        p.setFoodLevel(20);
        p.setSaturation(20);
        p.setExp(0);
        p.setLevel(0);
        p.setFireTicks(0);
        for (PotionEffect eff : p.getActivePotionEffects()) {
            p.removePotionEffect(eff.getType());
        }
        hotbar.giveLobbyItems(p);
        movement.prepare(p);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        PlayerPrefs.Prefs pr = prefs.get(p.getUniqueId());
        if (!p.getName().equals(pr.name)) {
            pr.name = p.getName();
            prefs.changed();
        }
        toSpawn(p);
        prepare(p);
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (p.isOnline()) {
                pets.update(p);
            }
        }, 20L);
        rewards.remind(p);
        missions.remind(p);
        christmas.onJoin(p);
        tutorial.onJoin(p);
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (p.isOnline()) {
                achievements.check(p);
            }
        }, 200L);
        p.showTitle(Title.title(
                Msg.MM.deserialize(getConfig().getString("join.title", "")),
                Msg.MM.deserialize(getConfig().getString("join.subtitle", ""), Msg.tags("player", p.getName())),
                Title.Times.times(Duration.ofMillis(300), Duration.ofMillis(2500), Duration.ofMillis(700))));
        String sound = getConfig().getString("join.sound", "");
        if (!sound.isBlank()) {
            p.playSound(p.getLocation(), sound, 0.7f, 1.0f);
        }
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        e.setRespawnLocation(spawn());
        Bukkit.getScheduler().runTask(this, () -> prepare(e.getPlayer()));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        builders.remove(e.getPlayer().getUniqueId());
        flyers.remove(e.getPlayer().getUniqueId());
        joinDigest.forget(e.getPlayer().getUniqueId());
        npcs.forget(e.getPlayer().getUniqueId());
        cosmetics.forget(e.getPlayer().getUniqueId());
        gadgets.forget(e.getPlayer().getUniqueId());
        pets.remove(e.getPlayer().getUniqueId());
        boxes.forget(e.getPlayer().getUniqueId());
        tutorial.forget(e.getPlayer().getUniqueId());
        prefs.saveIfDirty();
    }
}
