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
 */
final class Dungeons implements Listener, TabExecutor {

    private static final int HALF = 20;      // sala de 41x41
    private static final int HEIGHT = 9;
    private static final int FLOOR_Y = 64;

    enum Phase { LOBBY, FIGHT, DONE }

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

        Run(String id, UUID leader) {
            this.id = id;
            this.leader = leader;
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
    private final File dataFile;
    private final Map<String, Run> runs = new HashMap<>();          // mazmorra → partida
    private final Map<UUID, Run> byPlayer = new HashMap<>();
    private BukkitTask task;

    Dungeons(NetworkSurvival plugin) {
        this.plugin = plugin;
        this.mobKey = new NamespacedKey(plugin, "dungeon");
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
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 40L, 40L);
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        for (Run r : new ArrayList<>(runs.values())) {
            // apagado del servidor: se devuelve la entrada a quien sigue conectado
            ConfigurationSection c = cfg(r.id);
            double cost = c == null ? 0 : c.getDouble("coste", 0);
            for (Player p : online(r)) {
                if (cost > 0) {
                    plugin.shop().payOffline(p, cost, "mazmorra-devolucion", r.id);
                }
            }
            finish(r, false, true);
        }
    }

    private Location center(String id) {
        int i = Math.max(0, ids().indexOf(id));
        return new Location(world(), i * 256 + 0.5, FLOOR_Y + 1, 0.5);
    }

