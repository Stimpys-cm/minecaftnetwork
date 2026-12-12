package com.minecaftnetwork.survival;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;

/**
 * Bestiario (T2.7). Cuenta los monstruos que mata cada jugador (no los de jaulas). Cada mob tiene 5 rangos
 * ({@code bestiario.rangos}); cada rango da +1 % de daño contra ese mob (tope 5 %, ver {@link BestiaryRules}) y
 * desbloquea su entrada. Completar una familia ({@code bestiario.familias}) da su título. Tabla {@code bestiary};
 * se suma en memoria y se vuelca cada 30 s. /bestiario abre el menú (cofre en Java, formulario en Bedrock).
 */
final class Bestiary implements Listener, TabExecutor {

    private final NetworkSurvival plugin;
    /** Muertes por mob de los jugadores ya cargados. */
    private final Map<UUID, Map<String, Long>> kills = new ConcurrentHashMap<>();
    /** Muertes aún sin guardar (también de jugadores que no terminaron de cargar). */
    private final Map<UUID, Map<String, Long>> pending = new HashMap<>();
    private final Set<UUID> loading = new HashSet<>();
    private BukkitTask task;

    Bestiary(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    private AsyncDb db() {
        return plugin.dataLayer() == null ? null : plugin.dataLayer().db();
    }

    private boolean enabled() {
        return plugin.getConfig().getBoolean("bestiario.activo", true) && db() != null;
    }

    void start() {
        Bukkit.getOnlinePlayers().forEach(p -> load(p.getUniqueId()));
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::flush, 600L, 600L);
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        flush();   // la capa de datos espera las consultas en curso al apagar
    }

    // ------------------------------------------------------------------ config

    List<Integer> thresholds() {
        List<Integer> t = plugin.getConfig().getIntegerList("bestiario.rangos");
        return t.isEmpty() ? List.of(10, 50, 250, 1000, 5000) : t;
    }

    private double bonusFor(long n) {
        return BestiaryRules.bonus(BestiaryRules.rank(n, thresholds()), plugin.getConfig().getDouble("bestiario.bonus-por-rango", 0.01),
                plugin.getConfig().getDouble("bestiario.bonus-maximo", 0.05));
    }

