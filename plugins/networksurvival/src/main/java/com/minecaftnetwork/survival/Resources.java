package com.minecaftnetwork.survival;

import org.bukkit.Bukkit;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.WorldCreator;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Stream;

/**
 * Botanic Worlds: mundo de recursos que se reinicia solo.
 *
 * <p>Un mundo normal aparte (por defecto "recursos") para minar y talar sin estropear el mundo principal. Cada
 * {@code recursos.dias} días: aviso a los jugadores, los que estén dentro vuelven al spawn, el mundo se descarga, su
 * carpeta se mueve a recursos-viejos/ (se guardan las últimas {@code recursos.copias}) y se crea uno nuevo con otra
 * semilla. En el mundo de recursos no se puede reclamar terreno (VillageGuard lo bloquea).
 *
 * <p>En Paper 26.1 el mundo vive en world/dimensions/minecraft/recursos/; se usa {@link World#getWorldFolder()}.
 */
final class Resources {

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmm");

    private final NetworkSurvival plugin;
    private final File dataFile;
    private final Map<UUID, Long> cooldown = new HashMap<>();
    private BukkitTask task;
    private long nextReset;
    private boolean resetting;

    Resources(NetworkSurvival plugin) {
        this.plugin = plugin;
        this.dataFile = new File(plugin.getDataFolder(), "recursos.yml");
    }

    boolean enabled() {
        return plugin.getConfig().getBoolean("recursos.activado", true);
    }

    String worldName() {
        return plugin.getConfig().getString("recursos.mundo", "recursos");
    }

    World world() {
        return Bukkit.getWorld(worldName());
    }

    boolean isResourceWorld(World w) {
        return w != null && enabled() && w.getName().equals(worldName());
    }

    long nextReset() {
        return nextReset;
    }

    void start() {
        stop();
        if (!enabled()) {
            return;
        }
        YamlConfiguration y = YamlConfiguration.loadConfiguration(dataFile);
        nextReset = y.getLong("proximo-reinicio", 0);
        World w = world();
        if (w == null) {
            w = create(y.getLong("semilla", ThreadLocalRandom.current().nextLong()));
        }
        if (w == null) {
            return;
        }
        if (nextReset <= 0) {
            scheduleNext();
        }
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1200L, 1200L);
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    private World create(long seed) {
        World w;
        AntiXray.writeForWorld(plugin, worldName());
        try {
            w = new WorldCreator(worldName()).environment(World.Environment.NORMAL).seed(seed).generateStructures(true).createWorld();
        } catch (RuntimeException e) {
            plugin.getLogger().severe("No se pudo crear el mundo de recursos: " + e.getMessage());
            return null;
        }
        if (w == null) {
            plugin.getLogger().severe("No se pudo crear el mundo de recursos.");
            return null;
        }
        int radius = Math.max(250, plugin.getConfig().getInt("recursos.radio", 3000));
        WorldBorder b = w.getWorldBorder();
        b.setCenter(0, 0);
        b.setSize(radius * 2.0);
        w.setGameRule(GameRule.KEEP_INVENTORY, false);
        YamlConfiguration y = YamlConfiguration.loadConfiguration(dataFile);
        y.set("semilla", seed);
        y.set("proximo-reinicio", nextReset);
        save(y);
        plugin.getLogger().info("Mundo de recursos listo: " + w.getName() + " (" + w.getWorldFolder() + "), radio " + radius + ".");
        return w;
    }

    private void scheduleNext() {
        int days = Math.max(1, plugin.getConfig().getInt("recursos.dias", 7));
        nextReset = System.currentTimeMillis() + days * 86_400_000L;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(dataFile);
        y.set("proximo-reinicio", nextReset);
        save(y);
    }

    private void save(YamlConfiguration y) {
        try {
            y.save(dataFile);
        } catch (IOException e) {
            plugin.getLogger().warning("No se pudo guardar recursos.yml: " + e.getMessage());
        }
    }

    /** Cada minuto: avisos y reinicio cuando toca. */
    private void tick() {
        if (resetting || nextReset <= 0) {
            return;
        }
        long left = nextReset - System.currentTimeMillis();
        long minutes = Math.round(left / 60_000.0);
        if (left <= 0) {
            reset(null);
            return;
        }
        for (int warn : plugin.getConfig().getIntegerList("recursos.avisos-minutos")) {
            if (warn == minutes) {
                for (Player p : Bukkit.getOnlinePlayers()) {
                    plugin.send(p, "resources-warning", "minutes", String.valueOf(minutes));
                }
            }
        }
    }

