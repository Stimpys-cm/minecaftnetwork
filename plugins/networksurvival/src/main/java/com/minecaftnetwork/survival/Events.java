package com.minecaftnetwork.survival;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerExpChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Mob;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.persistence.PersistentDataType;
import java.util.HashMap;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Eventos automáticos: cada cierto tiempo empieza uno al azar durante unos minutos, con aviso, título y barra
 * de jefe con la cuenta atrás. Tipos (eventos.lista en config.yml):
 * <ul>
 *   <li>venta: la tienda paga más por los minerales.</li>
 *   <li>caza: los monstruos dan más dinero.</li>
 *   <li>misiones: las misiones avanzan más rápido.</li>
 *   <li>experiencia: se gana más experiencia.</li>
 * </ul>
 * Los admins pueden lanzar uno con /ns evento &lt;id&gt; o pararlo con /ns evento parar.
 *
 * <p>T5.3: tipos nuevos: esencias, invasion (criaturas del pantano cerca de los jugadores y los monstruos pagan más),
 * tesoro (un cofre escondido en el mundo de recursos; el primero que lo abre gana), grietas (más Grietas a la vez) y
 * pesca (torneo: los 3 que más pescan ganan). Un evento con {@code solo-calendario} solo lo lanza {@link WeeklyCalendar};
 * con {@code requiere} solo sale si ese Proyecto de la Aldea está construido. Cada evento puede tener su duración.
 */
final class Events implements Listener {

    private static final MiniMessage MM = Botanic.MM;

    record Event(String id, String name, String description, String type, double multiplier, int minutes, boolean calendarOnly,
                 String requires) {}

    private static final List<String> TYPES = List.of("venta", "caza", "misiones", "experiencia", "esencias", "invasion", "tesoro",
            "grietas", "pesca", "estrellas");

    private final NetworkSurvival plugin;
    private final Map<String, Event> events = new LinkedHashMap<>();
    private final Random random = new Random();
    private Event current;
    private long endsAt;
    private long nextAt;
    private BossBar bar;
    private BukkitTask ticker;
    private NamespacedKey mobKey;
    private Location treasure;                                       // cofre de la carrera del tesoro
    private final Map<UUID, Integer> fish = new HashMap<>();        // torneo de pesca
    private final Map<UUID, int[]> gazing = new HashMap<>();        // T7.2: {revisiones mirando, polvo dado}
    private long nextInvasion;

