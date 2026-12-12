package com.minecaftnetwork.survival;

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
import org.bukkit.Bukkit;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.scheduler.BukkitTask;

/**
 * T5.8: jefes vanilla remezclados, solo en eventos programados.
 *
 * <p>Wither de Raíces: evento mensual (por defecto el primer sábado). Se avisa antes; con /desafio unirse se entra a una
 * arena cerrada en un mundo vacío aparte. Tiene 3 cabezas (cada tramo de vida es una cabeza que cae por separado) y
 * raíces que atrapan, todo avisado antes. En la arena no se pierde el inventario.
 *
 * <p>Guardián Profundo: la mazmorra "ciudad-antigua" (instancia) solo se abre en su ventana (por defecto los domingos).
 * Un Warden con pulso de sculk avisado. Botín cosmético: título.
 */
final class RemixBosses implements Listener, TabExecutor {

    static final String WITHER = "wither-raices";
    static final String GUARDIAN = "guardian-profundo";
    private static final int FLOOR_Y = 64;
    private static final int RADIUS = 28;
    private static final int HEIGHT = 24;
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEEE d 'de' MMMM, HH:mm", Locale.forLanguageTag("es-MX"));

    /** El Wither en curso (o en espera, entre el aviso y el inicio). */
    private static final class Fight {
        final LocalDateTime start;
        final Location center;
        final Set<UUID> players = new HashSet<>();
        Bosses.Active boss;
        long endsAt;
        boolean forced;
        boolean over;

        Fight(LocalDateTime start, Location center) {
            this.start = start;
            this.center = center;
        }
    }

    private final NetworkSurvival plugin;
    private final Map<UUID, Location> returns = new HashMap<>();
    private final Set<LocalDateTime> claiming = new HashSet<>();
    private final Set<LocalDateTime> done = new HashSet<>();
    private Fight fight;
    private long guardianForcedUntil;
    private boolean guardianAnnounced;
    private BukkitTask task;

