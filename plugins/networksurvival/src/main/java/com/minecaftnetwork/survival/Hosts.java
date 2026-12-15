package com.minecaftnetwork.survival;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.scheduler.BukkitTask;

/**
 * Kit de Anfitrión (GDD › Herramientas sociales). Un jugador con reputación alta (/gracias) organiza su propio evento
 * (carrera, escondite, concurso): una zona temporal protegida alrededor de donde está (nadie más rompe ni pone bloques y
 * no hay PvP), un anuncio a todos con un botón para ir y un premio de su propio dinero en garantía. Al final lo entrega
 * con /anfitrion premiar, o lo cancela; si se acaba el tiempo, se le devuelve. Tabla host_events (V16): cada cierre es
 * un UPDATE condicionado, así el premio sale una sola vez aunque se reinicie el servidor.
 */
final class Hosts implements Listener, TabExecutor {

    private final NetworkSurvival plugin;
    private final Map<Long, HostStore.HostEvent> open = new ConcurrentHashMap<>();
    private final Set<UUID> busy = new HashSet<>();
    private BukkitTask task;

    Hosts(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    private ConfigurationSection cfg() {
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("anfitrion");
        return c == null ? plugin.getConfig().createSection("anfitrion") : c;
    }

    private boolean enabled() {
        return cfg().getBoolean("activado", true) && db() != null;
    }

    private AsyncDb db() {
        return plugin.dataLayer() == null ? null : plugin.dataLayer().db();
    }

    private String money(long cents) {
        return plugin.shop().money(EconomyService.dollars(cents));
    }

    /** Carga los eventos abiertos (por si el servidor se reinició) y revisa cada 30 s los que vencieron. */
    void start() {
        stop();
        AsyncDb db = db();
        if (db == null) {
            return;
        }
        db.onMain(db.query(HostStore::openEvents), list -> {
            open.clear();
            list.forEach(e -> open.put(e.id(), e));
        }, "eventos de anfitrión");
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L * 30, 20L * 30);
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    private void tick() {
        long now = System.currentTimeMillis();
        for (HostStore.HostEvent e : new ArrayList<>(open.values())) {
            if (now >= e.endsAt()) {
                close(e, "VENCIDO", null, null);
            }
        }
    }

    private HostStore.HostEvent mine(UUID host) {
        for (HostStore.HostEvent e : open.values()) {
            if (e.host().equals(host)) {
                return e;
            }
        }
        return null;
    }

    private HostStore.HostEvent zoneAt(Location l) {
        for (HostStore.HostEvent e : open.values()) {
            if (l.getWorld() != null && l.getWorld().getName().equals(e.world()) && HostRules.inZone(e.x(), e.z(), e.radius(), l.getBlockX(), l.getBlockZ())) {
                return e;
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- crear

    private void create(Player p, String[] args) {
        if (args.length < 4) {
            plugin.send(p, "host-usage", "max", money(maxPrize()));
            return;
        }
        long cents;
        int minutes;
        try {
            cents = EconomyService.cents(Double.parseDouble(args[1].replace(",", ".").replace("$", "")));
            minutes = Integer.parseInt(args[2]);
        } catch (NumberFormatException e) {
            plugin.send(p, "host-usage", "max", money(maxPrize()));
            return;
        }
        if (!HostRules.validPrize(cents, maxPrize())) {
            plugin.send(p, "host-prize", "max", money(maxPrize()));
            return;
        }
        minutes = HostRules.minutes(minutes, cfg().getInt("minutos-minimos", 10), cfg().getInt("minutos-maximos", 60));
        String name = Botanic.MM.stripTags(String.join(" ", Arrays.copyOfRange(args, 3, args.length))).strip();
        if (name.length() > 32) {
            name = name.substring(0, 32);
        }
        if (name.isEmpty()) {
            plugin.send(p, "host-usage", "max", money(maxPrize()));
            return;
        }
        World w = p.getWorld();
        if ((plugin.dungeons() != null && plugin.dungeons().isDungeonWorld(w)) || (plugin.remix() != null && plugin.remix().isArena(w))
                || cfg().getStringList("mundos-prohibidos").contains(w.getName())) {
            plugin.send(p, "host-world");
            return;
        }
        if (plugin.combat() != null && plugin.combat().tagged(p.getUniqueId())) {
            plugin.send(p, "combat-blocked", "segundos", String.valueOf(plugin.combat().secondsLeft(p.getUniqueId())));
            return;
        }
        int radius = Math.max(5, Math.min(64, cfg().getInt("radio", 20)));
        Location at = p.getLocation();
        if (overlaps(at, radius)) {
            plugin.send(p, "host-overlap");
            return;
        }
        UUID id = p.getUniqueId();
        if (!busy.add(id)) {
            return;
        }
        int rep = plugin.social() == null ? 0 : plugin.social().reputation(p);
        long now = System.currentTimeMillis();
        int mins = minutes;
        String eventName = name;
        db().onMain(db().query(c -> HostStore.lastHosted(c, id)), last -> {
            String why = HostRules.check(rep, cfg().getInt("reputacion-minima", 10), last, System.currentTimeMillis(),
                    cfg().getLong("espera-horas", 24) * 3_600_000L, open.size(), cfg().getInt("maximo-a-la-vez", 2), mine(id) != null);
            if (why != null) {
                busy.remove(id);
                plugin.send(p, "host-cant-" + why, "rep", String.valueOf(rep), "min", String.valueOf(cfg().getInt("reputacion-minima", 10)),
                        "hours", String.valueOf(cfg().getLong("espera-horas", 24)));
                return;
            }
            if (cents > 0 && !plugin.shop().withdraw(p, EconomyService.dollars(cents), "anfitrion-garantia", eventName)) {
                busy.remove(id);
                plugin.send(p, "shop-no-money", "price", money(cents), "balance", plugin.shop().money(plugin.shop().balance(p)));
                return;
            }
            long ends = now + mins * 60_000L;
            db().query(c -> HostStore.open(c, id, eventName, cents, at.getWorld().getName(), at.getBlockX(), at.getBlockY(), at.getBlockZ(), radius, now, ends))
                    .whenComplete((eid, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
                        busy.remove(id);
                        if (err != null) {
                            if (cents > 0) {
                                plugin.shop().payOffline(p, EconomyService.dollars(cents), "anfitrion-devolucion", "no-guardado");
                            }
                            plugin.getLogger().warning("Anfitrión: no se pudo guardar el evento de " + p.getName() + ": " + AsyncDb.unwrap(err).getMessage());
                            plugin.send(p, "host-error");
                            return;
                        }
                        HostStore.HostEvent e = new HostStore.HostEvent(eid, id, eventName, cents, at.getWorld().getName(),
                                at.getBlockX(), at.getBlockY(), at.getBlockZ(), radius, ends);
                        open.put(eid, e);
                        announce(p, e, mins);
                    }));
        }, "anfitrión de " + p.getName());
    }

    private boolean overlaps(Location at, int radius) {
        for (HostStore.HostEvent e : open.values()) {
            if (at.getWorld().getName().equals(e.world()) && Math.abs(at.getBlockX() - e.x()) <= radius + e.radius()
                    && Math.abs(at.getBlockZ() - e.z()) <= radius + e.radius()) {
                return true;
            }
        }
        return false;
    }

    private long maxPrize() {
        return EconomyService.cents(cfg().getDouble("premio-maximo", 20_000));
    }

    private void announce(Player host, HostStore.HostEvent e, int minutes) {
        Component go = plugin.text("host-go-button").clickEvent(ClickEvent.runCommand("/anfitrion ir " + e.id()));
        for (Player o : Bukkit.getOnlinePlayers()) {
            plugin.send(o, "host-announce", "host", host.getName(), "name", e.name(), "prize", money(e.prize()),
                    "minutes", String.valueOf(minutes), "id", String.valueOf(e.id()));
            o.sendMessage(go);
        }
        plugin.send(host, "host-created", "radius", String.valueOf(e.radius()));
    }

    // ---------------------------------------------------------------- cerrar

    /** Cierra una sola vez en la base de datos y después paga: al ganador o, si no hay, de vuelta al anfitrión. */
    private void close(HostStore.HostEvent e, String state, Player winner, Player by) {
        if (open.remove(e.id()) == null) {
            return;
        }
        long now = System.currentTimeMillis();
        UUID w = winner == null ? null : winner.getUniqueId();
        db().query(c -> HostStore.close(c, e.id(), state, w, now)).whenComplete((ok, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (err != null) {
                open.put(e.id(), e);   // se reintenta en la próxima revisión
                plugin.getLogger().warning("Anfitrión: no se pudo cerrar el evento " + e.id() + ": " + AsyncDb.unwrap(err).getMessage());
                if (by != null) {
                    plugin.send(by, "host-error");
                }
                return;
            }
            if (!Boolean.TRUE.equals(ok)) {
                return;   // otro ya lo cerró
            }
            if (e.prize() > 0) {
                if (winner != null) {
                    plugin.shop().payOffline(winner, EconomyService.dollars(e.prize()), "anfitrion-premio", "#" + e.id() + " " + e.name());
                } else {
                    plugin.shop().payOffline(Bukkit.getOfflinePlayer(e.host()), EconomyService.dollars(e.prize()), "anfitrion-devolucion", "#" + e.id());
                }
            }
            String hostName = String.valueOf(Bukkit.getOfflinePlayer(e.host()).getName());
            for (Player o : Bukkit.getOnlinePlayers()) {
                if (winner != null) {
                    plugin.send(o, "host-winner", "host", hostName, "name", e.name(), "winner", winner.getName(), "prize", money(e.prize()));
                } else {
                    plugin.send(o, "VENCIDO".equals(state) ? "host-ended" : "host-cancelled", "host", hostName, "name", e.name());
                }
            }
        }));
    }

    private void award(Player p, String targetName) {
        HostStore.HostEvent e = mine(p.getUniqueId());
        if (e == null) {
            plugin.send(p, "host-none");
            return;
        }
        Player t = Bukkit.getPlayerExact(targetName);
        if (t == null || t.equals(p)) {
            plugin.send(p, "host-winner-invalid");
            return;
        }
        if (plugin.antiAlt() != null && plugin.antiAlt().samePerson(p, t)) {
            plugin.send(p, "host-winner-same");
            return;
        }
        if (zoneAt(t.getLocation()) != e) {
            plugin.send(p, "host-winner-away", "player", t.getName());
            return;
        }
        close(e, "PREMIADO", t, p);
    }

    private void go(Player p, String idText) {
        long id;
        try {
            id = Long.parseLong(idText);
        } catch (NumberFormatException ex) {
            plugin.send(p, "host-none");
            return;
        }
        HostStore.HostEvent e = open.get(id);
        World w = e == null ? null : Bukkit.getWorld(e.world());
        if (w == null) {
            plugin.send(p, "host-none");
            return;
        }
        if (plugin.combat() != null && plugin.combat().tagged(p.getUniqueId())) {
            plugin.send(p, "combat-blocked", "segundos", String.valueOf(plugin.combat().secondsLeft(p.getUniqueId())));
            return;
        }
        if (plugin.dungeons() != null && plugin.dungeons().isDungeonWorld(p.getWorld())) {
            plugin.send(p, "host-world");
            return;
        }
        Location to = new Location(w, e.x() + 0.5, e.y(), e.z() + 0.5);
        p.teleportAsync(to);
        plugin.send(p, "host-arrived", "name", e.name());
    }

    // ---------------------------------------------------------------- comando

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] args) {
        if (!(s instanceof Player p)) {
            plugin.send(s, "only-players");
            return true;
        }
        if (!enabled()) {
            plugin.send(p, "host-off");
            return true;
        }
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "crear" -> create(p, args);
            case "premiar" -> {
                if (args.length < 2) {
                    plugin.send(p, "host-usage", "max", money(maxPrize()));
                } else {
                    award(p, args[1]);
                }
            }
            case "cancelar" -> {
                HostStore.HostEvent e = mine(p.getUniqueId());
                if (e == null) {
                    plugin.send(p, "host-none");
                } else {
                    close(e, "CANCELADO", null, p);
                }
            }
            case "ir" -> {
                if (args.length < 2) {
                    menu(p);
                } else {
                    go(p, args[1]);
                }
            }
            default -> menu(p);
        }
        return true;
    }

    /** Menú con los eventos abiertos (ir) y, para el anfitrión, cancelar el suyo. */
    private void menu(Player p) {
        List<HostStore.HostEvent> list = new ArrayList<>(open.values());
        HostStore.HostEvent own = mine(p.getUniqueId());
        int rep = plugin.social() == null ? 0 : plugin.social().reputation(p);
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<gold>Eventos de jugadores";
            }

            @Override
            List<String> text(Player viewer) {
                return List.of("Jugadores con reputación " + cfg().getInt("reputacion-minima", 10) + " o más organizan eventos con premio propio.",
                        "Tu reputación: " + rep + " (/gracias).",
                        "Organizar: /anfitrion crear <premio> <minutos> <nombre>. Al final: /anfitrion premiar <jugador>.");
            }

            @Override
            List<Button> buttons(Player viewer) {
                List<Button> out = new ArrayList<>();
                for (HostStore.HostEvent e : list) {
                    if (out.size() >= 6) {
                        break;
                    }
                    String host = String.valueOf(Bukkit.getOfflinePlayer(e.host()).getName());
                    long left = Math.max(0, (e.endsAt() - System.currentTimeMillis()) / 60_000L);
                    out.add(new Button("<yellow>" + e.name(), Material.FIREWORK_ROCKET,
                            List.of("De " + host + " · premio " + money(e.prize()) + " · quedan " + left + " min"), x -> go(x, String.valueOf(e.id()))));
                }
                if (own != null) {
                    out.add(new Button("<red>Cancelar mi evento", Material.BARRIER, List.of("Se te devuelve el premio"), x -> close(own, "CANCELADO", null, x)));
                }
                if (out.isEmpty()) {
                    out.add(new Button("<gray>No hay eventos ahora", Material.CLOCK, List.of("Cuando alguien organice uno, sale aquí"), x -> { }));
                }
                return out;
            }
        });
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] args) {
        if (args.length == 1) {
            String a = args[0].toLowerCase(Locale.ROOT);
            return List.of("crear", "premiar", "cancelar", "ir").stream().filter(o -> o.startsWith(a)).toList();
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("premiar")) {
            String a = args[1].toLowerCase(Locale.ROOT);
            return Bukkit.getOnlinePlayers().stream().map(Player::getName).filter(n -> n.toLowerCase(Locale.ROOT).startsWith(a)).toList();
        }
        return List.of();
    }

    // ---------------------------------------------------------------- zona protegida

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        guard(e.getPlayer(), e.getBlock().getLocation(), () -> e.setCancelled(true));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        guard(e.getPlayer(), e.getBlock().getLocation(), () -> e.setCancelled(true));
    }

    private void guard(Player p, Location l, Runnable cancel) {
        if (open.isEmpty()) {
            return;
        }
        HostStore.HostEvent z = zoneAt(l);
        if (z != null && !z.host().equals(p.getUniqueId()) && !p.hasPermission(Commands.ADMIN)) {
            cancel.run();
            p.sendActionBar(plugin.text("host-protected", "name", z.name()));
        }
    }

    /** Sin PvP dentro de la zona de un evento. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPvp(EntityDamageByEntityEvent e) {
        if (open.isEmpty() || !(e.getEntity() instanceof Player victim)) {
            return;
        }
        boolean byPlayer = e.getDamager() instanceof Player || (e.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Player);
        if (byPlayer && zoneAt(victim.getLocation()) != null) {
            e.setCancelled(true);
        }
    }
}
