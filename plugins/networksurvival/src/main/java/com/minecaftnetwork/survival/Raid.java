package com.minecaftnetwork.survival;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.scheduler.BukkitTask;

/**
 * Raid de temporada "Corazón de la Marchitez" (GDD › Jefes). Se desbloquea en la semana {@code semana-desbloqueo} de la
 * temporada y sale en su ventana semanal hasta el fin. Un árbol colosal de bloques en el mundo de jefes de evento con 4
 * partes que se rompen en orden: cada parte es un jefe de {@code jefes.<id>} (mob vanilla quieto, escalado y con modelo
 * si lo hay) con sus propias habilidades avisadas, y cada una es una fase. 10–20 jugadores (/raid unirse). En la arena
 * no se pierde el inventario. Al ganar: título de temporada, cosmético exclusivo, XP del Pase y dinero según el daño.
 */
final class Raid implements Listener, TabExecutor {

    private static final int FLOOR_Y = 64;
    private static final int RADIUS = 30;
    private static final int HEIGHT = 40;
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEEE d 'de' MMMM, HH:mm", Locale.forLanguageTag("es-MX"));

    private static final class Fight {
        final LocalDateTime start;
        final Location center;
        final Set<UUID> players = new HashSet<>();
        final Map<UUID, Double> damage = new HashMap<>();
        Bosses.Active part;
        int broken;
        int people;
        boolean began;
        boolean forced;
        boolean over;
        long endsAt;
        long emptySince;

        Fight(LocalDateTime start, Location center) {
            this.start = start;
            this.center = center;
        }
    }

    private final NetworkSurvival plugin;
    private final Map<UUID, Location> returns = new HashMap<>();
    private final Set<LocalDateTime> done = new HashSet<>();
    private Fight fight;
    private BukkitTask task;

    Raid(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    private ConfigurationSection cfg() {
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("raid-temporada");
        return c == null ? plugin.getConfig().createSection("raid-temporada") : c;
    }

    private boolean enabled() {
        return cfg().getBoolean("activado", true);
    }

    private ZoneId zone() {
        try {
            return ZoneId.of(plugin.getConfig().getString("calendario.zona-horaria", "America/Mexico_City"));
        } catch (RuntimeException e) {
            return ZoneId.systemDefault();
        }
    }

    private LocalDateTime now() {
        return LocalDateTime.now(zone());
    }

    private static LocalDate date(String s) {
        try {
            return s == null || s.isBlank() ? null : LocalDate.parse(s.strip());
        } catch (RuntimeException e) {
            return null;
        }
    }

    private LocalDate seasonStart() {
        return date(plugin.getConfig().getString("temporada.inicio"));
    }

    private LocalDate seasonEnd() {
        return date(plugin.getConfig().getString("temporada.fin"));
    }

    private int unlockWeek() {
        return cfg().getInt("semana-desbloqueo", 10);
    }

    private SiegeRules.Window window() {
        return SiegeRules.parse(cfg().getString("ventana", ""));
    }

    private boolean unlockedNow() {
        return RaidRules.unlocked(seasonStart(), seasonEnd(), now().toLocalDate(), unlockWeek());
    }

    private List<Map<?, ?>> parts() {
        return cfg().getMapList("partes");
    }

    void start() {
        stop();
        if (!enabled()) {
            return;
        }
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L * 40, 20L * 10);
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        if (fight != null) {
            finish(fight, false, true);
        }
    }

    /** ¿Hay una raid abierta o en curso? */
    boolean busy() {
        return fight != null && !fight.over;
    }

    /** ¿Puede entrar al mundo de jefes por la raid? (RemixBosses bloquea a los demás) */
    boolean allowed(UUID id) {
        Fight f = fight;
        return f != null && !f.over && f.players.contains(id);
    }

    // ---------------------------------------------------------------- cada 10 segundos