    String mobName(String mob) {
        String n = plugin.getConfig().getString("bestiario.nombres." + mob);
        if (n != null) {
            return n;
        }
        String s = mob.replace('_', ' ');
        return s.isEmpty() ? mob : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    /** familia → (nombre, título, mobs). */
    record Family(String id, String name, String title, List<String> mobs) {}

    List<Family> families() {
        List<Family> out = new ArrayList<>();
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("bestiario.familias");
        if (s != null) {
            for (String id : s.getKeys(false)) {
                List<String> mobs = new ArrayList<>();
                for (String m : s.getStringList(id + ".mobs")) {
                    mobs.add(m.toLowerCase(Locale.ROOT));
                }
                out.add(new Family(id, s.getString(id + ".nombre", id), s.getString(id + ".titulo", id), mobs));
            }
        }
        return out;
    }

    private int familyRank() {
        return Math.max(1, plugin.getConfig().getInt("bestiario.rango-para-familia", 1));
    }

    // ------------------------------------------------------------------ consultas

    long kills(Player p, String mob) {
        return kills.getOrDefault(p.getUniqueId(), Map.of()).getOrDefault(mob, 0L);
    }

    /** Suma de rangos de todos los mobs (para los logros de tipo "bestiario"). */
    int rankSum(Player p) {
        int sum = 0;
        for (long n : kills.getOrDefault(p.getUniqueId(), Map.of()).values()) {
            sum += BestiaryRules.rank(n, thresholds());
        }
        return sum;
    }

    // ------------------------------------------------------------------ cargar y guardar

    private void load(UUID id) {
        AsyncDb db = db();
        if (db == null || !loading.add(id)) {
            return;
        }
        db.onMain(db.query(c -> {
            Map<String, Long> out = new HashMap<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT mob, kills FROM bestiary WHERE uuid = ?")) {
                ps.setBytes(1, EconomyStore.bytes(id));
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.put(rs.getString(1), rs.getLong(2));
                    }
                }
            }
            return out;
        }), map -> {
            loading.remove(id);
            if (Bukkit.getPlayer(id) == null) {
                return;
            }
            Map<String, Long> mine = new ConcurrentHashMap<>(map);
            pending.getOrDefault(id, Map.of()).forEach((m, n) -> mine.merge(m, n, Long::sum));   // lo matado mientras cargaba
            kills.put(id, mine);
        }, "bestiario de " + id);
    }

    void flush() {
        AsyncDb db = db();
        if (db == null || pending.isEmpty()) {
            return;
        }
        Map<UUID, Map<String, Long>> rows = new HashMap<>();
        pending.entrySet().removeIf(e -> {
            if (loading.contains(e.getKey())) {
                return false;   // se guarda cuando termine de cargar, para no contarlo dos veces
            }
            rows.put(e.getKey(), e.getValue());
            return true;
        });
        if (rows.isEmpty()) {
            return;
        }
        db.transaction(c -> {
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO bestiary (uuid, mob, kills) VALUES (?, ?, ?) "
                    + "ON DUPLICATE KEY UPDATE kills = kills + VALUES(kills)")) {
                for (Map.Entry<UUID, Map<String, Long>> r : rows.entrySet()) {
                    for (Map.Entry<String, Long> m : r.getValue().entrySet()) {
                        ps.setBytes(1, EconomyStore.bytes(r.getKey()));
                        ps.setString(2, m.getKey());
                        ps.setLong(3, m.getValue());
                        ps.addBatch();
                    }
                }
                ps.executeBatch();
            }
            return null;
        }).whenComplete((v, err) -> {
            if (err != null) {
                plugin.getLogger().warning("Bestiario: no se pudo guardar (" + AsyncDb.unwrap(err).getMessage() + "); se reintenta.");
                Bukkit.getScheduler().runTask(plugin, () -> rows.forEach((id, m) ->
                        m.forEach((mob, n) -> pending.computeIfAbsent(id, k -> new HashMap<>()).merge(mob, n, Long::sum))));
            }
        });
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        load(e.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        kills.remove(e.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ contar y bonus

    @EventHandler(priority = EventPriority.MONITOR)
    public void onKill(EntityDeathEvent e) {
        LivingEntity mob = e.getEntity();
        Player p = mob.getKiller();
        if (p == null || !(mob instanceof Enemy) || mob.fromMobSpawner() || !enabled()) {
            return;
        }
        if (plugin.bosses() != null && plugin.bosses().isBoss(mob)) {
            return;
        }
        String key = mob.getType().getKey().getKey();
        UUID id = p.getUniqueId();
        pending.computeIfAbsent(id, k -> new HashMap<>()).merge(key, 1L, Long::sum);
        Map<String, Long> mine = kills.get(id);
        if (mine == null) {
            return;   // todavía cargando: se suma al terminar
        }
        long before = mine.getOrDefault(key, 0L);
        long after = before + 1;
        mine.put(key, after);
        int rb = BestiaryRules.rank(before, thresholds());
        int ra = BestiaryRules.rank(after, thresholds());
        if (ra > rb) {
            p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.6f, 1.4f);
            plugin.send(p, "bestiary-rank", "mob", mobName(key), "rank", String.valueOf(ra),
                    "bonus", String.valueOf(Math.round(bonusFor(after) * 100)));
            for (Family f : families()) {
                if (f.mobs().contains(key) && BestiaryRules.familyComplete(mine, f.mobs(), thresholds(), familyRank())) {
                    plugin.titles().award(p, "familia:" + f.id(), f.title());
                }
            }
            plugin.progress().checkAchievements(p);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof Enemy) || !(e.getEntity() instanceof LivingEntity target)) {
            return;
        }
        Entity d = e.getDamager();
        Player p = d instanceof Player pl ? pl : d instanceof Projectile pr && pr.getShooter() instanceof Player p2 ? p2 : null;
        if (p == null || !plugin.getConfig().getBoolean("bestiario.activo", true)) {
            return;
        }
        double bonus = bonusFor(kills(p, target.getType().getKey().getKey()));
        if (bonus > 0) {
            e.setDamage(e.getDamage() * (1 + bonus));
        }
    }

    // ------------------------------------------------------------------ menús

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            plugin.send(sender, "only-players");
            return true;
        }
        open(p);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        return List.of();
    }

    void open(Player p) {
        if (!enabled()) {
            plugin.send(p, "bestiary-off");
            return;
        }
        if (!kills.containsKey(p.getUniqueId())) {
            load(p.getUniqueId());
            plugin.send(p, "accessory-loading");
            return;
        }
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<dark_red>Bestiario";
            }

            @Override
            List<String> text(Player viewer) {
                List<String> out = new ArrayList<>();
                out.add("Cada mob tiene 5 rangos (" + thresholds() + " muertes). Cada rango: +1 % de daño contra él (máx. 5 %).");
                out.add("Rangos sumados: " + rankSum(viewer) + " · Mobs de jaula no cuentan.");
                List<String> titles = new ArrayList<>();
                for (String t : plugin.titles().of(viewer)) {
                    titles.add(plugin.titles().name(t));
                }
                out.add("Títulos: " + (titles.isEmpty() ? "ninguno todavía" : String.join(", ", titles)));
                return out;
            }

            @Override
            List<Button> buttons(Player viewer) {
                List<Button> out = new ArrayList<>();
                Map<String, Long> mine = kills.getOrDefault(viewer.getUniqueId(), Map.of());
                Set<String> inFamily = new HashSet<>();
                for (Family f : families()) {
                    if (out.size() >= 6) {
                        break;
                    }
                    inFamily.addAll(f.mobs());
                    boolean done = BestiaryRules.familyComplete(mine, f.mobs(), thresholds(), familyRank());
                    out.add(new Button((done ? "<green>✔ " : "<white>") + f.name(), icon(f.mobs().isEmpty() ? "" : f.mobs().get(0)),
                            List.of(f.mobs().size() + " mobs · título: " + f.title()), v -> openList(v, f.name(), f.mobs(), 0)));
                }
                List<String> others = new ArrayList<>();
                for (String m : mine.keySet()) {
                    if (!inFamily.contains(m)) {
                        others.add(m);
                    }
                }
                others.sort(null);
                out.add(new Button("<gray>Otros", Material.BOOK, List.of(others.size() + " mobs que ya cazaste"),
                        v -> openList(v, "Otros", others, 0)));
                return out;
            }
        });
    }

    private Material icon(String mob) {
        Material m = Material.matchMaterial(mob.toUpperCase(Locale.ROOT) + "_SPAWN_EGG");
        return m == null ? Material.BONE : m;
    }

    /** Lista de mobs, de 6 en 6 con "Más". */
    private void openList(Player p, String title, List<String> mobs, int page) {
        int per = 6;
        int from = page * per;
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<dark_red>" + title;
            }

            @Override
            List<String> text(Player viewer) {
                return List.of(mobs.isEmpty() ? "Nada por aquí todavía." : "Toca un mob para leer su entrada.");
            }

            @Override
            List<Button> buttons(Player viewer) {
                List<Button> out = new ArrayList<>();
                for (int i = from; i < mobs.size() && i < from + per; i++) {
                    String mob = mobs.get(i);
                    long n = kills(viewer, mob);
                    int r = BestiaryRules.rank(n, thresholds());
                    long next = BestiaryRules.toNext(n, thresholds());
                    List<String> desc = new ArrayList<>();
                    desc.add(n + " muertes · +" + Math.round(bonusFor(n) * 100) + " % de daño");
                    desc.add(next < 0 ? "Rango máximo" : "Faltan " + next + " para el rango " + (r + 1));
                    out.add(new Button((r > 0 ? "<white>" : "<dark_gray>") + mobName(mob) + " <gray>· rango " + r + "/5",
                            icon(mob), desc, v -> openEntry(v, mob, () -> openList(v, title, mobs, page))));
                }
                if (mobs.size() > from + per) {
                    out.add(new Button("<yellow>Más →", Material.ARROW, List.of(), v -> openList(v, title, mobs, page + 1)));
                } else {
                    out.add(new Button("<gray>Volver", Material.BARRIER, List.of(), Bestiary.this::open));
                }
                return out;
            }
        });
    }

    private void openEntry(Player p, String mob, Runnable back) {
        long n = kills(p, mob);
        int r = BestiaryRules.rank(n, thresholds());
        String entry = plugin.getConfig().getString("bestiario.entradas." + mob, "Un viejo conocido de la Marchitez.");
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<dark_red>" + mobName(mob);
            }

            @Override
            List<String> text(Player viewer) {
                List<String> out = new ArrayList<>();
                out.add("Rango " + r + "/5 · " + n + " muertes · +" + Math.round(bonusFor(n) * 100) + " % de daño.");
                out.add(r > 0 ? entry : "??? (llega al rango 1 para leer esta entrada)");
                return out;
            }

            @Override
            List<Button> buttons(Player viewer) {
                return List.of(new Button("<gray>Volver", Material.ARROW, List.of(), v -> back.run()));
            }
        });
    }

    /** Para mostrar las muertes en otros sitios. */
    Map<String, Long> all(Player p) {
        return new LinkedHashMap<>(kills.getOrDefault(p.getUniqueId(), Map.of()));
    }
}
