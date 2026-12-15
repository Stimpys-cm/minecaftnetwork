package com.minecaftnetwork.survival;

import org.bukkit.Bukkit;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Botanic Events: mazmorras. Un mundo vacío ("mazmorras") con una sala cerrada por mazmorra, construida por el plugin
 * la primera vez. Un grupo paga la entrada, espera unos segundos a que se unan otros, entra, pasa las oleadas de
 * monstruos y al final pelea con un jefe (ver {@link Bosses}). Si gana, cada uno recibe el premio; si se acaba el
 * tiempo o todos mueren o salen, se pierde (la entrada no se devuelve).
 *
 * <p>En el mundo de mazmorras no se rompen ni ponen bloques, no aparecen monstruos naturales y se conserva el
 * inventario al morir. Quien muere queda fuera de la partida y vuelve al spawn.
 *
 * <p>T4.3: instancias. Cada mazmorra tiene hasta {@code mazmorras.instancias} salas iguales (una al lado de otra), así
 * varios grupos juegan la misma a la vez. Si existe {@code esquemas/<id>.schem} y hay FAWE o WorldEdit, la sala es ese
 * esquema; si no, la sala construida por el plugin. Entre oleadas y jefe hay un puzle (tocar los bloques de colores en
 * el orden que se anuncia) y, al terminar, cada jugador espera {@code espera-minutos} para volver a esa mazmorra.
 */
final class Dungeons implements Listener, TabExecutor {

    private static final int HALF = 20;      // sala de 41x41
    private static final int HEIGHT = 9;
    private static final int FLOOR_Y = 64;

    enum Phase { LOBBY, FIGHT, PUZZLE, DONE }

    private static final Material[] PIECES = {Material.RED_WOOL, Material.BLUE_WOOL, Material.LIME_WOOL, Material.YELLOW_WOOL,
        Material.PURPLE_WOOL, Material.ORANGE_WOOL};
    private static final String[] PIECE_NAMES = {"<red>Rojo", "<blue>Azul", "<green>Verde", "<yellow>Amarillo", "<light_purple>Morado", "<gold>Naranja"};

    static final class Run {
        final String id;
        final UUID leader;
        final Set<UUID> players = new LinkedHashSet<>();
        final Set<UUID> mobs = new HashSet<>();
        Phase phase = Phase.LOBBY;
        int wave;
        long startsAt;
        long endsAt;
        boolean bossUp;
        long nextWaveAt;

        int slot;
        List<Integer> sequence = List.of();
        int progress;
        final List<Location> pieces = new ArrayList<>();
        final Map<Location, org.bukkit.block.data.BlockData> original = new HashMap<>();
        boolean puzzleDone;

        // T4.4: Pesadilla (nivel 0 = Normal)
        int level;
        List<String> affixes = List.of();
        double cost;
        long began;
        String week = "";
        final Map<UUID, Integer> deaths = new HashMap<>();
        final Map<UUID, Long> lost = new HashMap<>();

        // Dificultad y premios: élites derrotados y nota final (S, A, B, C)
        int elites;
        String grade = "B";

        Run(String id, UUID leader) {
            this.id = id;
            this.leader = leader;
        }

        String key() {
            return id + "#" + slot;
        }
    }

    /** Mundo vacío. */
    static final class Empty extends ChunkGenerator {
        @Override public boolean shouldGenerateNoise() { return false; }
        @Override public boolean shouldGenerateSurface() { return false; }
        @Override public boolean shouldGenerateCaves() { return false; }
        @Override public boolean shouldGenerateDecorations() { return false; }
        @Override public boolean shouldGenerateMobs() { return false; }
        @Override public boolean shouldGenerateStructures() { return false; }
    }

    private final NetworkSurvival plugin;
    private final NamespacedKey mobKey;
    private final NamespacedKey eliteKey;
    private final File dataFile;
    private final Map<String, Run> runs = new HashMap<>();          // mazmorra#instancia → partida
    private final Map<String, Long> cooldowns = new HashMap<>();    // jugador:mazmorra → fin de su última partida
    private volatile Map<String, String> schematics = Map.of();     // mazmorra → versión del esquema ("esquema-<sha>")
    private YamlConfiguration built;                                 // mazmorras.yml en memoria
    private final Map<UUID, Run> byPlayer = new HashMap<>();
    private BukkitTask task;

    Dungeons(NetworkSurvival plugin) {
        this.plugin = plugin;
        this.mobKey = new NamespacedKey(plugin, "dungeon");
        this.eliteKey = new NamespacedKey(plugin, "dungeon_elite");
        this.dataFile = new File(plugin.getDataFolder(), "mazmorras.yml");
    }

    boolean enabled() {
        return plugin.getConfig().getBoolean("mazmorras.activado", true);
    }

    String worldName() {
        return plugin.getConfig().getString("mazmorras.mundo", "mazmorras");
    }

    World world() {
        return Bukkit.getWorld(worldName());
    }

    boolean isDungeonWorld(World w) {
        return w != null && w.getName().equals(worldName());
    }

    List<String> ids() {
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("mazmorras.lista");
        return s == null ? List.of() : List.copyOf(s.getKeys(false));
    }