    private void tick() {
        LocalDateTime now = now();
        if (fight == null) {
            if (!unlockedNow()) {
                return;
            }
            LocalDateTime next = RemixRules.next(now, window(), 0);
            LocalDateTime cur = RemixRules.current(now, window(), 0);
            int lead = cfg().getInt("anuncio-previo-minutos", 30);
            if (next != null && RemixRules.announce(now, next, lead) && !done.contains(next)) {
                prepare(next);
            } else if (cur != null && !done.contains(cur) && now.isBefore(cur.plusMinutes(5))) {
                prepare(cur);
            }
            return;
        }
        Fight f = fight;
        if (f.over) {
            return;
        }
        if (!f.began) {
            if (f.forced || !now.isBefore(f.start)) {
                begin(f);
            }
            return;
        }
        long t = System.currentTimeMillis();
        if (t > f.endsAt) {
            broadcast("raid-timeout");
            finish(f, false, false);
            return;
        }
        if (fighters(f).isEmpty()) {
            if (f.emptySince == 0) {
                f.emptySince = t;
            } else if (t - f.emptySince > 60_000L) {
                finish(f, false, false);
            }
        } else {
            f.emptySince = 0;
        }
    }

    /** Una sola vez por fecha aunque haya otro servidor con el plugin (server_jobs). */
    private void prepare(LocalDateTime start) {
        done.add(start);
        AsyncDb db = plugin.dataLayer() == null ? null : plugin.dataLayer().db();
        if (db == null) {
            open(start, false);
            return;
        }
        long period = start.toLocalDate().toEpochDay();
        db.onMain(db.transaction(c -> Jobs.claim(c, "raid-corazon", period)), ok -> {
            if (Boolean.TRUE.equals(ok) && fight == null) {
                open(start, false);
            }
        }, "raid de temporada");
    }

    private void open(LocalDateTime start, boolean force) {
        World w = plugin.remix() == null ? null : plugin.remix().arena();
        if (w == null) {
            return;
        }
        Location c = new Location(w, cfg().getInt("centro.x", 200) + 0.5, FLOOR_Y, cfg().getInt("centro.z", 0) + 0.5);
        if (w.getBlockAt(c.getBlockX(), FLOOR_Y - 1, c.getBlockZ()).getType() != Material.CRYING_OBSIDIAN) {
            build(c);
        }
        fight = new Fight(start, c);
        fight.forced = force;
        long minutes = Math.max(0, Duration.between(now(), start).toMinutes());
        broadcast("raid-soon", "minutes", String.valueOf(minutes), "max", String.valueOf(cfg().getInt("maximo-jugadores", 20)));
    }

    private void begin(Fight f) {
        List<Player> in = fighters(f);
        int min = cfg().getInt("minimo-jugadores", 10);
        f.people = people(in);
        if (!f.forced && f.people < min) {
            broadcast("raid-few", "min", String.valueOf(min));
            finish(f, false, true);
            return;
        }
        if (parts().isEmpty()) {
            plugin.getLogger().warning("Raid: raid-temporada.partes está vacío.");
            finish(f, false, true);
            return;
        }
        f.began = true;
        int minutes = Math.max(10, cfg().getInt("duracion-minutos", 90));
        f.endsAt = System.currentTimeMillis() + minutes * 60_000L;
        broadcast("raid-start", "minutes", String.valueOf(minutes));
        spawnPart(f, 0);
    }

