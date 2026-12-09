package com.minecaftnetwork.survival;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Survival de Botánica Network: pueblo inicial (spawn construido y protegido, ver Village y VillageGuard),
 * /spawn y /setspawn, bienvenida y kit de inicio para jugadores nuevos, reaparición en el spawn y borde del mundo.
 * Lo demás (casas, /tpa, dinero, kits, protecciones) lo hacen EssentialsX y GriefPrevention.
 */
public final class NetworkSurvival extends JavaPlugin implements Listener {

    private static final MiniMessage MM = MiniMessage.miniMessage();

    /** Viajes a /spawn esperando el retraso: jugador → tarea. */
    private final Map<UUID, BukkitTask> pending = new HashMap<>();
    private Village village;
    private Village.Placed placed;
    private Mine mine;
    private Shop shop;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getServer().getPluginManager().registerEvents(this, this);
        VillageGuard guard = new VillageGuard(this);
        getServer().getPluginManager().registerEvents(guard, this);
        // GriefPrevention puede cargar después: se engancha en el primer tick.
        Bukkit.getScheduler().runTask(this, guard::hookGriefPrevention);
        village = new Village(this);
        mine = new Mine(this);
        shop = new Shop(this);
        shop.load();
        getServer().getPluginManager().registerEvents(shop, this);
        loadPlaced();
        if (placed != null) {
            mine.start();
        }
        applyWorldBorder();
        // Primera vez: construir el pueblo inicial en cuanto el servidor termine de arrancar.
        if (placed == null && getConfig().getBoolean("village.auto-build", true)) {
            Bukkit.getScheduler().runTaskLater(this, () -> village.build(Bukkit.getWorlds().getFirst(),
                    Bukkit.getConsoleSender(), () -> { }), 40L);
        }
    }

    // ------------------------------------------------------------------ Pueblo inicial

    Village.Placed placedVillage() {
        return placed;
    }

    Mine mine() {
        return mine;
    }

    Shop shop() {
        return shop;
    }

    boolean isBedrock(Player p) {
        if (!Bukkit.getPluginManager().isPluginEnabled("floodgate")) {
            return false;
        }
        try {
            return ShopForms.isBedrock(p.getUniqueId());
        } catch (NoClassDefFoundError e) {
            return false;
        }
    }

    boolean villageBuilding() {
        return village != null && village.isBuilding();
    }

    private void loadPlaced() {
        FileConfiguration c = getConfig();
        if (!c.getBoolean("village.built", false)) {
            placed = null;
            return;
        }
        placed = new Village.Placed(c.getString("village.world", "world"), c.getInt("village.center-x"),
                c.getInt("village.center-z"), c.getInt("village.ground"), c.getInt("village.radius", 50),
                c.getInt("village.blend", 70), Village.parseInts(c.getIntegerList("village.farm"), 4),
                Village.parseInts(c.getIntegerList("village.mine-shaft"), 2));
    }

    /** Lo llama Village al terminar: guarda la zona protegida y mueve el spawn a la plaza. */
    void villageBuilt(Village.Placed p, Location spawn, org.bukkit.block.Biome biome) {
        FileConfiguration c = getConfig();
        c.set("village.built", true);
        c.set("village.blend", p.blend());
        c.set("village.mine-shaft", p.shaft() == null ? null : java.util.Arrays.stream(p.shaft()).boxed().toList());
        if (biome != null) {
            c.set("village.biome", biome.getKey().getKey());
        }
        c.set("village.world", p.world());
        c.set("village.ground", p.ground());
        c.set("village.radius", p.radius());
        c.set("village.farm", p.farm() == null ? null : java.util.Arrays.stream(p.farm()).boxed().toList());
        placed = p;
        setSpawn(spawn);   // también guarda el config
        mine.start();
        // quien estaba dentro del pueblo mientras se construía va a la plaza (así nadie queda atrapado)
        for (Player pl : Bukkit.getOnlinePlayers()) {
            Location l = pl.getLocation();
            if (l.getWorld().getName().equals(p.world())
                    && Math.hypot(l.getX() - p.cx(), l.getZ() - p.cz()) <= p.blend()) {
                pl.teleportAsync(spawn);
            }
        }
    }

    @Override
    public void onDisable() {
        if (mine != null) {
            mine.stop();
        }
        pending.values().forEach(BukkitTask::cancel);
        pending.clear();
    }

    // ------------------------------------------------------------------ Spawn

    /** Spawn configurado, o el spawn del mundo principal si no hay uno guardado o su mundo no existe. */
    Location spawn() {
        FileConfiguration c = getConfig();
        String worldName = c.getString("spawn.world", "");
        World world = worldName.isEmpty() ? null : Bukkit.getWorld(worldName);
        if (world == null) {
            return Bukkit.getWorlds().getFirst().getSpawnLocation();
        }
        return new Location(world, c.getDouble("spawn.x"), c.getDouble("spawn.y"), c.getDouble("spawn.z"),
                (float) c.getDouble("spawn.yaw"), (float) c.getDouble("spawn.pitch"));
    }

    void setSpawn(Location l) {
        FileConfiguration c = getConfig();
        c.set("spawn.world", l.getWorld().getName());
        c.set("spawn.x", round(l.getX()));
        c.set("spawn.y", round(l.getY()));
        c.set("spawn.z", round(l.getZ()));
        c.set("spawn.yaw", round(l.getYaw()));
        c.set("spawn.pitch", round(l.getPitch()));
        saveConfig();
        l.getWorld().setSpawnLocation(l);
    }

    private static double round(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private void startSpawnTrip(Player p) {
        cancelTrip(p.getUniqueId());
        int seconds = Math.max(0, getConfig().getInt("spawn.delay-seconds", 3));
        if (seconds == 0 || p.hasPermission("networksurvival.admin")) {
            teleportToSpawn(p);
            return;
        }
        send(p, "spawn-wait", "seconds", String.valueOf(seconds));
        BukkitTask task = Bukkit.getScheduler().runTaskLater(this, () -> {
            pending.remove(p.getUniqueId());
            if (p.isOnline()) {
                teleportToSpawn(p);
            }
        }, seconds * 20L);
        pending.put(p.getUniqueId(), task);
    }

    private void teleportToSpawn(Player p) {
        p.teleportAsync(spawn()).thenAccept(ok -> {
            if (ok) {
                send(p, "spawn-done");
            }
        });
    }

    private boolean cancelTrip(UUID id) {
        BukkitTask t = pending.remove(id);
        if (t != null) {
            t.cancel();
            return true;
        }
        return false;
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR)
    public void onMove(PlayerMoveEvent e) {
        if (pending.isEmpty() || !e.hasChangedBlock()) {
            return;
        }
        if (cancelTrip(e.getPlayer().getUniqueId())) {
            send(e.getPlayer(), "spawn-cancelled");
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        cancelTrip(e.getPlayer().getUniqueId());
        shop.forget(e.getPlayer().getUniqueId());
    }

    @SuppressWarnings("deprecation")
    @EventHandler(priority = EventPriority.HIGH)
    public void onRespawn(PlayerRespawnEvent e) {
        if (getConfig().getBoolean("spawn.respawn-at-spawn", true) && !e.isBedSpawn() && !e.isAnchorSpawn()) {
            e.setRespawnLocation(spawn());
        }
    }

    // ------------------------------------------------------------------ Jugadores nuevos

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (village.isBuilding()) {
            send(p, "village-building-join");
        }
        if (p.hasPlayedBefore()) {
            send(p, "welcome-back", "player", p.getName());
            return;
        }
        // Un tick después: el jugador ya está en el mundo y Essentials ya creó sus datos.
        Bukkit.getScheduler().runTask(this, () -> {
            if (!p.isOnline()) {
                return;
            }
            p.teleportAsync(spawn());
            String kit = getConfig().getString("first-join.kit", "");
            if (!kit.isBlank() && Bukkit.getPluginManager().isPluginEnabled("Essentials")) {
                // Solo letras, números, - y _: el nombre del kit sale del config, pero igual no se arma un comando con otra cosa.
                if (kit.matches("[A-Za-z0-9_-]+")) {
                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "essentials:kit " + kit + " " + p.getName());
                } else {
                    getLogger().warning("first-join.kit tiene caracteres no válidos: " + kit);
                }
            }
            send(p, "welcome-first", "player", p.getName());
            if (getConfig().getBoolean("first-join.announce", true)) {
                for (Player other : Bukkit.getOnlinePlayers()) {
                    if (!other.equals(p)) {
                        send(other, "announce-first", "player", p.getName());
                    }
                }
            }
        });
    }

    // ------------------------------------------------------------------ Borde del mundo

    private void applyWorldBorder() {
        int radius = getConfig().getInt("world-border.radius", 0);
        if (radius <= 0) {
            return;
        }
        double cx = getConfig().getDouble("world-border.center-x");
        double cz = getConfig().getDouble("world-border.center-z");
        for (World w : Bukkit.getWorlds()) {
            switch (w.getEnvironment()) {
                case NORMAL -> {
                    w.getWorldBorder().setCenter(cx, cz);
                    w.getWorldBorder().setSize(radius * 2.0);
                }
                case NETHER -> {
                    w.getWorldBorder().setCenter(cx / 8.0, cz / 8.0);
                    w.getWorldBorder().setSize(Math.max(64, radius / 4.0));
                }
                default -> { }
            }
        }
        getLogger().info("Borde del mundo: radio " + radius + " bloques.");
    }

    // ------------------------------------------------------------------ Comandos

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        switch (cmd.getName().toLowerCase()) {
            case "spawn" -> {
                if (!(sender instanceof Player p)) {
                    send(sender, "only-players");
                } else {
                    startSpawnTrip(p);
                }
            }
            case "setspawn" -> {
                if (!(sender instanceof Player p)) {
                    send(sender, "only-players");
                } else {
                    setSpawn(p.getLocation());
                    send(p, "spawn-set");
                }
            }
            case "tienda" -> {
                if (sender instanceof Player p) {
                    shop.open(p);
                } else {
                    send(sender, "only-players");
                }
            }
            case "vender" -> {
                if (!(sender instanceof Player p)) {
                    send(sender, "only-players");
                } else if (args.length == 1 && args[0].equalsIgnoreCase("mano")) {
                    shop.sellHand(p);
                } else if (args.length == 1 && args[0].equalsIgnoreCase("todo")) {
                    shop.sellAll(p);
                } else {
                    send(p, "sell-usage");
                }
            }
            case "networksurvival" -> {
                if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
                    reloadConfig();
                    shop.load();
                    loadPlaced();
                    applyWorldBorder();
                    send(sender, "reloaded");
                } else if (args.length >= 1 && args[0].equalsIgnoreCase("pueblo")) {
                    // Reconstruir pisa todo lo que haya en el pueblo: pide confirmación.
                    if (args.length == 2 && args[1].equalsIgnoreCase("confirmar")) {
                        if (placed != null) {
                            World w = Bukkit.getWorld(placed.world());
                            if (w != null) {
                                village.removeMarkers(w, placed);
                            }
                        }
                        mine.stop();
                        World target = placed != null && Bukkit.getWorld(placed.world()) != null
                                ? Bukkit.getWorld(placed.world()) : Bukkit.getWorlds().getFirst();
                        village.build(target, sender, () -> { });
                    } else {
                        send(sender, "village-confirm");
                    }
                } else {
                    sender.sendMessage(MM.deserialize("<gray>Uso: <yellow>/networksurvival reload</yellow> o <yellow>/networksurvival pueblo"));
                }
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------------------ Mensajes

    /** Mensaje sin prefijo (barra de acción). */
    Component text(String key) {
        return MM.deserialize(getConfig().getString("messages." + key, ""));
    }

    void send(CommandSender to, String key, String... pairs) {
        String text = getConfig().getString("messages." + key, "");
        if (text.isEmpty()) {
            return;
        }
        TagResolver.Builder b = TagResolver.builder();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            b.resolver(Placeholder.unparsed(pairs[i], pairs[i + 1]));
        }
        to.sendMessage(MM.deserialize(getConfig().getString("messages.prefix", "") + text, b.build()));
    }
}