    Events(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    void load() {
        events.clear();
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("eventos.lista");
        if (s != null) {
            for (String id : s.getKeys(false)) {
                ConfigurationSection e = s.getConfigurationSection(id);
                if (e == null) {
                    continue;
                }
                String type = e.getString("tipo", "");
                if (!TYPES.contains(type)) {
                    plugin.getLogger().warning("eventos.lista." + id + ": tipo no válido (" + String.join(", ", TYPES) + ")");
                    continue;
                }
                events.put(id, new Event(id, e.getString("nombre", id), e.getString("descripcion", ""), type,
                        Math.max(1, e.getDouble("multiplicador", 2)), e.getInt("duracion-minutos", 0), e.getBoolean("solo-calendario", false),
                        e.getString("requiere", "")));
            }
        }
    }

    void start() {
        if (mobKey == null) {
            mobKey = new NamespacedKey(plugin, "evento");
        }
        load();
        stop();
        nextAt = System.currentTimeMillis() + minutes("eventos.cada-minutos", 60) * 60_000L;
        ticker = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
    }

    void stop() {
        if (ticker != null) {
            ticker.cancel();
            ticker = null;
        }
        end(false);
    }

    private int minutes(String path, int def) {
        return Math.max(1, plugin.getConfig().getInt(path, def));
    }

    List<String> ids() {
        return new ArrayList<>(events.keySet());
    }

    Event current() {
        return current;
    }

    /** Multiplicador activo para un tipo (1 si no hay evento de ese tipo). La invasión también cuenta como caza. */
    double multiplier(String type) {
        if (current == null) {
            return 1;
        }
        boolean match = current.type().equals(type) || (type.equals("caza") && current.type().equals("invasion"));
        return match ? current.multiplier() : 1;
    }

    Event event(String id) {
        return events.get(id);
    }

    /** ¿Puede salir este evento? (su Proyecto de la Aldea, si lo pide, está construido) */
    boolean available(Event e) {
        return e.requires().isEmpty() || (plugin.villageProjects() != null && plugin.villageProjects().unlocked(e.requires()));
    }

    private int duration(Event e) {
        return e.minutes() > 0 ? e.minutes() : minutes("eventos.duracion-minutos", 10);
    }

    private void tick() {
        long now = System.currentTimeMillis();
        if (current != null) {
            long left = endsAt - now;
            if (left <= 0) {
                end(true);
                nextAt = now + minutes("eventos.cada-minutos", 60) * 60_000L;
                return;
            }
            long total = duration(current) * 60_000L;
            if (current.type().equals("invasion") && now >= nextInvasion) {
                nextInvasion = now + 30_000L;
                invade();
            }
            if (current.type().equals("estrellas") && now >= nextInvasion) {
                nextInvasion = now + 5_000L;
                stars();
            }
            if (current.type().equals("grietas") && now >= nextInvasion && plugin.rifts() != null) {
                nextInvasion = now + 5 * 60_000L;   // Noche de Grietas: un intento extra cada 5 minutos
                plugin.rifts().tryExtra();
            }
            bar.progress((float) Math.max(0, Math.min(1, left / (double) total)));
            bar.name(MM.deserialize("<gold><bold>" + current.name() + "</bold></gold> <gray>· " + current.description()
                    + " <gray>· <yellow>" + (left / 60_000) + ":" + String.format("%02d", (left / 1000) % 60)));
            return;
        }
        if (!plugin.getConfig().getBoolean("eventos.activado", true) || events.isEmpty()) {
            return;
        }
        int min = plugin.getConfig().getInt("eventos.minimo-jugadores", 2);
        if (now >= nextAt) {
            if (Bukkit.getOnlinePlayers().size() >= min) {
                List<Event> list = new ArrayList<>();
                for (Event e : events.values()) {
                    if (!e.calendarOnly() && available(e)) {
                        list.add(e);
                    }
                }
                if (list.isEmpty()) {
                    nextAt = now + minutes("eventos.cada-minutos", 60) * 60_000L;
                    return;
                }
                begin(list.get(random.nextInt(list.size())));
            } else {
                nextAt = now + 5 * 60_000L;   // pocos jugadores: se vuelve a mirar en 5 minutos
            }
        }
    }

    /** Empieza un evento (también lo usa /ns evento). */
    boolean begin(String id) {
        Event e = events.get(id);
        if (e == null) {
            return false;
        }
        begin(e);
        return true;
    }

    private void begin(Event e) {
        end(false);
        current = e;
        endsAt = System.currentTimeMillis() + duration(e) * 60_000L;
        fish.clear();
        gazing.clear();
        nextInvasion = 0;
        if (e.type().equals("tesoro")) {
            hideTreasure();
        }
        bar = BossBar.bossBar(Component.empty(), 1f, BossBar.Color.YELLOW, BossBar.Overlay.PROGRESS);
        Title title = Title.title(MM.deserialize("<gold><bold>" + e.name()), MM.deserialize("<gray>" + e.description()),
                Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(3), Duration.ofMillis(600)));
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showBossBar(bar);
            p.showTitle(title);
            p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1f);
        }
        Bukkit.getOnlinePlayers().forEach(p -> plugin.send(p, "event-start", "event", e.name(), "description", e.description(),
                "minutes", String.valueOf(duration(e))));
        tick();
    }

    /** Termina el evento actual (con aviso si announce). */
    void end(boolean announce) {
        if (current == null) {
            return;
        }
        Event e = current;
        current = null;
        removeTreasure();
        if (mobKey != null) {
            for (World w : Bukkit.getWorlds()) {
                for (Entity en : w.getEntities()) {
                    if (en.getPersistentDataContainer().has(mobKey)) {
                        en.remove();
                    }
                }
            }
        }
        if (e.type().equals("pesca") && announce) {
            awardFishing();
        }
        if (bar != null) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                p.hideBossBar(bar);
            }
            bar = null;
        }
        if (announce) {
            Bukkit.getOnlinePlayers().forEach(p -> plugin.send(p, "event-end", "event", e.name()));
        }
    }

    /** Minutos que faltan para el próximo evento (o -1 si hay uno ahora). */
    long minutesToNext() {
        return current != null ? -1 : Math.max(0, (nextAt - System.currentTimeMillis()) / 60_000);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        if (bar != null) {
            e.getPlayer().showBossBar(bar);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onExp(PlayerExpChangeEvent e) {
        double m = multiplier("experiencia");
        if (m > 1 && e.getAmount() > 0) {
            e.setAmount((int) Math.round(e.getAmount() * m));
        }
    }

    // ---------------------------------------------------------------- T5.3: torneo de pesca

    /** Lo llama Progress.fish por cada pez. */
    void fish(Player p) {
        if (current != null && current.type().equals("pesca")) {
            int n = fish.merge(p.getUniqueId(), 1, Integer::sum);
            p.sendActionBar(MM.deserialize("<aqua>Torneo de pesca: <white>" + n + "</white> peces"));
        }
    }

    private void awardFishing() {
        List<Map.Entry<UUID, Integer>> top = fish.entrySet().stream()
                .sorted(Map.Entry.<UUID, Integer>comparingByValue().reversed()).limit(3).toList();
        List<Double> prizes = plugin.getConfig().getDoubleList("eventos.torneo-pesca.premios");
        int dust = plugin.getConfig().getInt("eventos.torneo-pesca.polvo", 2);
        if (top.isEmpty()) {
            Bukkit.broadcast(plugin.text("fishing-none"));
        }
        for (int i = 0; i < top.size(); i++) {
            Player p = Bukkit.getPlayer(top.get(i).getKey());
            String name = p != null ? p.getName() : String.valueOf(Bukkit.getOfflinePlayer(top.get(i).getKey()).getName());
            double prize = i < prizes.size() ? prizes.get(i) : 0;
            double paid = 0;
            if (p != null) {
                if (prize > 0) {
                    paid = plugin.shop().pay(p, prize, "torneo-pesca", "puesto " + (i + 1));
                }
                if (dust > 0) {
                    plugin.items().giveEssence(p, "polvo", dust, "TORNEO_PESCA");
                }
            }
            Bukkit.broadcast(plugin.text("fishing-place", "pos", String.valueOf(i + 1), "player", name,
                    "fish", String.valueOf(top.get(i).getValue()), "money", plugin.shop().money(paid)));
        }
        fish.clear();
    }

    // ---------------------------------------------------------------- T7.2: lluvia de estrellas (Observatorio)

    /**
     * Cada 5 s: estrellas fugaces sobre los que están al aire libre en el mundo normal, y a quien mira el cielo
     * (cabeza arriba, nada encima) cada {@code cada-revisiones} revisiones le cae 1 de polvo, hasta {@code max-polvo}.
     */
    private void stars() {
        int every = Math.max(1, plugin.getConfig().getInt("eventos.lluvia-estrellas.cada-revisiones", 3));
        int max = plugin.getConfig().getInt("eventos.lluvia-estrellas.max-polvo", 6);
        double pitch = plugin.getConfig().getDouble("eventos.lluvia-estrellas.mirar-arriba-grados", 45);
        for (Player p : Bukkit.getOnlinePlayers()) {
            World w = p.getWorld();
            if (w.getEnvironment() != World.Environment.NORMAL) {
                continue;
            }
            Location l = p.getLocation();
            int top = w.getHighestBlockYAt(l.getBlockX(), l.getBlockZ());
            if (l.getBlockY() < top) {
                continue;   // bajo techo: no ve el cielo
            }
            for (int i = 0; i < 3; i++) {
                double x = l.getX() + random.nextInt(60) - 30;
                double z = l.getZ() + random.nextInt(60) - 30;
                Location from = new Location(w, x, l.getY() + 35 + random.nextInt(15), z);
                for (int k = 0; k < 8; k++) {
                    p.spawnParticle(Particle.END_ROD, from.clone().add(k * 0.9, -k * 0.6, k * 0.4), 1, 0, 0, 0, 0);
                }
            }
            int[] g = gazing.computeIfAbsent(p.getUniqueId(), k -> new int[2]);
            if (!StargazeRules.gazing(l.getPitch(), l.getBlockY(), top, pitch)) {
                continue;
            }
            g[0]++;
            if (StargazeRules.reward(g[0], g[1], every, max)) {
                g[1]++;
                plugin.items().giveEssence(p, "polvo", 1, "LLUVIA_ESTRELLAS");
                p.playSound(l, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1f, 1.6f);
                p.sendActionBar(MM.deserialize("<light_purple>✦ Una estrella fugaz: +1 polvo estelar <gray>(" + g[1] + "/" + max + ")"));
            } else if (g[1] < max) {
                p.sendActionBar(MM.deserialize("<gray>Sigue mirando el cielo..."));
            }
        }
    }

    // ---------------------------------------------------------------- T5.3: carrera del tesoro

    private void hideTreasure() {
        World w = plugin.resources() == null ? null : plugin.resources().world();
        if (w == null) {
            return;
        }
        int max = (int) Math.max(200, Math.min(plugin.getConfig().getInt("eventos.tesoro.distancia-maxima", 1200), w.getWorldBorder().getSize() / 2 - 32));
        int x = (int) w.getWorldBorder().getCenter().getX() + ThreadLocalRandom.current().nextInt(-max, max + 1);
        int z = (int) w.getWorldBorder().getCenter().getZ() + ThreadLocalRandom.current().nextInt(-max, max + 1);
        Event mine = current;
        w.getChunkAtAsync(x >> 4, z >> 4).thenAccept(chunk -> {
            if (current != mine) {
                return;
            }
            Block b = w.getHighestBlockAt(x, z).getRelative(0, 1, 0);
            b.setType(Material.CHEST);
            treasure = b.getLocation();
            int hint = Math.max(10, plugin.getConfig().getInt("eventos.tesoro.pista-bloques", 50));
            Bukkit.broadcast(plugin.text("treasure-hint", "x", String.valueOf(Math.round(x / (double) hint) * hint),
                    "z", String.valueOf(Math.round(z / (double) hint) * hint), "range", String.valueOf(hint)));
        });
    }

    private void removeTreasure() {
        if (treasure != null && treasure.isWorldLoaded() && treasure.getBlock().getType() == Material.CHEST) {
            treasure.getBlock().setType(Material.AIR);
        }
        treasure = null;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onTreasure(PlayerInteractEvent e) {
        if (treasure == null || e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null
                || !e.getClickedBlock().getLocation().equals(treasure)) {
            return;
        }
        e.setCancelled(true);
        Player p = e.getPlayer();
        ConfigurationSection prize = plugin.getConfig().getConfigurationSection("eventos.tesoro.premio");
        double paid = 0;
        if (prize != null) {
            if (prize.getDouble("dinero", 0) > 0) {
                paid = plugin.shop().pay(p, prize.getDouble("dinero"), "tesoro", "carrera del tesoro");
            }
            ConfigurationSection ess = prize.getConfigurationSection("esencias");
            if (ess != null) {
                for (String k : ess.getKeys(false)) {
                    plugin.items().giveEssence(p, k, ess.getInt(k), "TESORO");
                }
            }
            ConfigurationSection keys = prize.getConfigurationSection("llaves");
            if (keys != null) {
                for (String k : keys.getKeys(false)) {
                    plugin.crates().giveKeys(p.getUniqueId(), k, keys.getInt(k));
                }
            }
        }
        Bukkit.broadcast(plugin.text("treasure-found", "player", p.getName(), "money", plugin.shop().money(paid)));
        removeTreasure();
        end(true);
        nextAt = System.currentTimeMillis() + minutes("eventos.cada-minutos", 60) * 60_000L;
    }

    // ---------------------------------------------------------------- T5.3: invasión del pantano

    private void invade() {
        List<String> types = plugin.getConfig().getStringList("eventos.invasion.criaturas");
        if (types.isEmpty()) {
            types = List.of("witch", "bogged", "drowned", "slime");
        }
        int per = Math.max(1, plugin.getConfig().getInt("eventos.invasion.por-jugador", 2));
        int safe = plugin.getConfig().getInt("eventos.invasion.distancia-spawn", 150);
        Location spawn = plugin.spawn();
        for (Player p : Bukkit.getOnlinePlayers()) {
            World w = p.getWorld();
            if (w.getEnvironment() != World.Environment.NORMAL || (plugin.dungeons() != null && plugin.dungeons().isDungeonWorld(w))
                    || (spawn != null && spawn.getWorld() == w && spawn.distanceSquared(p.getLocation()) < (double) safe * safe)
                    || (plugin.cityLands() != null && plugin.cityLands().cityAt(p.getLocation()) != null)) {
                continue;
            }
            for (int i = 0; i < per; i++) {
                double a = ThreadLocalRandom.current().nextDouble(Math.PI * 2);
                int x = p.getLocation().getBlockX() + (int) (Math.cos(a) * 14);
                int z = p.getLocation().getBlockZ() + (int) (Math.sin(a) * 14);
                if (!w.isChunkLoaded(x >> 4, z >> 4)) {
                    continue;
                }
                Location at = w.getHighestBlockAt(x, z).getLocation().add(0.5, 1, 0.5);
                EntityType t = Registry.ENTITY_TYPE.get(NamespacedKey.minecraft(types.get(ThreadLocalRandom.current().nextInt(types.size())).toLowerCase(Locale.ROOT)));
                if (t == null || !t.isSpawnable() || t.getEntityClass() == null || !Mob.class.isAssignableFrom(t.getEntityClass())) {
                    continue;
                }
                Entity en = w.spawnEntity(at, t);
                en.setPersistent(false);
                en.getPersistentDataContainer().set(mobKey, PersistentDataType.BYTE, (byte) 1);
                if (en instanceof Mob m) {
                    m.setTarget(p);
                }
            }
        }
    }
}