    /** Despierta la parte i: un jefe quieto en su sitio del árbol. Su muerte abre la siguiente fase. */
    private void spawnPart(Fight f, int i) {
        if (f.over || fight != f) {
            return;
        }
        Map<?, ?> m = parts().get(i);
        String id = String.valueOf(m.get("jefe"));
        Location at = f.center.clone().add(offset(m, 0), offset(m, 1), offset(m, 2));
        Bosses.Active a = plugin.bosses().spawn(id, at, won -> partEnd(f, i, won));
        if (a == null) {
            plugin.getLogger().warning("Raid: falta jefes." + id + " en el config.");
            finish(f, false, true);
            return;
        }
        a.noReward = true;
        f.part = a;
        plugin.bosses().scaleHealth(a, Math.max(1, f.people), cfg().getDouble("vida-por-jugador", 0.10));
        if (!Boolean.parseBoolean(String.valueOf(m.containsKey("ia") ? m.get("ia") : "false")) && a.entity instanceof Mob mob) {
            mob.setAI(false);
        }
        AttributeInstance scale = a.entity.getAttribute(Attribute.SCALE);
        double s = number(m.get("escala"), 1);
        if (scale != null && s > 0) {
            scale.setBaseValue(Math.min(8, s));
        }
        Object model = m.get("modelo");
        if (model != null && plugin.models() != null) {
            plugin.models().attach(a.entity, String.valueOf(model));
        }
        Title t = Title.title(plugin.text("raid-phase", "phase", String.valueOf(i + 1), "phases", String.valueOf(parts().size())),
                plugin.text("raid-phase-" + (i + 1)),
                Title.Times.times(Duration.ofMillis(300), Duration.ofMillis(2500), Duration.ofMillis(500)));
        for (Player p : fighters(f)) {
            p.showTitle(t);
        }
        at.getWorld().playSound(at, Sound.ENTITY_WARDEN_EMERGE, 2f, 0.6f);
        at.getWorld().spawnParticle(Particle.SCULK_SOUL, at.clone().add(0, 1, 0), 60, 1.5, 1.5, 1.5, 0.02);
    }

    private static double offset(Map<?, ?> m, int axis) {
        Object pos = m.get("pos");
        if (pos instanceof List<?> l && l.size() > axis) {
            return number(l.get(axis), 0);
        }
        return 0;
    }