    RemixBosses(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    private ConfigurationSection cfg() {
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("jefes-remezclados");
        return c == null ? plugin.getConfig().createSection("jefes-remezclados") : c;
    }

    private ConfigurationSection cfg(String event) {
        ConfigurationSection c = cfg().getConfigurationSection(event);
        return c == null ? cfg().createSection(event) : c;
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

    private SiegeRules.Window window(String event) {
        return SiegeRules.parse(cfg(event).getString("ventana", ""));
    }

    private int week(String event) {
        return cfg(event).getInt("semana", 0);
    }

    private String worldName() {
        return cfg().getString("mundo", "jefes-evento");
    }

    boolean isArena(World w) {
        return w != null && w.getName().equals(worldName());
    }

    void start() {
        stop();
        if (!enabled()) {
            return;
        }
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L * 30, 20L * 10);
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        if (fight != null) {
            end(fight, false, true);
        }
    }

    // ---------------------------------------------------------------- consultas (Dungeons y Raid las usan)

    /** ¿Está en el Wither de Raíces? */
    boolean inFight(UUID id) {
        Fight f = fight;
        return f != null && !f.over && f.players.contains(id);
    }

    /** ¿Hay un Wither abierto o en curso? */
    boolean busy() {
        return fight != null && !fight.over;
    }

    /** ¿Está abierta la ventana de ese evento ahora? (o forzada con /ns desafio) */
    boolean open(String event) {
        if (!enabled()) {
            return false;
        }
        if (GUARDIAN.equals(event) && System.currentTimeMillis() < guardianForcedUntil) {
            return true;
        }
        return RemixRules.current(now(), window(event), week(event)) != null;
    }

    /** "domingo 13 de diciembre, 17:00" o "sin fecha". */
    String nextText(String event) {
        LocalDateTime n = RemixRules.next(now(), window(event), week(event));
        return n == null ? "sin fecha" : WHEN.format(n);
    }

    // ---------------------------------------------------------------- cada 10 segundos

    private void tick() {
        LocalDateTime now = now();
        // Wither de Raíces
        if (fight == null) {
            LocalDateTime next = RemixRules.next(now, window(WITHER), week(WITHER));
            LocalDateTime cur = RemixRules.current(now, window(WITHER), week(WITHER));
            int lead = cfg().getInt("anuncio-previo-minutos", 30);
            if (next != null && RemixRules.announce(now, next, lead) && !done.contains(next)) {
                prepare(next, false);
            } else if (cur != null && !done.contains(cur) && now.isBefore(cur.plusMinutes(5))) {
                prepare(cur, false);   // el servidor arrancó justo a la hora: aún se puede
            }
        } else if (!fight.over) {
            step(fight, now);
        }
        // Guardián Profundo: aviso al abrir su ventana
        boolean g = open(GUARDIAN);
        if (g && !guardianAnnounced) {
            guardianAnnounced = true;
            for (Player p : Bukkit.getOnlinePlayers()) {
                plugin.send(p, "remix-guardian-open", "until", cfg(GUARDIAN).getString("ventana", ""));
            }
        } else if (!g) {
            guardianAnnounced = false;
        }
    }

    /** Arma la arena y abre /desafio unirse. Una sola vez por fecha, aunque haya otro servidor con el mismo plugin. */
    private void prepare(LocalDateTime start, boolean force) {
        if (!claiming.add(start)) {
            return;
        }
        AsyncDb db = plugin.dataLayer() == null ? null : plugin.dataLayer().db();
        if (db == null || force) {
            open(start, force);
            return;
        }
        long period = start.toLocalDate().toEpochDay();
        db.onMain(db.transaction(c -> Jobs.claim(c, "remezcla-wither", period)), ok -> {
            done.add(start);
            if (Boolean.TRUE.equals(ok) && fight == null) {
                open(start, false);
            }
        }, "Wither de Raíces");
    }

    private void open(LocalDateTime start, boolean force) {
        done.add(start);
        World w = arena();
        if (w == null) {
            return;
        }
        Location c = new Location(w, 0.5, FLOOR_Y, 0.5);
        if (w.getBlockAt(0, FLOOR_Y - 1, 0).getType() != Material.ROOTED_DIRT) {
            build(c);
        }
        fight = new Fight(start, c);
        fight.forced = force;
        long minutes = Math.max(0, java.time.Duration.between(now(), start).toMinutes());
        for (Player p : Bukkit.getOnlinePlayers()) {
            plugin.send(p, "remix-wither-soon", "minutes", String.valueOf(minutes));
        }
    }

    private void step(Fight f, LocalDateTime now) {
        if (f.boss == null) {
            if (!f.forced && now.isBefore(f.start)) {
                return;
            }
            begin(f);
            return;
        }
        if (System.currentTimeMillis() > f.endsAt && f.boss.entity.isValid()) {
            f.boss.entity.remove();   // Bosses lo da por perdido y llama a end(false)
        }
    }

    private void begin(Fight f) {
        List<Player> in = fighters(f);
        int min = cfg(WITHER).getInt("minimo-jugadores", 3);
        if (!f.forced && people(in) < min) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                plugin.send(p, "remix-wither-few", "min", String.valueOf(min));
            }
            end(f, false, true);
            return;
        }
        Location at = f.center.clone().add(0, 6, 0);
        Bosses.Active a = plugin.bosses().spawn(WITHER, at, won -> end(f, won, false));
        if (a == null) {
            plugin.getLogger().warning("Wither de Raíces: falta jefes." + WITHER + " en el config.");
            end(f, false, true);
            return;
        }
        f.boss = a;
        plugin.bosses().scaleHealth(a, Math.max(1, people(in)), cfg(WITHER).getDouble("vida-por-jugador", 0.15));
        f.endsAt = System.currentTimeMillis() + Math.max(5, cfg(WITHER).getInt("duracion-minutos", 30)) * 60_000L;
        for (Player p : Bukkit.getOnlinePlayers()) {
            plugin.send(p, "remix-wither-start", "minutes", String.valueOf(cfg(WITHER).getInt("duracion-minutos", 30)));
        }
    }

    /** Fin del Wither. quiet: sin premio ni aviso de derrota (apagado, pocos jugadores). */
    private void end(Fight f, boolean won, boolean quiet) {
        if (f.over) {
            return;
        }
        f.over = true;
        quiet |= !plugin.isEnabled();   // apagando el servidor: sin avisos ni tareas nuevas
        if (f.boss != null && f.boss.entity.isValid()) {
            f.boss.entity.remove();
        }
        if (!quiet) {
            if (won) {
                String title = "jefe:" + WITHER;
                String name = plugin.titles() == null ? WITHER : plugin.titles().name(title);
                for (Player p : fighters(f)) {
                    if (f.boss != null && f.boss.damage.getOrDefault(p.getUniqueId(), 0d) > 0) {
                        if (plugin.titles() != null) {
                            plugin.titles().award(p, title, name);
                        }
                        if (plugin.pass() != null) {
                            plugin.pass().xp(p, "jefe-mundo");
                        }
                    }
                }
            } else {
                for (Player p : Bukkit.getOnlinePlayers()) {
                    plugin.send(p, "remix-wither-lost");
                }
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
        if (quiet || !plugin.isEnabled()) {
            out.run();
        } else {
            Bukkit.getScheduler().runTaskLater(plugin, out, won ? 200L : 60L);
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

    /** Personas distintas (dos cuentas que parecen la misma persona cuentan una). */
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
            plugin.send(p, "remix-not-open", "when", nextText(WITHER));
            return;
        }
        if (plugin.combat() != null && plugin.combat().tagged(p.getUniqueId())) {
            plugin.send(p, "combat-blocked", "segundos", String.valueOf(plugin.combat().secondsLeft(p.getUniqueId())));
            return;
        }
        if (plugin.raid() != null && plugin.raid().allowed(p.getUniqueId())) {
            plugin.send(p, "raid-busy");
            return;
        }
        if (!f.players.contains(p.getUniqueId())) {
            returns.put(p.getUniqueId(), p.getLocation());
            f.players.add(p.getUniqueId());
        }
        p.teleportAsync(spawnPoint(f));
        plugin.send(p, "remix-joined");
    }

    private Location spawnPoint(Fight f) {
        double a = Math.random() * Math.PI * 2;
        return f.center.clone().add(Math.cos(a) * (RADIUS - 6), 0, Math.sin(a) * (RADIUS - 6));
    }

    private void out(Player p) {
        if (fight != null) {
            fight.players.remove(p.getUniqueId());
        }
        Location back = returns.remove(p.getUniqueId());
        if (isArena(p.getWorld())) {
            p.teleportAsync(back != null && back.getWorld() != null ? back : plugin.spawn());
        }
    }

    // ---------------------------------------------------------------- arena

    World arena() {
        World w = Bukkit.getWorld(worldName());
        if (w == null) {
            try {
                w = new WorldCreator(worldName()).environment(World.Environment.NORMAL).generator(new Dungeons.Empty())
                        .generateStructures(false).createWorld();
            } catch (RuntimeException e) {
                plugin.getLogger().severe("No se pudo crear el mundo de jefes de evento: " + e.getMessage());
                return null;
            }
            if (w != null) {
                w.setGameRule(GameRule.KEEP_INVENTORY, true);
                w.setTime(18000);
            }
        }
        return w;
    }

    /** Arena redonda de radio 28 con suelo de raíces y cúpula de barrera (el Wither no puede salir ni romperla). */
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
                Material floor = Math.floorMod(x * 7 + z * 3, 11) == 0 ? Material.MOSS_BLOCK
                        : (x + z) % 3 == 0 ? Material.ROOTED_DIRT : Material.MUD_BRICKS;
                w.getBlockAt(cx + x, FLOOR_Y - 1, cz + z).setType(edge ? Material.POLISHED_BLACKSTONE_BRICKS : floor, false);
                w.getBlockAt(cx + x, FLOOR_Y + HEIGHT, cz + z).setType(Material.BARRIER, false);
                if (edge) {
                    for (int y = 0; y < HEIGHT; y++) {
                        w.getBlockAt(cx + x, FLOOR_Y + y, cz + z).setType(y < 3 ? Material.MANGROVE_ROOTS : Material.BARRIER, false);
                    }
                }
            }
        }
        w.getBlockAt(cx, FLOOR_Y - 1, cz).setType(Material.ROOTED_DIRT, false);   // marca de "ya construida"
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4;
            int x = cx + (int) Math.round(Math.cos(a) * (RADIUS - 3));
            int z = cz + (int) Math.round(Math.sin(a) * (RADIUS - 3));
            w.getBlockAt(x, FLOOR_Y, z).setType(Material.SHROOMLIGHT, false);
        }
    }

    // ---------------------------------------------------------------- comando /desafio

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            plugin.send(sender, "only-players");
            return true;
        }
        if (!enabled()) {
            plugin.send(p, "remix-off");
            return true;
        }
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "unirse", "entrar" -> join(p);
            case "salir" -> {
                if (fight != null && fight.players.contains(p.getUniqueId())) {
                    out(p);
                    plugin.send(p, "remix-left");
                } else {
                    plugin.send(p, "remix-not-in");
                }
            }
            default -> info(p);
        }
        return true;
    }

    private void info(Player p) {
        plugin.send(p, "remix-header");
        String wither = fight != null && !fight.over
                ? (fight.boss == null ? "abierto: entra con /desafio unirse" : "¡en curso! /desafio unirse")
                : "próximo: " + nextText(WITHER);
        plugin.send(p, "remix-line", "name", nameOf(WITHER), "state", wither);
        String guardian = open(GUARDIAN) ? "abierto ahora: /mazmorra entrar " + cfg(GUARDIAN).getString("mazmorra", "ciudad-antigua")
                : "próximo: " + nextText(GUARDIAN);
        plugin.send(p, "remix-line", "name", nameOf(GUARDIAN), "state", guardian);
    }

    private String nameOf(String bossId) {
        return Botanic.MM.stripTags(plugin.getConfig().getString("jefes." + bossId + ".nombre", bossId));
    }

    /** /ns desafio wither|guardian: empieza el Wither ya (sin mínimo) o abre la Ciudad Antigua 60 min. */
    String force(String what) {
        if (!enabled()) {
            return "jefes-remezclados.activado es false";
        }
        if (what.startsWith("g")) {
            guardianForcedUntil = System.currentTimeMillis() + 60 * 60_000L;
            return null;
        }
        if (fight != null && !fight.over) {
            return "ya hay un Wither en curso";
        }
        if (plugin.raid() != null && plugin.raid().busy()) {
            return "hay una raid en curso";
        }
        LocalDateTime start = now().plusMinutes(1);
        claiming.add(start);
        open(start, true);
        return fight == null ? "no se pudo crear la arena" : null;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        return args.length == 1 ? List.of("unirse", "salir") : List.of();
    }

    // ---------------------------------------------------------------- eventos

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        Fight f = fight;
        if (f != null && !f.over && f.players.contains(e.getPlayer().getUniqueId())) {
            e.setRespawnLocation(spawnPoint(f));
        } else if (isArena(e.getRespawnLocation().getWorld())) {
            e.setRespawnLocation(plugin.spawn());
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        if (fight != null) {
            fight.players.remove(e.getPlayer().getUniqueId());
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (isArena(p.getWorld())) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (p.isOnline() && isArena(p.getWorld())) {
                    Location back = returns.remove(p.getUniqueId());
                    p.teleportAsync(back != null && back.getWorld() != null ? back : plugin.spawn());
                }
            });
        }
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onTeleport(PlayerTeleportEvent e) {
        if (e.getTo() == null || !isArena(e.getTo().getWorld()) || isArena(e.getFrom().getWorld())) {
            return;
        }
        Fight f = fight;
        boolean ok = (f != null && !f.over && f.players.contains(e.getPlayer().getUniqueId()))
                || (plugin.raid() != null && plugin.raid().allowed(e.getPlayer().getUniqueId()));
        if (!ok && !e.getPlayer().hasPermission("networksurvival.admin")) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (isArena(e.getBlock().getWorld()) && !e.getPlayer().hasPermission("networksurvival.admin")) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (isArena(e.getBlock().getWorld()) && !e.getPlayer().hasPermission("networksurvival.admin")) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onSpawn(CreatureSpawnEvent e) {
        if (isArena(e.getLocation().getWorld()) && e.getSpawnReason() == CreatureSpawnEvent.SpawnReason.NATURAL) {
            e.setCancelled(true);
        }
    }
}
