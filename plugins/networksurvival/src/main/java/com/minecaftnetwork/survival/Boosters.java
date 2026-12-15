package com.minecaftnetwork.survival;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

/**
 * T6.2: boosters globales (benefician a todos los conectados, no solo a quien lo compró). Se encolan, no se apilan:
 * de cada tipo corre uno a la vez y la esencia respeta el tope de horas por día y el tope de multiplicadores.
 *
 * <p>T6.3: /booster gracias agradece los boosters activos (una vez cada uno): quien agradece gana XP del Pase y el
 * comprador Puntos de Gratitud, que se canjean por títulos con /booster canjear (nunca por dinero).
 */
final class Boosters implements TabExecutor {

    static final List<String> TYPES = List.of("XP_HABILIDADES", BoosterRules.ESSENCE);

    private final NetworkSurvival plugin;
    private volatile List<BoosterStore.Booster> cache = List.of();
    private BukkitTask task;

    Boosters(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    private ConfigurationSection cfg() {
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("boosters");
        return c == null ? plugin.getConfig().createSection("boosters") : c;
    }

    private boolean enabled() {
        return cfg().getBoolean("activado", true);
    }

    private AsyncDb db() {
        return plugin.dataLayer() == null ? null : plugin.dataLayer().db();
    }

    private ZoneId zone() {
        try {
            return ZoneId.of(plugin.getConfig().getString("calendario.zona-horaria", "America/Mexico_City"));
        } catch (RuntimeException e) {
            return ZoneId.systemDefault();
        }
    }

    private long dayStart() {
        return LocalDate.now(zone()).atStartOfDay(zone()).toInstant().toEpochMilli();
    }

    void start() {
        stop();
        if (!enabled() || db() == null) {
            cache = List.of();
            return;
        }
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 40L, 20L * 30);
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    private void tick() {
        AsyncDb db = db();
        if (db == null) {
            return;
        }
        long now = System.currentTimeMillis();
        long day = dayStart();
        int concurrent = cfg().getInt("concurrentes-por-tipo", 1);
        int maxEss = (int) Math.round(cfg().getDouble("max-horas-esencia-por-dia", 6) * 60);
        db.onMain(db.transaction(c -> {
            List<BoosterStore.Booster> started = BoosterStore.startDue(c, now, day, concurrent, maxEss);
            return new Object[] {started, BoosterStore.load(c, day, false)};
        }), r -> {
            @SuppressWarnings("unchecked") List<BoosterStore.Booster> started = (List<BoosterStore.Booster>) r[0];
            @SuppressWarnings("unchecked") List<BoosterStore.Booster> all = (List<BoosterStore.Booster>) r[1];
            cache = List.copyOf(all);
            for (BoosterStore.Booster b : started) {
                String buyer = String.valueOf(Bukkit.getOfflinePlayer(b.buyer()).getName());
                for (Player p : Bukkit.getOnlinePlayers()) {
                    plugin.send(p, "booster-started", "player", buyer, "booster", name(b.row().type()),
                            "mult", String.valueOf(mult(b.row().type())), "minutes", String.valueOf(b.row().minutes()));
                }
            }
        }, "Boosters");
    }

    private double mult(String type) {
        return cfg().getDouble("tipos." + type + ".multiplicador", 1.5);
    }

    String name(String type) {
        return cfg().getString("tipos." + type + ".nombre", type);
    }

    int defaultMinutes(String type) {
        return cfg().getInt("tipos." + type + ".minutos", 60);
    }

    /** Multiplicador vigente del tipo (1 si no hay booster activo). */
    double multiplier(String type) {
        if (!enabled()) {
            return 1;
        }
        return BoosterRules.multiplier(cache.stream().map(BoosterStore.Booster::row).toList(), type, System.currentTimeMillis(), mult(type));
    }

    /** Encola un booster (tienda o /ns booster). then recibe el id, o null si falló. Se avisa al comprador si está. */
    void give(UUID buyer, String type, int minutes, java.util.function.Consumer<Long> then) {
        AsyncDb db = db();
        if (db == null || !TYPES.contains(type)) {
            then.accept(null);
            return;
        }
        long now = System.currentTimeMillis();
        db.transaction(c -> BoosterStore.enqueue(c, type, buyer, minutes, now)).whenComplete((id, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (err != null) {
                plugin.getLogger().warning("Booster: no se pudo encolar " + type + " de " + buyer + ": " + AsyncDb.unwrap(err).getMessage());
                then.accept(null);
                return;
            }
            Player p = Bukkit.getPlayer(buyer);
            if (p != null) {
                plugin.send(p, "booster-queued", "booster", name(type), "minutes", String.valueOf(minutes));
            }
            tick();
            then.accept(id);
        }));
    }