    private static double number(Object o, double def) {
        if (o instanceof Number n) {
            return n.doubleValue();
        }
        try {
            return o == null ? def : Double.parseDouble(String.valueOf(o));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private void partEnd(Fight f, int i, boolean won) {
        Bosses.Active a = f.part;
        if (a != null) {
            a.damage.forEach((k, v) -> f.damage.merge(k, v, Double::sum));
        }
        f.part = null;
        if (f.over || fight != f) {
            return;
        }
        if (!won) {
            finish(f, false, false);
            return;
        }
        f.broken = i + 1;
        Location at = a == null ? f.center : a.entity.getLocation();
        wither(at);
        if (f.broken >= parts().size()) {
            finish(f, true, false);
            return;
        }
        for (Player p : fighters(f)) {
            plugin.send(p, "raid-part-down", "down", String.valueOf(f.broken), "parts", String.valueOf(parts().size()));
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> spawnPart(f, f.broken), 100L);
    }

    /** La parte rota se seca: suelo de alma y rosas marchitas alrededor. */
    private static void wither(Location at) {
        World w = at.getWorld();
        for (int x = -2; x <= 2; x++) {
            for (int z = -2; z <= 2; z++) {
                if (x * x + z * z <= 5) {
                    w.getBlockAt(at.getBlockX() + x, FLOOR_Y - 1, at.getBlockZ() + z).setType(Material.SOUL_SOIL, false);
                    if ((x + z) % 2 == 0 && w.getBlockAt(at.getBlockX() + x, FLOOR_Y, at.getBlockZ() + z).getType().isAir()) {
                        w.getBlockAt(at.getBlockX() + x, FLOOR_Y, at.getBlockZ() + z).setType(Material.WITHER_ROSE, false);
                    }
                }
            }
        }
        w.spawnParticle(Particle.EXPLOSION_EMITTER, at.clone().add(0, 1, 0), 1);
        w.playSound(at, Sound.ENTITY_ZOMBIE_BREAK_WOODEN_DOOR, 2f, 0.5f);
    }

    /** Fin. quiet: sin premio ni aviso (apagado, pocos jugadores). */
    private void finish(Fight f, boolean won, boolean quiet) {
        if (f.over) {
            return;
        }
        f.over = true;
        quiet |= !plugin.isEnabled();
        if (f.part != null && f.part.entity.isValid()) {
            f.part.entity.remove();   // Bosses lo cierra y llama a partEnd, que ya no hace nada
        }
        if (!quiet) {
            if (won) {
                broadcast("raid-won");
                reward(f);
            } else {
                broadcast("raid-lost", "down", String.valueOf(f.broken), "parts", String.valueOf(parts().size()));
            }
        }
        List<Player> back = fighters(f);
        Runnable out = () -> {
            for (Player p : back) {
                out(p);
            }
            if (fight == f) {
                fight = null;
            }
        };
        if (quiet) {
            out.run();
        } else {
            Bukkit.getScheduler().runTaskLater(plugin, out, won ? 300L : 100L);
        }
    }

    /** Solo quien sigue en la raid y llegó a contribucion-minima del daño total. */
    private void reward(Fight f) {
        double total = f.damage.values().stream().mapToDouble(Double::doubleValue).sum();
        if (total <= 0) {
            return;
        }
        double min = cfg().getDouble("premio.contribucion-minima", 0.02);
        long pool = EconomyService.cents(cfg().getDouble("premio.dinero", 40_000));
        String season = plugin.getConfig().getString("temporada.nombre", "temporada").toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
        String title = "raid:" + season;
        String titleName = plugin.titles() == null ? title : plugin.titles().name(title);
        String cosmetic = cfg().getString("premio.cosmetico", "");
        for (Player p : fighters(f)) {
            double share = f.damage.getOrDefault(p.getUniqueId(), 0d) / total;
            long cents = RaidRules.payout(pool, share, min);
            if (share < min) {
                plugin.send(p, "raid-no-reward", "percent", String.valueOf(Math.round(min * 100)));
                continue;
            }
            double paid = plugin.shop().pay(p, EconomyService.dollars(cents), "raid", "raid:" + f.start.toLocalDate());
            plugin.send(p, "raid-reward", "money", plugin.shop().money(paid), "percent", String.valueOf(Math.round(share * 100)));
            if (plugin.titles() != null) {
                plugin.titles().award(p, title, titleName);
            }
            if (!cosmetic.isEmpty() && plugin.cosmetics() != null) {
                plugin.cosmetics().grant(p.getUniqueId(), cosmetic, "raid", isNew -> {
                    if (Boolean.TRUE.equals(isNew) && p.isOnline()) {
                        plugin.send(p, "raid-cosmetic", "name", cosmeticName(cosmetic));
                    }
                });
            }
            if (plugin.pass() != null) {
                plugin.pass().xp(p, "raid");
            }
            plugin.progress().seasonPoints(p, cfg().getInt("premio.puntos-temporada", 30));
            if (plugin.relics() != null) {
                plugin.relics().roll(p, "raid", 0);
            }
        }
    }

    private String cosmeticName(String id) {
        return plugin.getConfig().getString("cosmeticos.lista." + id + ".nombre", id);
    }

    private void broadcast(String key, String... pairs) {
        for (Player p : Bukkit.getOnlinePlayers()) {
            plugin.send(p, key, pairs);
        }
    }

    private List<Player> fighters(Fight f) {
        List<Player> out = new ArrayList<>();
        for (UUID id : f.players) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                out.add(p);
            }
        }
        return out;
    }

    private int people(List<Player> ps) {
        AntiAlt alt = plugin.antiAlt();
        int n = 0;
        outer:
        for (int i = 0; i < ps.size(); i++) {
            for (int j = 0; j < i && alt != null; j++) {
                if (alt.samePerson(ps.get(i), ps.get(j))) {
                    continue outer;
                }
            }
            n++;
        }
        return n;
    }

    // ---------------------------------------------------------------- jugadores