    /** Reinicia ahora. Devuelve false si está desactivado o ya se está reiniciando. */
    boolean reset(org.bukkit.command.CommandSender by) {
        if (!enabled() || resetting) {
            return false;
        }
        resetting = true;
        try {
            World old = world();
            if (old != null) {
                Location spawn = plugin.spawn();
                for (Player p : new ArrayList<>(old.getPlayers())) {
                    p.teleport(spawn);
                    plugin.send(p, "resources-kicked");
                }
                File folder = old.getWorldFolder();
                if (!Bukkit.unloadWorld(old, false)) {
                    plugin.getLogger().severe("No se pudo descargar el mundo de recursos; se intentará en el próximo reinicio.");
                    if (by != null) {
                        plugin.send(by, "resources-reset-failed");
                    }
                    scheduleRetry();
                    return false;
                }
                if (!archive(folder)) {
                    // El mundo viejo sigue en su sitio: se vuelve a cargar tal cual en vez de perder nada.
                    create(YamlConfiguration.loadConfiguration(dataFile).getLong("semilla"));
                    if (by != null) {
                        plugin.send(by, "resources-reset-failed");
                    }
                    scheduleRetry();
                    return false;
                }
            }
            create(ThreadLocalRandom.current().nextLong());
            scheduleNext();
            for (Player p : Bukkit.getOnlinePlayers()) {
                plugin.send(p, "resources-reset-done", "days", String.valueOf(Math.max(1, plugin.getConfig().getInt("recursos.dias", 7))));
            }
            plugin.getLogger().info("Mundo de recursos reiniciado.");
            return true;
        } finally {
            resetting = false;
        }
    }

    private void scheduleRetry() {
        nextReset = System.currentTimeMillis() + 3_600_000L;
    }

    /** Mueve la carpeta del mundo viejo a recursos-viejos/ y deja solo las últimas N copias. */
    private boolean archive(File folder) {
        Path root = Bukkit.getWorldContainer().toPath().resolve("recursos-viejos");
        try {
            Files.createDirectories(root);
            Path target = root.resolve(LocalDateTime.now().format(STAMP));
            Files.move(folder.toPath(), target);
            plugin.getLogger().info("Mundo de recursos viejo guardado en " + target);
        } catch (IOException e) {
            plugin.getLogger().severe("No se pudo mover el mundo de recursos viejo (" + e.getMessage() + "); no se reinicia.");
            return false;
        }
        int keep = Math.max(0, plugin.getConfig().getInt("recursos.copias", 2));
        try (Stream<Path> s = Files.list(root)) {
            List<Path> copies = s.filter(Files::isDirectory).sorted(Comparator.comparing(Path::getFileName).reversed()).toList();
            for (int i = keep; i < copies.size(); i++) {
                Path old = copies.get(i);
                Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> deleteTree(old));
            }
        } catch (IOException e) {
            plugin.getLogger().warning("No se pudieron revisar las copias viejas de recursos: " + e.getMessage());
        }
        return true;
    }

    private void deleteTree(Path p) {
        try (Stream<Path> s = Files.walk(p)) {
            for (Path x : s.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(x);
            }
            plugin.getLogger().info("Copia vieja del mundo de recursos borrada: " + p.getFileName());
        } catch (IOException e) {
            plugin.getLogger().warning("No se pudo borrar " + p + ": " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ /recursos

    /** Lleva al jugador a un sitio seguro al azar del mundo de recursos (con la espera de /spawn). */
    void go(Player p) {
        World w = world();
        if (!enabled() || w == null || resetting) {
            plugin.send(p, "resources-off");
            return;
        }
        long now = System.currentTimeMillis();
        int cd = Math.max(0, plugin.getConfig().getInt("recursos.espera-segundos", 30));
        Long last = cooldown.get(p.getUniqueId());
        if (last != null && now - last < cd * 1000L && !p.hasPermission(Commands.ADMIN)) {
            plugin.send(p, "resources-cooldown", "seconds", String.valueOf(cd - (now - last) / 1000));
            return;
        }
        cooldown.put(p.getUniqueId(), now);
        plugin.send(p, "resources-searching");
        find(p, w, 0);
    }

    private void find(Player p, World w, int attempt) {
        if (attempt >= 10 || !p.isOnline()) {
            plugin.send(p, "resources-no-spot");
            return;
        }
        double r = Math.max(100, w.getWorldBorder().getSize() / 2 - 64) * 0.8;
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        int x = (int) rnd.nextDouble(-r, r);
        int z = (int) rnd.nextDouble(-r, r);
        w.getChunkAtAsync(x >> 4, z >> 4).thenAccept(chunk -> {
            Block top = w.getHighestBlockAt(x, z);
            Material m = top.getType();
            boolean safe = top.getY() > w.getMinHeight() + 1 && m.isSolid() && !m.name().contains("LEAVES")
                    && top.getRelative(0, 1, 0).isEmpty() && top.getRelative(0, 2, 0).isEmpty()
                    && m != Material.MAGMA_BLOCK && m != Material.CACTUS && m != Material.POWDER_SNOW;
            if (!safe) {
                find(p, w, attempt + 1);
                return;
            }
            plugin.startTrip(p, new Location(w, x + 0.5, top.getY() + 1, z + 0.5, p.getLocation().getYaw(), 0), "resources-arrived", "recursos");
        });
    }

    void forget(UUID id) {
        cooldown.remove(id);
    }
}
