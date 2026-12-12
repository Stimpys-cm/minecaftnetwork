package com.minecaftnetwork.survival;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.WorldCreator;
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
 * T5.5: Guerras de Asedio entre naciones nuevas, en una arena aparte (mundo vacío {@code asedio}; ningún bloque del
 * mundo de juego cambia). La capital declara con {@code /nacion guerra declarar <nación>}: cuesta (se destruye) de la
 * tesorería de la nación y la guerra queda para la primera ventana (sábado 19:00–21:00) que empiece 48 h después o más.
 * En la ventana, los ciudadanos de las dos naciones entran con {@code /nacion guerra unirse}. El atacante gana si
 * mantiene el núcleo solo {@code segundos-captura} (como el KOTH); si se acaba el tiempo, gana el defensor. Morir no
 * cuesta nada (se reaparece en la base del equipo). Premio: la nación ganadora tiene +10 % de esencias en el mundo de
 * recursos durante 7 días.
 */
final class Sieges implements Listener {

    private static final int HALF = 30;
    private static final int FLOOR_Y = 64;

    static final class Active {
        final SiegeStore.War war;
        final Location center;
        final long endsAt;
        KothRules.State state = KothRules.State.EMPTY;

        Active(SiegeStore.War war, Location center, long endsAt) {
            this.war = war;
            this.center = center;
            this.endsAt = endsAt;
        }
    }

    private final NetworkSurvival plugin;
    private List<SiegeStore.War> open = List.of();
    private final Map<Long, Active> active = new HashMap<>();
    private final Map<UUID, Long> fighters = new HashMap<>();
    private final Map<UUID, Location> returns = new HashMap<>();
    private final Set<Long> warned = new HashSet<>();
    private final Set<Long> starting = new HashSet<>();
    private Map<Integer, Long> bonuses = Map.of();
    private BukkitTask task;
    private long lastLoad;