    private void join(Player p) {
        Fight f = fight;
        if (f == null || f.over) {
            plugin.send(p, "raid-not-open", "when", nextText());
            return;
        }
        if (plugin.combat() != null && plugin.combat().tagged(p.getUniqueId())) {
            plugin.send(p, "combat-blocked", "segundos", String.valueOf(plugin.combat().secondsLeft(p.getUniqueId())));
            return;
        }
        if (plugin.remix() != null && plugin.remix().inFight(p.getUniqueId())) {
            plugin.send(p, "raid-busy");
            return;
        }
        if (!f.players.contains(p.getUniqueId())) {
            if (!RaidRules.room(fighters(f).size(), cfg().getInt("maximo-jugadores", 20))) {
                plugin.send(p, "raid-full", "max", String.valueOf(cfg().getInt("maximo-jugadores", 20)));
                return;
            }
            returns.put(p.getUniqueId(), p.getLocation());
            f.players.add(p.getUniqueId());
        }
        p.teleportAsync(spawnPoint(f));
        plugin.send(p, "raid-joined");
    }

    private Location spawnPoint(Fight f) {
        double a = Math.PI / 2 + (Math.random() - 0.5) * Math.PI / 2;   // del lado sur, frente al árbol
        Location l = f.center.clone().add(Math.cos(a) * (RADIUS - 5), 0, Math.sin(a) * (RADIUS - 5));
        l.setYaw(180);
        return l;
    }

    private void out(Player p) {
        if (fight != null) {
            fight.players.remove(p.getUniqueId());
        }
        Location back = returns.remove(p.getUniqueId());
        if (plugin.remix() != null && plugin.remix().isArena(p.getWorld())) {
            p.teleportAsync(back != null && back.getWorld() != null ? back : plugin.spawn());
        }
    }

    // ---------------------------------------------------------------- el árbol

    /** Arena redonda con cúpula de barrera y un árbol colosal de bloques (tronco 5×5, copa de verruga y raíces). */
    private void build(Location c) {
        World w = c.getWorld();
        int cx = c.getBlockX();
        int cz = c.getBlockZ();
        for (int x = -RADIUS - 1; x <= RADIUS + 1; x++) {
            for (int z = -RADIUS - 1; z <= RADIUS + 1; z++) {
                double d = Math.sqrt(x * x + z * z);
                if (d > RADIUS + 1) {
                    continue;
                }
                boolean edge = d > RADIUS;
                Material floor = Math.floorMod(x * 5 + z * 7, 13) == 0 ? Material.SCULK
                        : (x + z) % 4 == 0 ? Material.ROOTED_DIRT : Material.MUD;
                w.getBlockAt(cx + x, FLOOR_Y - 1, cz + z).setType(edge ? Material.POLISHED_BLACKSTONE_BRICKS : floor, false);
                w.getBlockAt(cx + x, FLOOR_Y + HEIGHT, cz + z).setType(Material.BARRIER, false);
                if (edge) {
                    for (int y = 0; y < HEIGHT; y++) {
                        w.getBlockAt(cx + x, FLOOR_Y + y, cz + z).setType(y < 4 ? Material.MANGROVE_ROOTS : Material.BARRIER, false);
                    }
                }
            }
        }
        // tronco
        for (int y = 0; y < 22; y++) {
            for (int x = -2; x <= 2; x++) {
                for (int z = -2; z <= 2; z++) {
                    if (Math.abs(x) == 2 && Math.abs(z) == 2 && y > 3) {
                        continue;
                    }
                    w.getBlockAt(cx + x, FLOOR_Y + y, cz + z).setType(y % 5 == 2 && x == 0 ? Material.CRYING_OBSIDIAN : Material.MANGROVE_WOOD, false);
                }
            }
        }
        // copa
        for (int x = -10; x <= 10; x++) {
            for (int y = 0; y <= 8; y++) {
                for (int z = -10; z <= 10; z++) {
                    double d = (x * x + z * z) / 100.0 + (y - 3) * (y - 3) / 25.0;
                    if (d <= 1 && Math.floorMod(x * 3 + y * 5 + z * 7, 6) != 0) {
                        w.getBlockAt(cx + x, FLOOR_Y + 20 + y, cz + z).setType(y > 5 ? Material.WARPED_WART_BLOCK : Material.NETHER_WART_BLOCK, false);
                    }
                }
            }
        }
        // raíces que salen del tronco en diagonal (las partes van en los cuatro lados rectos, sin bloques encima)
        int[][] dirs = {{1, 1}, {-1, 1}, {1, -1}, {-1, -1}};
        for (int[] dir : dirs) {
            for (int i = 2; i <= 8; i++) {
                int h = Math.max(0, 3 - i / 3);
                for (int y = 0; y <= h; y++) {
                    w.getBlockAt(cx + dir[0] * i, FLOOR_Y + y, cz + dir[1] * i).setType(Material.MANGROVE_ROOTS, false);
                }
            }
        }
        w.getBlockAt(cx, FLOOR_Y - 1, cz).setType(Material.CRYING_OBSIDIAN, false);   // marca de "ya construida"
        for (int i = 0; i < 12; i++) {
            double a = i * Math.PI / 6;
            w.getBlockAt(cx + (int) Math.round(Math.cos(a) * (RADIUS - 3)), FLOOR_Y, cz + (int) Math.round(Math.sin(a) * (RADIUS - 3)))
                    .setType(Material.SHROOMLIGHT, false);
        }
    }