    void start() {
        stop();
        if (!enabled()) {
            return;
        }
        World w = world();
        if (w == null) {
            try {
                w = new WorldCreator(worldName()).environment(World.Environment.NORMAL).generator(new Empty())
                        .generateStructures(false).createWorld();
            } catch (RuntimeException e) {
                plugin.getLogger().severe("No se pudo crear el mundo de mazmorras: " + e.getMessage());
                return;
            }
        }
        if (w == null) {
            plugin.getLogger().severe("No se pudo crear el mundo de mazmorras.");
            return;
        }
        w.setGameRule(GameRule.KEEP_INVENTORY, true);
        plugin.getLogger().info("Mundo de mazmorras listo: " + w.getName() + " (" + ids().size() + " mazmorras).");
        java.util.concurrent.CompletableFuture.supplyAsync(() -> YamlConfiguration.loadConfiguration(dataFile))
                .thenAccept(y -> Bukkit.getScheduler().runTask(plugin, () -> built = y));
        reloadSchematics();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 40L, 40L);
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        for (Run r : new ArrayList<>(runs.values())) {
            // apagado del servidor: se devuelve la entrada a quien sigue conectado
            double cost = r.cost;
            for (Player p : online(r)) {
                if (cost > 0) {
                    plugin.shop().payOffline(p, cost, "mazmorra-devolucion", r.id);
                }
            }
            finish(r, false, true);
        }
    }

    private int instances() {
        return Math.max(1, plugin.getConfig().getInt("mazmorras.instancias", 3));
    }

    private Location center(String id, int slot) {
        int i = Math.max(0, ids().indexOf(id));
        return new Location(world(), i * 256 + 0.5, FLOOR_Y + 1, slot * 256 + 0.5);
    }

    private Location center(Run r) {
        return center(r.id, r.slot);
    }

    /** T4.3: lee los esquemas de esquemas/ (fuera del hilo principal) y guarda su versión. ns reload esquemas. */
    void reloadSchematics() {
        File dir = new File(plugin.getDataFolder(), "esquemas");
        java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            Map<String, String> out = new HashMap<>();
            if (!dir.isDirectory()) {
                dir.mkdirs();
                return out;
            }
            for (String id : ids()) {
                File f = new File(dir, id + ".schem");
                if (f.isFile()) {
                    try {
                        out.put(id, "esquema-" + PackZip.sha1Hex(java.nio.file.Files.readAllBytes(f.toPath())).substring(0, 10));
                    } catch (IOException e) {
                        plugin.getLogger().warning("Esquema " + f.getName() + ": " + e.getMessage());
                    }
                }
            }
            return out;
        }).thenAccept(m -> Bukkit.getScheduler().runTask(plugin, () -> {
            schematics = Map.copyOf(m);
            if (!m.isEmpty()) {
                plugin.getLogger().info("Esquemas de mazmorras: " + m.keySet() + (Schematics.engine() == null
                        ? " (sin FAWE ni WorldEdit: se usa la sala del plugin)" : ""));
            }
        }));
    }

    /** Construye la sala de esa instancia si no está construida o si cambió (sala del plugin o esquema). */
    private void ensureBuilt(String id, int slot) {
        if (built == null) {
            built = new YamlConfiguration();
        }
        String want = schematics.containsKey(id) && Schematics.engine() != null ? schematics.get(id) : "sala-1";
        String path = "instancias." + id + "." + slot;
        String have = built.getString(path, slot == 0 && built.getInt("construidas." + id, 0) == 1 ? "sala-1" : "");
        if (want.equals(have)) {
            return;
        }
        Location c = center(id, slot);
        boolean ok = false;
        if (want.startsWith("esquema-")) {
            try {
                Schematics.paste(new File(new File(plugin.getDataFolder(), "esquemas"), id + ".schem"), c.clone().add(0, -1, 0));
                ok = true;
            } catch (Exception e) {
                plugin.getLogger().warning("No se pudo pegar el esquema de " + id + " (" + e.getMessage() + "); se usa la sala del plugin.");
                want = "sala-1";
                if (want.equals(have)) {
                    return;
                }
            }
        }
        if (!ok) {
            buildRoom(c);
        }
        built.set(path, want);
        String yaml = built.saveToString();
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                java.nio.file.Files.writeString(dataFile.toPath(), yaml);
            } catch (IOException e) {
                plugin.getLogger().warning("No se pudo guardar mazmorras.yml: " + e.getMessage());
            }
        });
        plugin.getLogger().info("Sala de " + id + " (instancia " + slot + ") lista: " + want + " en " + c.getBlockX() + ", " + FLOOR_Y + ", " + c.getBlockZ() + ".");
    }

    private void buildRoom(Location c) {
        World w = world();
        int cx = c.getBlockX();
        int cz = c.getBlockZ();
        for (int x = -HALF - 1; x <= HALF + 1; x++) {
            for (int z = -HALF - 1; z <= HALF + 1; z++) {
                boolean wall = Math.abs(x) == HALF + 1 || Math.abs(z) == HALF + 1;
                Material floor = (Math.floorMod(x + z, 7) == 0) ? Material.MOSS_BLOCK
                        : ((x + z) % 2 == 0 ? Material.DEEPSLATE_TILES : Material.MOSSY_STONE_BRICKS);
                w.getBlockAt(cx + x, FLOOR_Y, cz + z).setType(wall ? Material.DEEPSLATE_BRICKS : floor, false);
                for (int h = 1; h <= HEIGHT; h++) {
                    w.getBlockAt(cx + x, FLOOR_Y + h, cz + z).setType(wall ? Material.DEEPSLATE_BRICKS : Material.AIR, false);
                }
                boolean light = Math.floorMod(x, 5) == 0 && Math.floorMod(z, 5) == 0;
                w.getBlockAt(cx + x, FLOOR_Y + HEIGHT + 1, cz + z).setType(wall ? Material.DEEPSLATE_BRICKS
                        : light ? Material.SHROOMLIGHT : Material.DEEPSLATE_TILES, false);
            }
        }
    }

    private ConfigurationSection cfg(String id) {
        return plugin.getConfig().getConfigurationSection("mazmorras.lista." + id);
    }

    private String name(String id) {
        ConfigurationSection c = cfg(id);
        return c == null ? id : c.getString("nombre", id);
    }

    // ---------------------------------------------------------------- comando

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            plugin.send(sender, "only-players");
            return true;
        }
        if (!enabled() || world() == null) {
            plugin.send(p, "dungeon-closed");
            return true;
        }
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "entrar" -> enter(p, args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "", level(args));
            case "ranking", "pesadilla" -> plugin.nightmare().ranking(p);
            case "unirse" -> join(p, args.length > 1 ? args[1] : "");
            case "empezar" -> {
                Run r = byPlayer.get(p.getUniqueId());
                if (r == null || r.phase != Phase.LOBBY || !r.leader.equals(p.getUniqueId())) {
                    plugin.send(p, "dungeon-not-leader");
                } else {
                    begin(r);
                }
            }
            case "salir" -> {
                Run r = byPlayer.get(p.getUniqueId());
                if (r == null) {
                    plugin.send(p, "dungeon-not-in");
                } else {
                    leave(p, r, true);
                    plugin.send(p, "dungeon-left");
                }
            }
            default -> list(p);
        }
        return true;
    }

    /** "/mazmorra entrar raices 3" o "/mazmorra entrar raices pesadilla 3" → 3; sin nivel → 0 (Normal); inválido → -1. */
    private int level(String[] args) {
        String last = args.length > 2 ? args[args.length - 1].toLowerCase(Locale.ROOT) : "";
        if (last.isEmpty() || last.equals("normal")) {
            return 0;
        }
        int n = switch (last) {
            case "i" -> 1;
            case "ii" -> 2;
            case "iii" -> 3;
            case "iv" -> 4;
            case "v" -> 5;
            default -> {
                try {
                    yield Integer.parseInt(last);
                } catch (NumberFormatException ex) {
                    yield -1;
                }
            }
        };
        return n >= 1 && n <= plugin.nightmare().maxLevel() ? n : -1;
    }

    /** Partida a la que pertenece un monstruo o jefe de mazmorra (o null). */
    Run runOf(Entity e) {
        if (e == null) {
            return null;
        }
        String tag = e.getPersistentDataContainer().get(mobKey, PersistentDataType.STRING);
        return tag == null ? null : runs.get(tag);
    }

    /** T5.8: id del evento que abre esta mazmorra ("" = siempre abierta). */
    private String eventOnly(String id) {
        ConfigurationSection c = cfg(id);
        return c == null ? "" : c.getString("solo-evento", "");
    }

    private double cost(String id, int level) {
        return plugin.nightmare().cost(cfg(id).getDouble("coste", 0), level);
    }

    private void list(Player p) {
        plugin.send(p, "dungeon-header");
        for (String id : ids()) {
            ConfigurationSection c = cfg(id);
            long busy = runs.values().stream().filter(x -> x.id.equals(id)).count();
            String state = busy == 0 ? "libre" : busy >= instances() ? "llena" : (instances() - busy) + " salas libres";
            String event = eventOnly(id);
            if (!event.isEmpty() && plugin.remix() != null && !plugin.remix().open(event)) {
                state = "solo en evento: " + plugin.remix().nextText(event);   // T5.8
            }
            plugin.send(p, "dungeon-line", "id", id, "name", Botanic.MM.stripTags(name(id)),
                    "cost", plugin.shop().money(c.getDouble("coste", 0)),
                    "max", String.valueOf(c.getInt("max-jugadores", 4)), "state", state);
        }
        plugin.send(p, "dungeon-help");
        if (plugin.nightmare().enabled()) {
            Nightmare n = plugin.nightmare();
            plugin.send(p, "nightmare-week", "low", n.affixNames(n.affixes(1)), "mid", n.affixNames(n.affixes(3)),
                    "high", n.affixNames(n.affixes(5)));
        }
    }

    private boolean pay(Player p, String id, double cost) {
        if (cost > 0 && !plugin.shop().withdraw(p, cost, id.contains(":") ? "mazmorra-pesadilla" : "mazmorra", id)) {
            plugin.send(p, "dungeon-no-money", "cost", plugin.shop().money(cost));
            return false;
        }
        return true;
    }

    private void enter(Player p, String id, int level) {
        if (cfg(id) == null) {
            plugin.send(p, "dungeon-unknown");
            return;
        }
        if (level < 0) {
            plugin.send(p, "nightmare-level", "max", String.valueOf(plugin.nightmare().maxLevel()));
            return;
        }
        String event = eventOnly(id);
        if (!event.isEmpty()) {   // T5.8: Ciudad Antigua (Guardián Profundo) solo en su evento y en Normal
            if (plugin.remix() == null || !plugin.remix().open(event)) {
                plugin.send(p, "remix-closed", "name", Botanic.MM.stripTags(name(id)),
                        "when", plugin.remix() == null ? "?" : plugin.remix().nextText(event));
                return;
            }
            if (level > 0) {
                plugin.send(p, "remix-normal-only");
                return;
            }
        }
        if (level > 0) {
            if (!byPlayer.containsKey(p.getUniqueId()) && cooldownLeft(p, id) <= 0) {
                plugin.nightmare().check(p, id, () -> open(p, id, level));   // requisitos en la base de datos
                return;
            }
        }
        open(p, id, level);
    }

    private void open(Player p, String id, int level) {
        if (byPlayer.containsKey(p.getUniqueId())) {
            plugin.send(p, "dungeon-already");
            return;
        }
        long wait = cooldownLeft(p, id);
        if (wait > 0) {
            plugin.send(p, "dungeon-cooldown", "minutes", String.valueOf((wait + 59_999) / 60_000));
            return;
        }
        List<Integer> taken = new ArrayList<>();
        for (Run x : runs.values()) {
            if (x.id.equals(id)) {
                taken.add(x.slot);
            }
        }
        int slot = DungeonRules.freeSlot(taken, instances());
        if (slot < 0) {
            plugin.send(p, "dungeon-busy");
            return;
        }
        double cost = cost(id, level);
        if (!pay(p, level > 0 ? id + ":" + level : id, cost)) {
            return;
        }
        Run r = new Run(id, p.getUniqueId());
        r.slot = slot;
        r.level = level;
        r.cost = cost;
        r.week = Nightmare.week();
        r.affixes = level > 0 ? List.copyOf(plugin.nightmare().affixes(level)) : List.of();
        int lobby = Math.max(0, plugin.getConfig().getInt("mazmorras.espera-segundos", 20));
        r.startsAt = System.currentTimeMillis() + lobby * 1000L;
        r.players.add(p.getUniqueId());
        runs.put(r.key(), r);
        byPlayer.put(p.getUniqueId(), r);
        plugin.send(p, "dungeon-lobby", "name", Botanic.MM.stripTags(name(id)), "seconds", String.valueOf(lobby),
                "leader", p.getName());
        if (level > 0) {
            plugin.send(p, "nightmare-lobby", "level", Nightmare.roman(level), "affixes", plugin.nightmare().affixNames(r.affixes),
                    "cost", plugin.shop().money(cost));
        }
        for (Player o : p.getWorld().getPlayers()) {
            if (o != p && o.getLocation().distanceSquared(p.getLocation()) < 64 * 64) {
                plugin.send(o, "dungeon-invite", "name", Botanic.MM.stripTags(name(id)), "leader", p.getName());
            }
        }
        if (lobby == 0) {
            begin(r);
        }
    }

    private void join(Player p, String leaderName) {
        Player leader = Bukkit.getPlayerExact(leaderName);
        Run r = leader == null ? null : byPlayer.get(leader.getUniqueId());
        if (r == null || r.phase != Phase.LOBBY) {
            plugin.send(p, "dungeon-no-lobby");
            return;
        }
        if (r.level > 0 && !byPlayer.containsKey(p.getUniqueId())) {
            plugin.nightmare().check(p, r.id, () -> joinChecked(p, r));
            return;
        }
        joinChecked(p, r);
    }

    private void joinChecked(Player p, Run r) {
        if (r.phase != Phase.LOBBY || !runs.containsKey(r.key()) || runs.get(r.key()) != r) {
            plugin.send(p, "dungeon-no-lobby");
            return;
        }
        if (byPlayer.containsKey(p.getUniqueId())) {
            plugin.send(p, "dungeon-already");
            return;
        }
        long wait = cooldownLeft(p, r.id);
        if (wait > 0) {
            plugin.send(p, "dungeon-cooldown", "minutes", String.valueOf((wait + 59_999) / 60_000));
            return;
        }
        if (r.players.size() >= cfg(r.id).getInt("max-jugadores", 4)) {
            plugin.send(p, "dungeon-full");
            return;
        }
        if (!pay(p, r.level > 0 ? r.id + ":" + r.level : r.id, r.cost)) {
            return;
        }
        r.players.add(p.getUniqueId());
        byPlayer.put(p.getUniqueId(), r);
        for (Player o : online(r)) {
            plugin.send(o, "dungeon-joined", "player", p.getName(), "count", String.valueOf(r.players.size()));
        }
    }

    private List<Player> online(Run r) {
        List<Player> list = new ArrayList<>();
        for (UUID id : r.players) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                list.add(p);
            }
        }
        return list;
    }

    private void begin(Run r) {
        if (r.phase != Phase.LOBBY) {
            return;
        }
        ensureBuilt(r.id, r.slot);
        r.phase = Phase.FIGHT;
        r.began = System.currentTimeMillis();
        for (UUID id : r.players) {
            r.deaths.put(id, 0);
        }
        r.endsAt = System.currentTimeMillis() + Math.max(1, cfg(r.id).getInt("tiempo-minutos", 15)) * 60_000L;
        r.nextWaveAt = System.currentTimeMillis() + 5000;
        Location c = center(r);
        for (Player p : online(r)) {
            plugin.cancelTrip(p.getUniqueId());
            p.teleportAsync(c.clone().add(ThreadLocalRandom.current().nextInt(-3, 4), 0, ThreadLocalRandom.current().nextInt(-3, 4)))
                    .thenAccept(ok -> {
                        if (ok) {
                            plugin.send(p, "dungeon-start", "name", Botanic.MM.stripTags(name(r.id)),
                                    "minutes", String.valueOf(cfg(r.id).getInt("tiempo-minutos", 15)));
                        }
                    });
        }
    }

    private void tick() {
        long now = System.currentTimeMillis();
        for (Run r : new ArrayList<>(runs.values())) {
            if (r.phase == Phase.LOBBY) {
                if (online(r).isEmpty()) {
                    finish(r, false, true);
                } else if (now >= r.startsAt) {
                    begin(r);
                }
                continue;
            }
            if (r.phase != Phase.FIGHT && r.phase != Phase.PUZZLE) {
                continue;
            }
            if (online(r).isEmpty()) {
                finish(r, false, false);
                continue;
            }
            if (now >= r.endsAt) {
                for (Player p : online(r)) {
                    plugin.send(p, "dungeon-timeout");
                }
                finish(r, false, false);
                continue;
            }
            plugin.nightmare().pulse(r, online(r));
            if (r.bossUp || r.phase == Phase.PUZZLE) {
                continue;
            }
            r.mobs.removeIf(id -> {
                Entity e = Bukkit.getEntity(id);
                return e == null || !e.isValid() || e.isDead();
            });
            if (!r.mobs.isEmpty()) {
                // un monstruo que cayó fuera de la sala vuelve al centro
                for (UUID id : r.mobs) {
                    Entity e = Bukkit.getEntity(id);
                    if (e != null && e.getLocation().getY() < FLOOR_Y - 5) {
                        e.teleport(center(r));
                    }
                }
                continue;
            }
            if (now < r.nextWaveAt) {
                continue;
            }
            int waves = Math.max(0, cfg(r.id).getInt("oleadas", 3));
            if (r.wave < waves) {
                r.wave++;
                spawnWave(r);
                r.nextWaveAt = now + 4000;
            } else if (!r.puzzleDone && puzzleOn(r.id)) {
                startPuzzle(r);
            } else {
                spawnBoss(r);
            }
        }
    }

    private void spawnWave(Run r) {
        ConfigurationSection c = cfg(r.id);
        List<String> types = c.getStringList("monstruos");
        if (types.isEmpty()) {
            types = List.of("zombie", "skeleton", "spider");
        }
        int count = Math.min(r.affixes.contains("ENJAMBRE") ? 45 : 30, plugin.nightmare().waveSize(r, c.getInt("por-oleada", 4) + r.wave * 2 + (r.players.size() - 1) * 2));
        Location center = center(r);
        World w = center.getWorld();
        for (int i = 0; i < count; i++) {
            String type = types.get(ThreadLocalRandom.current().nextInt(types.size())).toLowerCase(Locale.ROOT);
            EntityType t = Registry.ENTITY_TYPE.get(NamespacedKey.minecraft(type));
            if (t == null || t.getEntityClass() == null || !LivingEntity.class.isAssignableFrom(t.getEntityClass())) {
                continue;
            }
            double angle = ThreadLocalRandom.current().nextDouble(Math.PI * 2);
            Location at = center.clone().add(Math.cos(angle) * (HALF - 3), 0, Math.sin(angle) * (HALF - 3));
            if (!at.getBlock().isPassable() || !at.clone().add(0, 1, 0).getBlock().isPassable()) {
                at = center.clone();   // con un esquema, el anillo puede tener paredes
            }
            Entity e = w.spawnEntity(at, t);
            e.getPersistentDataContainer().set(mobKey, PersistentDataType.STRING, r.key());
            e.setPersistent(false);
            r.mobs.add(e.getUniqueId());
            if (e instanceof LivingEntity le) {
                plugin.nightmare().buff(r, le);
                power(r, le, r.wave);
            }
            if (e instanceof Mob m) {
                List<Player> ps = online(r);
                if (!ps.isEmpty()) {
                    m.setTarget(ps.get(ThreadLocalRandom.current().nextInt(ps.size())));
                }
            }
        }
        for (Player p : online(r)) {
            plugin.send(p, "dungeon-wave", "wave", String.valueOf(r.wave),
                    "waves", String.valueOf(cfg(r.id).getInt("oleadas", 3)), "count", String.valueOf(r.mobs.size()));
        }
    }

    private void spawnBoss(Run r) {
        String boss = cfg(r.id).getString("jefe", "");
        r.bossUp = true;
        Bosses.Active a = boss.isEmpty() ? null
                : plugin.bosses().spawn(boss, center(r), defeated -> finish(r, defeated, false));
        if (a == null) {
            // sin jefe configurado (o no válido): basta con pasar las oleadas
            finish(r, true, false);
            return;
        }
        a.entity.getPersistentDataContainer().set(mobKey, PersistentDataType.STRING, r.key());
        plugin.nightmare().buff(r, a.entity);
        scale(a.entity, diff(r, "jefe-vida", 1.0), diff(r, "jefe-dano", 1.0));   // jefes más duros por mazmorra
        for (Player p : online(r)) {
            plugin.send(p, "dungeon-boss", "boss", Botanic.MM.stripTags(plugin.getConfig().getString("jefes." + boss + ".nombre", boss)));
        }
    }

    /** Termina una partida. {@code quiet}: sin mensajes (apagado o grupo vacío en la espera). */
    private void finish(Run r, boolean won, boolean quiet) {
        if (r.phase == Phase.DONE) {
            return;
        }
        boolean started = r.phase != Phase.LOBBY;
        r.phase = Phase.DONE;
        runs.remove(r.key());
        restorePuzzle(r);
        World w = world();
        if (w != null) {
            for (Entity e : w.getEntities()) {
                String tag = e.getPersistentDataContainer().get(mobKey, PersistentDataType.STRING);
                if (r.key().equals(tag) || (e.getPersistentDataContainer().has(plugin.bosses().minionKey())
                        && e.getLocation().distanceSquared(center(r)) < 60 * 60)) {
                    e.remove();
                }
            }
        }
        if (started && !quiet) {
            long now = System.currentTimeMillis();
            for (UUID id : r.players) {
                cooldowns.put(id + ":" + r.id, now);
            }
            plugin.nightmare().record(r, won);   // T4.4: dungeon_runs (también Normal: es el requisito de Pesadilla)
        }
        ConfigurationSection c = cfg(r.id);
        List<Player> ps = online(r);
        if (won && started && c != null) {
            int deaths = r.deaths.values().stream().mapToInt(Integer::intValue).sum();
            r.grade = DungeonPowerRules.grade(System.currentTimeMillis() - r.began, c.getLong("tiempo-minutos", 15) * 60_000L,
                    deaths, Math.max(r.players.size(), r.deaths.size()));
        }
        for (Player p : ps) {
            byPlayer.remove(p.getUniqueId());
            if (!quiet) {
                if (won && c != null && r.level > 0) {
                    plugin.nightmare().claim(p, ok -> {
                        if (!p.isOnline()) {
                            return;
                        }
                        if (ok) {
                            reward(p, r, c, plugin.nightmare().rewardFactor(r.level));
                        } else {
                            plugin.send(p, "nightmare-cap", "max", String.valueOf(plugin.getConfig().getInt("mazmorras.pesadilla.max-corridas-con-premio", 12)));
                        }
                    });
                } else if (won && c != null) {
                    reward(p, r, c, 1.0);
                } else {
                    plugin.send(p, "dungeon-lost", "name", Botanic.MM.stripTags(name(r.id)));
                }
            }
            if (isDungeonWorld(p.getWorld())) {
                if (quiet) {
                    p.teleport(plugin.spawn());
                } else {
                    Bukkit.getScheduler().runTaskLater(plugin, () -> {
                        if (p.isOnline() && isDungeonWorld(p.getWorld()) && !byPlayer.containsKey(p.getUniqueId())) {
                            p.teleportAsync(plugin.spawn());
                        }
                    }, won ? 100L : 20L);
                }
            }
        }
        for (UUID id : r.players) {
            byPlayer.remove(id);
        }
    }

    private void reward(Player p, Run r, ConfigurationSection c, double factor) {
        ConfigurationSection g = plugin.getConfig().getConfigurationSection("mazmorras.notas." + r.grade);
        double gradeFactor = g == null ? 1.0 : g.getDouble("premio", 1.0);
        factor *= gradeFactor;
        double money = c.getDouble("premio.dinero", 0) * factor;
        if (money > 0) {
            plugin.shop().pay(p, money, "mazmorra", r.id);
        }
        ConfigurationSection keys = c.getConfigurationSection("premio.llaves");
        if (keys != null) {
            for (String crate : keys.getKeys(false)) {
                plugin.crates().giveKeys(p.getUniqueId(), crate, keys.getInt(crate));
            }
        }
        plugin.progress().seasonPoints(p, 15);
        if (plugin.pass() != null) {
            plugin.pass().xp(p, r.level > 0 ? "mazmorra-pesadilla" : "mazmorra-normal");   // T5.6
        }
        if (plugin.social() != null) {
            plugin.social().milestone(p, "dungeon");   // T3.7: hito de mentoría
        }
        if (r.level > 0 && plugin.relics() != null) {
            plugin.relics().roll(p, "pesadilla", r.level);   // Reliquias: más probables en niveles altos
        }
        ConfigurationSection ess = c.getConfigurationSection("premio.esencias");
        if (ess != null) {
            for (String k : ess.getKeys(false)) {
                plugin.items().giveEssence(p, k, Math.max(1, (int) Math.round(ess.getInt(k) * gradeFactor)));
            }
        }
        List<String> loot = rollLoot(p, r, c, g == null ? 0 : g.getInt("tiradas-extra", 0));
        String title = c.getString("premio.titulo", "");
        if (!title.isEmpty() && plugin.titles() != null) {
            plugin.titles().award(p, title, plugin.titles().name(title));   // T5.8: botín cosmético (título)
        }
        plugin.send(p, "dungeon-won", "name", Botanic.MM.stripTags(name(r.id)), "money", plugin.shop().money(money));
        plugin.send(p, "dungeon-grade", "grade", r.grade, "elites", String.valueOf(r.elites),
                "loot", loot.isEmpty() ? "—" : String.join(", ", loot));
    }

    // ---------------------------------------------------------------- dificultad y botín

    /** Valor de dificultad: el de la mazmorra (lista.<id>.dificultad) o el general (mazmorras.dificultad). */
    private double diff(Run r, String key, double def) {
        ConfigurationSection c = cfg(r.id);
        double general = plugin.getConfig().getDouble("mazmorras.dificultad." + key, def);
        return c == null ? general : c.getDouble("dificultad." + key, general);
    }

    private static void scale(LivingEntity le, double health, double damage) {
        org.bukkit.attribute.AttributeInstance max = le.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
        if (max != null && health != 1.0) {
            max.setBaseValue(Math.max(1, max.getBaseValue() * health));
            le.setHealth(max.getValue());
        }
        org.bukkit.attribute.AttributeInstance atk = le.getAttribute(org.bukkit.attribute.Attribute.ATTACK_DAMAGE);
        if (atk != null && damage != 1.0) {
            atk.setBaseValue(Math.max(0, atk.getBaseValue() * damage));
        }
    }

    /** Monstruos de oleada: más vida y daño en cada oleada, armadura según la mazmorra y, a veces, un élite. */
    private void power(Run r, LivingEntity le, int wave) {
        scale(le, DungeonPowerRules.scale(diff(r, "vida", 1.0), diff(r, "vida-por-oleada", 0.0), wave),
                DungeonPowerRules.scale(diff(r, "dano", 1.0), diff(r, "dano-por-oleada", 0.0), wave));
        ConfigurationSection c = cfg(r.id);
        String armor = c == null ? "" : c.getString("dificultad.armadura", plugin.getConfig().getString("mazmorras.dificultad.armadura", ""));
        org.bukkit.inventory.EntityEquipment eq = le.getEquipment();
        if (eq != null && armor != null && !armor.isBlank()) {
            String t = armor.toUpperCase(Locale.ROOT);
            setArmor(eq, Material.matchMaterial(t + "_HELMET"), org.bukkit.inventory.EquipmentSlot.HEAD);
            setArmor(eq, Material.matchMaterial(t + "_CHESTPLATE"), org.bukkit.inventory.EquipmentSlot.CHEST);
            setArmor(eq, Material.matchMaterial(t + "_LEGGINGS"), org.bukkit.inventory.EquipmentSlot.LEGS);
            setArmor(eq, Material.matchMaterial(t + "_BOOTS"), org.bukkit.inventory.EquipmentSlot.FEET);
        }
        if (ThreadLocalRandom.current().nextDouble() < diff(r, "elite.probabilidad", 0.0)) {
            le.getPersistentDataContainer().set(eliteKey, PersistentDataType.BYTE, (byte) 1);
            scale(le, diff(r, "elite.vida", 2.0), diff(r, "elite.dano", 1.5));
            le.customName(Botanic.MM.deserialize(plugin.getConfig().getString("mazmorras.dificultad.elite.nombre", "<gold><bold>Élite</bold></gold>")));
            le.setCustomNameVisible(true);
            le.setGlowing(true);
            le.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.SPEED, org.bukkit.potion.PotionEffect.INFINITE_DURATION, 0, false, false));
            le.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.RESISTANCE, org.bukkit.potion.PotionEffect.INFINITE_DURATION, 0, false, false));
            if (eq != null) {
                eq.setItemInMainHand(new org.bukkit.inventory.ItemStack(le instanceof org.bukkit.entity.AbstractSkeleton ? Material.BOW : Material.IRON_SWORD));
                eq.setItemInMainHandDropChance(0f);
            }
        }
    }

    private static void setArmor(org.bukkit.inventory.EntityEquipment eq, Material m, org.bukkit.inventory.EquipmentSlot slot) {
        if (m == null) {
            return;
        }
        org.bukkit.inventory.ItemStack cur = eq.getItem(slot);
        if (cur == null || cur.getType().isAir()) {
            eq.setItem(slot, new org.bukkit.inventory.ItemStack(m));
            eq.setDropChance(slot, 0f);
        }
    }

    /**
     * Botín extra: lista.<id>.botin.tiradas tiradas (+ las de la nota + una por élite, con tope) en lista.<id>.botin.tabla.
     * Cada entrada: "material min-max peso", "llave:<caja> n peso" o "esencia:<tipo> min-max peso".
     */
    private List<String> rollLoot(Player p, Run r, ConfigurationSection c, int gradeExtra) {
        List<String> got = new ArrayList<>();
        List<DungeonPowerRules.Loot> table = new ArrayList<>();
        for (String line : c.getStringList("botin.tabla")) {
            String[] a = line.trim().split("\\s+");
            if (a.length >= 3) {
                try {
                    table.add(new DungeonPowerRules.Loot(a[0] + " " + a[1], Integer.parseInt(a[2])));
                } catch (NumberFormatException ignored) {
                    plugin.getLogger().warning("Botín de mazmorra no válido en " + r.id + ": " + line);
                }
            }
        }
        int n = DungeonPowerRules.rolls(c.getInt("botin.tiradas", 0), gradeExtra, r.elites,
                plugin.getConfig().getInt("mazmorras.dificultad.elite.tiradas-maximas", 3));
        for (int i = 0; i < n; i++) {
            DungeonPowerRules.Loot l = DungeonPowerRules.roll(table, ThreadLocalRandom.current());
            if (l == null) {
                break;
            }
            String[] a = l.what().split(" ");
            int amount = amount(a[1]);
            if (a[0].startsWith("llave:")) {
                plugin.crates().giveKeys(p.getUniqueId(), a[0].substring(6), amount);
                got.add(amount + " llave " + a[0].substring(6));
            } else if (a[0].startsWith("esencia:")) {
                plugin.items().giveEssence(p, a[0].substring(8), amount);
                got.add(amount + " esencia " + a[0].substring(8));
            } else {
                Material m = Material.matchMaterial(a[0]);
                if (m != null && m.isItem()) {
                    plugin.items().give(p, new org.bukkit.inventory.ItemStack(m, Math.min(amount, m.getMaxStackSize())));
                    got.add(amount + " " + m.getKey().getKey().replace('_', ' '));
                }
            }
        }
        return got;
    }

    private static int amount(String range) {
        try {
            int dash = range.indexOf('-');
            if (dash < 0) {
                return Math.max(1, Integer.parseInt(range));
            }
            int lo = Integer.parseInt(range.substring(0, dash));
            int hi = Integer.parseInt(range.substring(dash + 1));
            return Math.max(1, ThreadLocalRandom.current().nextInt(Math.min(lo, hi), Math.max(lo, hi) + 1));
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    private void leave(Player p, Run r, boolean teleport) {
        r.players.remove(p.getUniqueId());
        byPlayer.remove(p.getUniqueId());
        if (teleport && isDungeonWorld(p.getWorld())) {
            p.teleportAsync(plugin.spawn());
        }
        if (r.players.isEmpty()) {
            finish(r, false, r.phase == Phase.LOBBY);
        }
    }

    private long cooldownLeft(Player p, String id) {
        ConfigurationSection c = cfg(id);
        long ms = c == null ? 0 : (long) (c.getDouble("espera-minutos", 0) * 60_000L);
        return DungeonRules.cooldownLeft(cooldowns.getOrDefault(p.getUniqueId() + ":" + id, 0L), ms, System.currentTimeMillis());
    }

    // ---------------------------------------------------------------- puzle (T4.3)

    private boolean puzzleOn(String id) {
        ConfigurationSection c = cfg(id);
        return plugin.getConfig().getBoolean("mazmorras.puzle.activado", true) && (c == null || c.getBoolean("puzle", true));
    }

    private void startPuzzle(Run r) {
        int n = Math.max(2, Math.min(PIECES.length, plugin.getConfig().getInt("mazmorras.puzle.piezas", 4)));
        r.phase = Phase.PUZZLE;
        r.sequence = DungeonRules.sequence(n, ThreadLocalRandom.current());
        r.progress = 0;
        Location c = center(r);
        for (int i = 0; i < n; i++) {
            double angle = Math.PI * 2 * i / n;
            Location at = c.clone().add(Math.round(Math.cos(angle) * 6), 0, Math.round(Math.sin(angle) * 6)).getBlock().getLocation();
            r.original.put(at, at.getBlock().getBlockData());
            at.getBlock().setType(PIECES[i], false);
            r.pieces.add(at);
        }
        announcePuzzle(r);
    }

    private void announcePuzzle(Run r) {
        List<String> names = new ArrayList<>();
        for (int i : r.sequence) {
            names.add(PIECE_NAMES[i]);
        }
        String order = String.join(" <gray>→</gray> ", names);
        for (Player p : online(r)) {
            plugin.send(p, "dungeon-puzzle");
            p.sendMessage(Botanic.MM.deserialize("<gray>Orden: " + order));
            p.showTitle(net.kyori.adventure.title.Title.title(Botanic.MM.deserialize("<gold>Puzle"), Botanic.MM.deserialize(order)));
        }
    }

    private void restorePuzzle(Run r) {
        for (Map.Entry<Location, org.bukkit.block.data.BlockData> e : r.original.entrySet()) {
            e.getKey().getBlock().setBlockData(e.getValue(), false);
        }
        r.original.clear();
        r.pieces.clear();
    }

    @EventHandler(ignoreCancelled = false)
    public void onPuzzle(org.bukkit.event.player.PlayerInteractEvent e) {
        if (e.getClickedBlock() == null || e.getHand() != org.bukkit.inventory.EquipmentSlot.HAND) {
            return;
        }
        Run r = byPlayer.get(e.getPlayer().getUniqueId());
        if (r == null || r.phase != Phase.PUZZLE) {
            return;
        }
        int piece = r.pieces.indexOf(e.getClickedBlock().getLocation());
        if (piece < 0) {
            return;
        }
        e.setCancelled(true);
        DungeonRules.Click res = DungeonRules.click(r.sequence, r.progress, piece);
        Location at = e.getClickedBlock().getLocation().add(0.5, 1.2, 0.5);
        switch (res) {
            case RIGHT -> {
                r.progress++;
                at.getWorld().spawnParticle(org.bukkit.Particle.HAPPY_VILLAGER, at, 12, 0.3, 0.3, 0.3);
                at.getWorld().playSound(at, org.bukkit.Sound.BLOCK_NOTE_BLOCK_CHIME, 1f, 0.8f + 0.2f * r.progress);
            }
            case WRONG -> {
                r.progress = 0;
                at.getWorld().spawnParticle(org.bukkit.Particle.ANGRY_VILLAGER, at, 6, 0.3, 0.3, 0.3);
                at.getWorld().playSound(at, org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 1f, 0.5f);
                for (Player p : online(r)) {
                    plugin.send(p, "dungeon-puzzle-wrong");
                }
                announcePuzzle(r);
            }
            case DONE -> {
                r.puzzleDone = true;
                restorePuzzle(r);
                r.phase = Phase.FIGHT;
                r.nextWaveAt = System.currentTimeMillis() + 2000;
                for (Player p : online(r)) {
                    plugin.send(p, "dungeon-puzzle-done");
                }
            }
        }
    }

    boolean inRun(Player p) {
        return byPlayer.containsKey(p.getUniqueId());
    }

    // ---------------------------------------------------------------- eventos

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        Run r = byPlayer.get(e.getEntity().getUniqueId());
        if (r != null && (r.phase == Phase.FIGHT || r.phase == Phase.PUZZLE)) {
            plugin.send(e.getEntity(), "dungeon-dead");
            r.deaths.merge(e.getEntity().getUniqueId(), 1, Integer::sum);
            if (r.level > 0) {
                long cents = plugin.nightmare().punish(e.getEntity(), r.id);
                r.lost.merge(e.getEntity().getUniqueId(), cents, Long::sum);
            }
            leave(e.getEntity(), r, false);
        }
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        if (isDungeonWorld(e.getRespawnLocation().getWorld()) || isDungeonWorld(e.getPlayer().getWorld())) {
            e.setRespawnLocation(plugin.spawn());
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Run r = byPlayer.get(e.getPlayer().getUniqueId());
        if (r != null) {
            leave(e.getPlayer(), r, false);
        }
    }

    /** Quien entra al servidor dentro del mundo de mazmorras sin partida vuelve al spawn. */
    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (isDungeonWorld(p.getWorld()) && !inRun(p)) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (p.isOnline() && isDungeonWorld(p.getWorld())) {
                    p.teleportAsync(plugin.spawn());
                }
            });
        }
    }

    /** Solo se entra al mundo de mazmorras con una partida en curso (el staff puede entrar siempre). */
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onTeleport(PlayerTeleportEvent e) {
        if (e.getTo() == null || !isDungeonWorld(e.getTo().getWorld()) || isDungeonWorld(e.getFrom().getWorld())) {
            return;
        }
        Run r = byPlayer.get(e.getPlayer().getUniqueId());
        if ((r == null || (r.phase != Phase.FIGHT && r.phase != Phase.PUZZLE)) && !e.getPlayer().hasPermission("networksurvival.admin")) {
            e.setCancelled(true);
            plugin.send(e.getPlayer(), "dungeon-no-entry");
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (isDungeonWorld(e.getBlock().getWorld()) && !e.getPlayer().hasPermission("networksurvival.admin")) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (isDungeonWorld(e.getBlock().getWorld()) && !e.getPlayer().hasPermission("networksurvival.admin")) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        if (isDungeonWorld(e.getEntity().getWorld())) {
            e.blockList().clear();
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onSpawn(CreatureSpawnEvent e) {
        if (isDungeonWorld(e.getLocation().getWorld()) && e.getSpawnReason() == CreatureSpawnEvent.SpawnReason.NATURAL) {
            e.setCancelled(true);
        }
    }

    /** Los monstruos de mazmorra no sueltan objetos (el premio llega al final). */
    @EventHandler
    public void onMobDeath(EntityDeathEvent e) {
        if (e.getEntity().getPersistentDataContainer().has(mobKey) && !plugin.bosses().isBoss(e.getEntity())) {
            e.getDrops().clear();
            if (e.getEntity().getPersistentDataContainer().has(eliteKey)) {
                Run r = runs.get(e.getEntity().getPersistentDataContainer().get(mobKey, PersistentDataType.STRING));
                if (r != null) {
                    r.elites++;
                }
            }
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return filter(List.of("entrar", "unirse", "empezar", "salir", "ranking"), args[0]);
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("entrar")) {
            return filter(ids(), args[1]);
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("entrar")) {
            return filter(List.of("normal", "1", "2", "3", "4", "5"), args[2]);
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("unirse")) {
            List<String> names = new ArrayList<>();
            for (Run r : runs.values()) {
                if (r.phase == Phase.LOBBY) {
                    Player l = Bukkit.getPlayer(r.leader);
                    if (l != null) {
                        names.add(l.getName());
                    }
                }
            }
            return filter(names, args[1]);
        }
        return List.of();
    }

    private static List<String> filter(List<String> list, String prefix) {
        String p = prefix.toLowerCase(Locale.ROOT);
        return list.stream().filter(s -> s.toLowerCase(Locale.ROOT).startsWith(p)).toList();
    }
}