    // ---------------------------------------------------------------- /booster

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            plugin.send(sender, "only-players");
            return true;
        }
        if (!enabled() || db() == null) {
            plugin.send(p, "booster-off");
            return true;
        }
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "gracias", "thanks" -> thank(p);
            case "canjear", "titulos", "títulos" -> redeem(p);
            default -> info(p);
        }
        return true;
    }

    private void info(Player p) {
        long now = System.currentTimeMillis();
        List<BoosterStore.Booster> all = cache;
        List<String> lines = new ArrayList<>();
        for (BoosterStore.Booster b : all) {
            if (b.row().activeAt(now)) {
                lines.add("<green>● " + name(b.row().type()) + " ×" + mult(b.row().type()) + "</green> <gray>de "
                        + Bukkit.getOfflinePlayer(b.buyer()).getName() + ", quedan " + Math.max(1, (b.row().ends() - now) / 60_000)
                        + " min · " + b.thanks() + " gracias");
            }
        }
        long queued = all.stream().filter(b -> b.row().pending()).count();
        AsyncDb db = db();
        UUID id = p.getUniqueId();
        db.onMain(db.query(c -> BoosterStore.points(c, id)), pts -> plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<gold>Boosters globales";
            }

            @Override
            List<String> text(Player viewer) {
                List<String> out = new ArrayList<>();
                out.add(lines.isEmpty() ? "No hay boosters activos ahora." : "Activos (ayudan a todos los conectados):");
                lines.forEach(l -> out.add(Botanic.MM.stripTags(l)));
                out.add("En cola: " + queued + ". No se apilan: se turnan.");
                out.add("Tus Puntos de Gratitud: " + pts + " (los ganas cuando agradecen tus boosters).");
                return out;
            }

            @Override
            List<Button> buttons(Player viewer) {
                List<Button> out = new ArrayList<>();
                out.add(new Button("<green>Dar las gracias", Material.POPPY, List.of("<gray>A todos los boosters activos (una vez cada uno)"), v -> thank(v)));
                out.add(new Button("<gold>Canjear títulos", Material.NAME_TAG, List.of("<gray>Con tus Puntos de Gratitud"), v -> redeem(v)));
                return out;
            }
        }), "Boosters de " + p.getName());
    }

    private void thank(Player p) {
        long now = System.currentTimeMillis();
        List<Long> ids = cache.stream().filter(b -> b.row().activeAt(now) && !b.buyer().equals(p.getUniqueId())).map(b -> b.row().id()).toList();
        if (ids.isEmpty()) {
            plugin.send(p, "booster-nothing-to-thank");
            return;
        }
        AsyncDb db = db();
        UUID me = p.getUniqueId();
        int pts = cfg().getInt("gracias.puntos-comprador", 1);
        db.onMain(db.transaction(c -> {
            List<UUID> buyers = new ArrayList<>();
            for (long id : ids) {
                UUID b = BoosterStore.thank(c, id, me, now, pts);
                if (b != null) {
                    buyers.add(b);
                }
            }
            return buyers;
        }), buyers -> {
            if (buyers.isEmpty()) {
                plugin.send(p, "booster-already-thanked");
                return;
            }
            if (plugin.pass() != null) {
                for (int i = 0; i < buyers.size(); i++) {
                    plugin.pass().xp(p, "gracias");   // T5.6: quien agradece gana XP del Pase (25 por booster)
                }
            }
            plugin.send(p, "booster-thanked", "count", String.valueOf(buyers.size()));
            for (UUID b : buyers) {
                Player bp = Bukkit.getPlayer(b);
                if (bp != null) {
                    plugin.send(bp, "booster-got-thanks", "player", p.getName(), "points", String.valueOf(pts));
                }
            }
            tick();
        }, "Gracias de " + p.getName());
    }

    /** Títulos canjeables por Puntos de Gratitud (boosters.gracias.titulos). */
    private void redeem(Player p) {
        ConfigurationSection s = cfg().getConfigurationSection("gracias.titulos");
        if (s == null || s.getKeys(false).isEmpty() || plugin.titles() == null) {
            plugin.send(p, "booster-no-titles");
            return;
        }
        AsyncDb db = db();
        UUID me = p.getUniqueId();
        db.onMain(db.query(c -> BoosterStore.points(c, me)), pts -> plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<gold>Títulos de Gratitud";
            }

            @Override
            List<String> text(Player viewer) {
                return List.of("Tienes " + pts + " Puntos de Gratitud.", "Son solo títulos: no dan dinero ni ventajas.");
            }

            @Override
            List<Button> buttons(Player viewer) {
                List<Button> out = new ArrayList<>();
                for (String id : s.getKeys(false)) {
                    if (out.size() >= 7) {
                        break;
                    }
                    int cost = s.getInt(id + ".puntos", 10);
                    String title = "gratitud:" + id;
                    boolean owned = plugin.titles().of(viewer).contains(title);
                    out.add(new Button((owned ? "<gray>" : pts >= cost ? "<green>" : "<red>") + s.getString(id + ".nombre", id),
                            Material.NAME_TAG, List.of(owned ? "<gray>Ya lo tienes" : "<gray>" + cost + " puntos"), v -> buy(v, id, cost)));
                }
                return out;
            }
        }), "Gratitud de " + p.getName());
    }

    private void buy(Player p, String id, int cost) {
        String title = "gratitud:" + id;
        if (plugin.titles().of(p).contains(title)) {
            plugin.send(p, "booster-title-owned");
            return;
        }
        if (!plugin.titles().loaded(p)) {
            return;
        }
        AsyncDb db = db();
        UUID me = p.getUniqueId();
        long now = System.currentTimeMillis();
        // puntos y título en la misma transacción: si se desconecta, el título ya quedó guardado
        db.onMain(db.transaction(c -> {
            if (!BoosterStore.spend(c, me, cost)) {
                return false;
            }
            if (!NightmareStore.giveTitle(c, me, title, now)) {
                throw new java.sql.SQLException("ya tenía " + title);   // se deshace el gasto
            }
            return true;
        }), ok -> {
            if (!Boolean.TRUE.equals(ok)) {
                plugin.send(p, "booster-not-enough", "cost", String.valueOf(cost));
                return;
            }
            if (p.isOnline()) {
                plugin.titles().award(p, title, plugin.titles().name(title));   // refresca la lista del jugador
                plugin.send(p, "title-earned", "title", plugin.titles().name(title));
            }
        }, "Canje de " + p.getName());
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        return args.length == 1 ? List.of("gracias", "canjear") : List.of();
    }
}