    /** Construye la sala si no está construida (o si cambió la versión de la sala). */
    private void ensureBuilt(String id) {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(dataFile);
        int version = 1;
        if (y.getInt("construidas." + id, 0) == version) {
            return;
        }
        World w = world();
        Location c = center(id);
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
        y.set("construidas." + id, version);
        try {
            y.save(dataFile);
        } catch (IOException e) {
            plugin.getLogger().warning("No se pudo guardar mazmorras.yml: " + e.getMessage());
        }
        plugin.getLogger().info("Sala de la mazmorra " + id + " construida en " + cx + ", " + FLOOR_Y + ", " + cz + ".");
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
            case "entrar" -> enter(p, args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "");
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

    private void list(Player p) {
        plugin.send(p, "dungeon-header");
        for (String id : ids()) {
            ConfigurationSection c = cfg(id);
            Run r = runs.get(id);
            String state = r == null ? "libre" : r.phase == Phase.LOBBY ? "esperando grupo" : "ocupada";
            plugin.send(p, "dungeon-line", "id", id, "name", Botanic.MM.stripTags(name(id)),
                    "cost", plugin.shop().money(c.getDouble("coste", 0)),
                    "max", String.valueOf(c.getInt("max-jugadores", 4)), "state", state);
        }
        plugin.send(p, "dungeon-help");
    }

    private boolean pay(Player p, String id) {
        double cost = cfg(id).getDouble("coste", 0);
        if (cost > 0 && !plugin.shop().withdraw(p, cost, "mazmorra", id)) {
            plugin.send(p, "dungeon-no-money", "cost", plugin.shop().money(cost));
            return false;
        }
        return true;
    }

    private void enter(Player p, String id) {
        if (cfg(id) == null) {
            plugin.send(p, "dungeon-unknown");
            return;
        }
        if (byPlayer.containsKey(p.getUniqueId())) {
            plugin.send(p, "dungeon-already");
            return;
        }
        if (runs.containsKey(id)) {
            plugin.send(p, "dungeon-busy");
            return;
        }
        if (!pay(p, id)) {
            return;
        }
        Run r = new Run(id, p.getUniqueId());
        int lobby = Math.max(0, plugin.getConfig().getInt("mazmorras.espera-segundos", 20));
        r.startsAt = System.currentTimeMillis() + lobby * 1000L;
        r.players.add(p.getUniqueId());
        runs.put(id, r);
        byPlayer.put(p.getUniqueId(), r);
        plugin.send(p, "dungeon-lobby", "name", Botanic.MM.stripTags(name(id)), "seconds", String.valueOf(lobby),
                "leader", p.getName());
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
        if (byPlayer.containsKey(p.getUniqueId())) {
            plugin.send(p, "dungeon-already");
            return;
        }
        if (r.players.size() >= cfg(r.id).getInt("max-jugadores", 4)) {
            plugin.send(p, "dungeon-full");
            return;
        }
        if (!pay(p, r.id)) {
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
        ensureBuilt(r.id);
        r.phase = Phase.FIGHT;
        r.endsAt = System.currentTimeMillis() + Math.max(1, cfg(r.id).getInt("tiempo-minutos", 15)) * 60_000L;
        r.nextWaveAt = System.currentTimeMillis() + 5000;
        Location c = center(r.id);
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
            if (r.phase != Phase.FIGHT) {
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
            if (r.bossUp) {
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
                        e.teleport(center(r.id));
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
        int count = Math.min(30, c.getInt("por-oleada", 4) + r.wave * 2 + (r.players.size() - 1) * 2);
        Location center = center(r.id);
        World w = center.getWorld();
        for (int i = 0; i < count; i++) {
            String type = types.get(ThreadLocalRandom.current().nextInt(types.size())).toLowerCase(Locale.ROOT);
            EntityType t = Registry.ENTITY_TYPE.get(NamespacedKey.minecraft(type));
            if (t == null || t.getEntityClass() == null || !LivingEntity.class.isAssignableFrom(t.getEntityClass())) {
                continue;
            }
            double angle = ThreadLocalRandom.current().nextDouble(Math.PI * 2);
            Location at = center.clone().add(Math.cos(angle) * (HALF - 3), 0, Math.sin(angle) * (HALF - 3));
            Entity e = w.spawnEntity(at, t);
            e.getPersistentDataContainer().set(mobKey, PersistentDataType.STRING, r.id);
            e.setPersistent(false);
            r.mobs.add(e.getUniqueId());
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
                : plugin.bosses().spawn(boss, center(r.id), defeated -> finish(r, defeated, false));
        if (a == null) {
            // sin jefe configurado (o no válido): basta con pasar las oleadas
            finish(r, true, false);
            return;
        }
        a.entity.getPersistentDataContainer().set(mobKey, PersistentDataType.STRING, r.id);
        for (Player p : online(r)) {
            plugin.send(p, "dungeon-boss", "boss", Botanic.MM.stripTags(plugin.getConfig().getString("jefes." + boss + ".nombre", boss)));
        }
    }

    /** Termina una partida. {@code quiet}: sin mensajes (apagado o grupo vacío en la espera). */
    private void finish(Run r, boolean won, boolean quiet) {
        if (r.phase == Phase.DONE) {
            return;
        }
        r.phase = Phase.DONE;
        runs.remove(r.id);
        World w = world();
        if (w != null) {
            for (Entity e : w.getEntities()) {
                String tag = e.getPersistentDataContainer().get(mobKey, PersistentDataType.STRING);
                if (r.id.equals(tag) || (e.getPersistentDataContainer().has(plugin.bosses().minionKey())
                        && e.getLocation().distanceSquared(center(r.id)) < 60 * 60)) {
                    e.remove();
                }
            }
        }
        ConfigurationSection c = cfg(r.id);
        List<Player> ps = online(r);
        for (Player p : ps) {
            byPlayer.remove(p.getUniqueId());
            if (!quiet) {
                if (won && c != null) {
                    double money = c.getDouble("premio.dinero", 0);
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
                    if (plugin.social() != null) {
                        plugin.social().milestone(p, "dungeon");   // T3.7: hito de mentoría
                    }
                    ConfigurationSection ess = c.getConfigurationSection("premio.esencias");
                    if (ess != null) {
                        for (String k : ess.getKeys(false)) {
                            plugin.items().giveEssence(p, k, ess.getInt(k));
                        }
                    }
                    plugin.send(p, "dungeon-won", "name", Botanic.MM.stripTags(name(r.id)), "money", plugin.shop().money(money));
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

    boolean inRun(Player p) {
        return byPlayer.containsKey(p.getUniqueId());
    }

    // ---------------------------------------------------------------- eventos

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        Run r = byPlayer.get(e.getEntity().getUniqueId());
        if (r != null && r.phase == Phase.FIGHT) {
            plugin.send(e.getEntity(), "dungeon-dead");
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
        if ((r == null || r.phase != Phase.FIGHT) && !e.getPlayer().hasPermission("networksurvival.admin")) {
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
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return filter(List.of("entrar", "unirse", "empezar", "salir"), args[0]);
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("entrar")) {
            return filter(ids(), args[1]);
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