    // ---------------------------------------------------------------- comandos

    private String nextText() {
        if (!unlockedNow()) {
            LocalDate start = seasonStart();
            if (start == null) {
                return "sin fecha (falta temporada.inicio)";
            }
            LocalDateTime n = RaidRules.next(now(), window(), start, seasonEnd(), unlockWeek());
            return n == null ? "ya no hay más esta temporada" : WHEN.format(n);
        }
        LocalDateTime n = RaidRules.next(now(), window(), seasonStart(), seasonEnd(), unlockWeek());
        return n == null ? "ya no hay más esta temporada" : WHEN.format(n);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            plugin.send(sender, "only-players");
            return true;
        }
        if (!enabled()) {
            plugin.send(p, "raid-off");
            return true;
        }
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "unirse", "entrar" -> join(p);
            case "salir" -> {
                if (fight != null && fight.players.contains(p.getUniqueId())) {
                    out(p);
                    plugin.send(p, "raid-left");
                } else {
                    plugin.send(p, "raid-not-in");
                }
            }
            default -> {
                Fight f = fight;
                String state;
                if (f != null && !f.over) {
                    state = f.began ? "¡en curso! Fase " + (f.broken + 1) + " de " + parts().size() + ". /raid unirse"
                            : "abierta: entra con /raid unirse (" + fighters(f).size() + "/" + cfg().getInt("maximo-jugadores", 20) + ")";
                } else {
                    state = "próxima: " + nextText();
                }
                plugin.send(p, "raid-info", "state", state, "min", String.valueOf(cfg().getInt("minimo-jugadores", 10)),
                        "max", String.valueOf(cfg().getInt("maximo-jugadores", 20)), "week", String.valueOf(unlockWeek()));
            }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        return args.length == 1 ? List.of("unirse", "salir") : List.of();
    }

    /** /ns raid: abre la raid ya (sin esperar la semana ni el mínimo), empieza en 1 minuto. */
    String force() {
        if (!enabled()) {
            return "raid-temporada.activado es false";
        }
        if (fight != null && !fight.over) {
            return "ya hay una raid en curso";
        }
        if (plugin.remix() != null && plugin.remix().busy()) {
            return "hay un Wither de Raíces en curso";
        }
        open(now().plusMinutes(1), true);
        return fight == null ? "no se pudo crear la arena" : null;
    }

    // ---------------------------------------------------------------- eventos

    @EventHandler(priority = EventPriority.HIGH)
    public void onRespawn(PlayerRespawnEvent e) {
        Fight f = fight;
        if (f != null && !f.over && f.players.contains(e.getPlayer().getUniqueId())) {
            e.setRespawnLocation(spawnPoint(f));
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        if (fight != null) {
            fight.players.remove(e.getPlayer().getUniqueId());
        }
    }
}