    Sieges(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    private ConfigurationSection cfg() {
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("naciones.nuevas.asedio");
        return c == null ? plugin.getConfig().createSection("naciones.nuevas.asedio") : c;
    }

    private AsyncDb db() {
        return plugin.dataLayer() == null ? null : plugin.dataLayer().db();
    }

    boolean enabled() {
        return cfg().getBoolean("activado", true) && db() != null;
    }

    private String worldName() {
        return cfg().getString("mundo", "asedio");
    }

    boolean isArena(World w) {
        return w != null && w.getName().equals(worldName());
    }

    private ZoneId zone() {
        try {
            return ZoneId.of(plugin.getConfig().getString("calendario.zona-horaria", "America/Mexico_City"));
        } catch (RuntimeException e) {
            return ZoneId.systemDefault();
        }
    }

    void start() {
        stop();
        if (!enabled()) {
            return;
        }
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 40L, 40L);
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        for (UUID id : new ArrayList<>(fighters.keySet())) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                out(p);
            }
        }
        active.clear();
    }

    /** T5.5: premio del asedio (+% esencias en el mundo de recursos). 1 = sin premio. */
    double essenceBonus(Player p) {
        if (bonuses.isEmpty() || plugin.resources() == null || !plugin.resources().isResourceWorld(p.getWorld()) || plugin.nations() == null) {
            return 1.0;
        }
        CityLands.CityInfo c = plugin.cityLands() == null ? null : plugin.cityLands().cityOf(p.getUniqueId());
        NationStore.Nation n = c == null ? null : plugin.nations().nationOf(c.id());
        Long until = n == null ? null : bonuses.get(n.id());
        return until != null && until > System.currentTimeMillis() ? 1.0 + cfg().getDouble("premio-esencias", 0.10) : 1.0;
    }

    private List<SiegeRules.Window> windows() {
        List<SiegeRules.Window> out = new ArrayList<>();
        for (String s : cfg().getStringList("ventanas")) {
            SiegeRules.Window w = SiegeRules.parse(s);
            if (w != null) {
                out.add(w);
            }
        }
        return out;
    }

    private long durationMs() {
        return Math.max(5, cfg().getInt("duracion-minutos", 60)) * 60_000L;
    }

    // ---------------------------------------------------------------- comando (desde /nacion guerra)

    void command(Player p, CityLands.CityInfo city, String[] args) {
        if (!enabled()) {
            plugin.send(p, "siege-off");
            return;
        }
        String sub = args.length < 2 ? "" : args[1].toLowerCase(java.util.Locale.ROOT);
        switch (sub) {
            case "declarar" -> declare(p, city, args.length > 2 ? args[2] : "");
            case "unirse" -> join(p, city);
            case "salir" -> {
                if (fighters.containsKey(p.getUniqueId())) {
                    out(p);
                } else {
                    plugin.send(p, "siege-not-in");
                }
            }
            default -> status(p);
        }
    }

    private String nationName(int id) {
        NationStore.Nation n = plugin.nations() == null ? null : plugin.nations().nation(id);
        return n == null ? "#" + id : n.name();
    }

    private void status(Player p) {
        if (open.isEmpty()) {
            plugin.send(p, "siege-none");
            return;
        }
        for (SiegeStore.War w : open) {
            LocalDateTime t = LocalDateTime.ofInstant(Instant.ofEpochMilli(w.startsAt()), zone());
            plugin.send(p, "siege-line", "attacker", nationName(w.attacker()), "defender", nationName(w.defender()),
                    "when", String.format("%02d/%02d %02d:%02d", t.getDayOfMonth(), t.getMonthValue(), t.getHour(), t.getMinute()),
                    "state", active.containsKey(w.id()) ? "¡en curso! /nacion guerra unirse" : "programada");
        }
    }

    private void declare(Player p, CityLands.CityInfo city, String target) {
        NationStore.Nation mine = plugin.nations().nationOf(city.id());
        NationStore.Nation other = plugin.nations().nationByName(target);
        long cost = EconomyService.cents(cfg().getDouble("costo-declaracion", 50000));
        boolean pending = mine != null && other != null && open.stream().anyMatch(w ->
                (w.attacker() == mine.id() && w.defender() == other.id()) || (w.attacker() == other.id() && w.defender() == mine.id()));
        String why = SiegeRules.cannotDeclare(mine == null ? 0 : mine.id(), other == null ? 0 : other.id(),
                mine != null && mine.capital() == city.id() && p.getUniqueId().equals(city.mayor()), mine == null ? 0 : mine.treasury(), cost, pending);
        if (why != null) {
            plugin.send(p, "siege-cannot-" + why, "money", plugin.shop().money(EconomyService.dollars(cost)));
            return;
        }
        LocalDateTime start = SiegeRules.nextStart(LocalDateTime.now(zone()), windows(), Duration.ofHours(cfg().getInt("declaracion-horas", 48)));
        if (start == null) {
            plugin.send(p, "siege-off");
            return;
        }
        long startsAt = start.atZone(zone()).toInstant().toEpochMilli();
        long now = System.currentTimeMillis();
        AsyncDb db = db();
        db.onMain(db.transaction(c -> SiegeStore.declare(c, mine.id(), other.id(), cost, now, startsAt)), id -> {
            if (id == null || id <= 0) {
                plugin.send(p, id != null && id == SiegeStore.PENDING ? "siege-cannot-pendiente" : "siege-cannot-tesoreria",
                        "money", plugin.shop().money(EconomyService.dollars(cost)));
                return;
            }
            Bukkit.broadcast(plugin.text("siege-declared", "attacker", mine.name(), "defender", other.name(),
                    "when", String.format("%02d/%02d %02d:%02d", start.getDayOfMonth(), start.getMonthValue(), start.getHour(), start.getMinute())));
            plugin.nations().reload();
            lastLoad = 0;
        }, "declarar guerra");
    }

    private void join(Player p, CityLands.CityInfo city) {
        NationStore.Nation mine = plugin.nations().nationOf(city.id());
        Active a = null;
        for (Active x : active.values()) {
            if (mine != null && (x.war.attacker() == mine.id() || x.war.defender() == mine.id())) {
                a = x;
            }
        }
        if (a == null) {
            plugin.send(p, "siege-no-war");
            return;
        }
        if (plugin.combat() != null && plugin.combat().tagged(p.getUniqueId())) {
            plugin.send(p, "combat-blocked", "segundos", String.valueOf(plugin.combat().secondsLeft(p.getUniqueId())));
            return;
        }
        if (!fighters.containsKey(p.getUniqueId())) {
            returns.put(p.getUniqueId(), p.getLocation());
        }
        fighters.put(p.getUniqueId(), a.war.id());
        boolean attacker = a.war.attacker() == mine.id();
        p.teleportAsync(base(a, attacker));
        plugin.send(p, attacker ? "siege-joined-attacker" : "siege-joined-defender", "seconds", String.valueOf(cfg().getInt("segundos-captura", 300)));
    }

    private Location base(Active a, boolean attacker) {
        return a.center.clone().add(0, 1, attacker ? -(HALF - 4) : HALF - 4);
    }

    private void out(Player p) {
        fighters.remove(p.getUniqueId());
        Location back = returns.remove(p.getUniqueId());
        if (isArena(p.getWorld())) {
            p.teleportAsync(back != null && back.getWorld() != null ? back : plugin.spawn());
        }
    }

    // ---------------------------------------------------------------- arena

    private World arena() {
        World w = Bukkit.getWorld(worldName());
        if (w == null) {
            try {
                w = new WorldCreator(worldName()).environment(World.Environment.NORMAL).generator(new Dungeons.Empty())
                        .generateStructures(false).createWorld();
            } catch (RuntimeException e) {
                plugin.getLogger().severe("No se pudo crear el mundo de asedio: " + e.getMessage());
                return null;
            }
            if (w != null) {
                w.setGameRule(GameRule.KEEP_INVENTORY, true);
                w.setTime(6000);
            }
        }
        return w;
    }

    /** Plataforma de 61×61 con muro bajo y el núcleo en el centro (en el mundo de asedio, nunca en el de juego). */
    private void build(Location c) {
        World w = c.getWorld();
        int cx = c.getBlockX();
        int cz = c.getBlockZ();
        for (int x = -HALF - 1; x <= HALF + 1; x++) {
            for (int z = -HALF - 1; z <= HALF + 1; z++) {
                boolean edge = Math.abs(x) == HALF + 1 || Math.abs(z) == HALF + 1;
                w.getBlockAt(cx + x, FLOOR_Y - 1, cz + z).setType(edge ? Material.POLISHED_BLACKSTONE_BRICKS : Material.STONE_BRICKS, false);
                for (int y = 0; y < 4; y++) {
                    w.getBlockAt(cx + x, FLOOR_Y + y, cz + z).setType(edge ? Material.BARRIER : Material.AIR, false);
                }
            }
        }
        // coberturas simples a cada lado del núcleo
        for (int i = -1; i <= 1; i += 2) {
            for (int x = -6; x <= 6; x++) {
                w.getBlockAt(cx + x, FLOOR_Y, cz + i * 12).setType(Material.MOSSY_STONE_BRICK_WALL, false);
            }
        }
        w.getBlockAt(cx, FLOOR_Y - 1, cz).setType(Material.LODESTONE, false);
    }

    // ---------------------------------------------------------------- cada 2 segundos

    private void tick() {
        long now = System.currentTimeMillis();
        AsyncDb db = db();
        if (db == null) {
            return;
        }
        if (now - lastLoad > 60_000) {
            lastLoad = now;
            db.onMain(db.query(c -> new Object[]{SiegeStore.open(c), SiegeStore.bonuses(c, now)}), out -> {
                @SuppressWarnings("unchecked") List<SiegeStore.War> wars = (List<SiegeStore.War>) out[0];
                @SuppressWarnings("unchecked") Map<Integer, Long> b = (Map<Integer, Long>) out[1];
                open = wars;
                bonuses = b;
            }, "guerras de asedio");
        }
        for (SiegeStore.War w : open) {
            if (active.containsKey(w.id()) || starting.contains(w.id())) {
                continue;
            }
            if (w.state().equals("PROGRAMADA") && w.startsAt() - now <= 10 * 60_000L && w.startsAt() > now && warned.add(w.id())) {
                Bukkit.broadcast(plugin.text("siege-soon", "attacker", nationName(w.attacker()), "defender", nationName(w.defender())));
            }
            if (now >= w.startsAt()) {
                begin(w, now);
            }
        }
        for (Active a : new ArrayList<>(active.values())) {
            step(a, now);
        }
    }

    private void begin(SiegeStore.War w, long now) {
        AsyncDb db = db();
        starting.add(w.id());
        boolean late = now >= w.startsAt() + durationMs();
        db.onMain(db.transaction(c -> {
            if (late) {
                // el servidor estuvo apagado durante toda la guerra: gana el defensor
                return SiegeStore.finish(c, w.id(), w.defender(), now + Duration.ofDays(cfg().getInt("premio-dias", 7)).toMillis()) ? 2 : 0;
            }
            return w.state().equals("EN_CURSO") || SiegeStore.begin(c, w.id()) ? 1 : 0;
        }), r -> {
            starting.remove(w.id());
            lastLoad = 0;
            if (r == null || r == 0) {
                return;
            }
            if (r == 2) {
                Bukkit.broadcast(plugin.text("siege-end", "winner", nationName(w.defender()), "loser", nationName(w.attacker())));
                return;
            }
            World arena = arena();
            if (arena == null) {
                return;
            }
            Location center = new Location(arena, (w.id() % 8) * 400 + 0.5, FLOOR_Y, 0.5);
            build(center);
            active.put(w.id(), new Active(w, center, w.startsAt() + durationMs()));
            Bukkit.broadcast(plugin.text("siege-start", "attacker", nationName(w.attacker()), "defender", nationName(w.defender()),
                    "minutes", String.valueOf(durationMs() / 60_000)));
        }, "empezar asedio");
    }

    private void step(Active a, long now) {
        int capture = cfg().getInt("radio-captura", 5);
        Set<String> sides = new HashSet<>();
        List<Player> here = new ArrayList<>();
        for (Map.Entry<UUID, Long> e : fighters.entrySet()) {
            Player p = Bukkit.getPlayer(e.getKey());
            if (p == null || e.getValue() != a.war.id() || !isArena(p.getWorld()) || p.isDead() || p.getGameMode() == GameMode.SPECTATOR) {
                continue;
            }
            here.add(p);
            if (p.getLocation().distanceSquared(a.center) <= (double) capture * capture + 4) {
                CityLands.CityInfo c = plugin.cityLands().cityOf(p.getUniqueId());
                NationStore.Nation n = c == null ? null : plugin.nations().nationOf(c.id());
                if (n != null) {
                    sides.add("n:" + n.id());
                }
            }
        }
        a.state = KothRules.step(a.state, sides, 2);
        int need = Math.max(10, cfg().getInt("segundos-captura", 300));
        boolean attackerHolds = ("n:" + a.war.attacker()).equals(a.state.holder());
        for (int i = 0; i < 16; i++) {
            double ang = Math.PI * 2 * i / 16;
            a.center.getWorld().spawnParticle(attackerHolds ? Particle.FLAME : Particle.SOUL_FIRE_FLAME,
                    a.center.getX() + Math.cos(ang) * capture, FLOOR_Y + 0.2, a.center.getZ() + Math.sin(ang) * capture, 1, 0, 0, 0, 0);
        }
        long left = Math.max(0, a.endsAt - now);
        String bar = "<gold>Asedio</gold> <gray>· núcleo: <white>" + (a.state.holder() == null ? "libre" : attackerHolds ? "atacantes "
                + (int) a.state.seconds() + "/" + need + " s" : "defensores") + "</white> · quedan " + (left / 60_000) + ":" + String.format("%02d", (left / 1000) % 60);
        for (Player p : here) {
            p.sendActionBar(Botanic.MM.deserialize(bar));
        }
        int winner = SiegeRules.winner(a.war.attacker(), a.war.defender(), attackerHolds && a.state.seconds() >= need, now >= a.endsAt);
        if (winner != 0) {
            finish(a, winner);
        }
    }

    private void finish(Active a, int winner) {
        active.remove(a.war.id());
        AsyncDb db = db();
        long until = System.currentTimeMillis() + Duration.ofDays(cfg().getInt("premio-dias", 7)).toMillis();
        int loser = winner == a.war.attacker() ? a.war.defender() : a.war.attacker();
        db.onMain(db.transaction(c -> SiegeStore.finish(c, a.war.id(), winner, until)), ok -> {
            lastLoad = 0;
            if (Boolean.TRUE.equals(ok)) {
                Bukkit.broadcast(plugin.text("siege-end", "winner", nationName(winner), "loser", nationName(loser)));
            }
        }, "terminar asedio");
        for (Map.Entry<UUID, Long> e : new ArrayList<>(fighters.entrySet())) {
            if (e.getValue() == a.war.id()) {
                Player p = Bukkit.getPlayer(e.getKey());
                if (p != null) {
                    Bukkit.getScheduler().runTaskLater(plugin, () -> {
                        if (p.isOnline()) {
                            out(p);
                        }
                    }, 100L);
                } else {
                    fighters.remove(e.getKey());
                }
            }
        }
    }

    // ---------------------------------------------------------------- eventos

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        Long war = fighters.get(e.getPlayer().getUniqueId());
        Active a = war == null ? null : active.get(war);
        if (a != null) {
            CityLands.CityInfo c = plugin.cityLands().cityOf(e.getPlayer().getUniqueId());
            NationStore.Nation n = c == null ? null : plugin.nations().nationOf(c.id());
            e.setRespawnLocation(base(a, n != null && n.id() == a.war.attacker()));
        } else if (isArena(e.getRespawnLocation().getWorld())) {
            e.setRespawnLocation(plugin.spawn());
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        fighters.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (isArena(p.getWorld()) && !fighters.containsKey(p.getUniqueId())) {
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
        if (!fighters.containsKey(e.getPlayer().getUniqueId()) && !e.getPlayer().hasPermission("networksurvival.admin")) {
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
