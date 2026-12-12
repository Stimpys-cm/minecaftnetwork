package com.minecaftnetwork.survival;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.scheduler.BukkitTask;

/**
 * T5.2: gremios de oficio (Mineros, Leñadores, Granjeros, Pescadores, Aventureros). Cada jugador está en el gremio de
 * su vocación. Cada semana el gremio tiene un Encargo colectivo: cada acción de su habilidad suma 1 (ver
 * {@link GuildRules#counts}). Al cumplirlo, quien aportó al menos {@code aporte-minimo} gana polvo estelar (al momento o
 * al volver a entrar). El gremio con mejor mes gana y quien más aportó elige con {@code /gremio elegir <evento>} el
 * evento extra (lo usa el calendario de T5.3). {@code /gremio}: menú dual. Datos en MariaDB (V11).
 */
final class Guilds implements Listener, TabExecutor {

    private final NetworkSurvival plugin;
    private final Map<String, Map<UUID, Long>> pending = new HashMap<>();
    private Map<String, long[]> week = Map.of();
    private Object[] monthWinner;   // {gremio, elector, evento} del mes pasado
    private BukkitTask flushTask;
    private BukkitTask monthTask;

    Guilds(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    private ConfigurationSection cfg() {
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("gremios");
        return c == null ? plugin.getConfig().createSection("gremios") : c;
    }

    private AsyncDb db() {
        return plugin.dataLayer() == null ? null : plugin.dataLayer().db();
    }

    boolean enabled() {
        return cfg().getBoolean("activado", true) && db() != null;
    }

    static String isoWeek() {
        return EssenceRules.isoWeek(LocalDate.now());
    }

    String name(String guild) {
        return cfg().getString("lista." + guild + ".nombre", guild);
    }

    long target(String guild) {
        return Math.max(1, cfg().getLong("lista." + guild + ".objetivo", 1000));
    }

    /** Gremio del jugador (por su vocación) o null. */
    String guildOf(Player p) {
        return plugin.progress() == null ? null : GuildRules.guildOf(plugin.progress().vocation(p));
    }

    /** Evento extra elegido por el gremio ganador del mes pasado (null si aún no). Lo usa T5.3. */
    String chosenEvent() {
        return monthWinner == null ? null : (String) monthWinner[2];
    }

    void start() {
        stop();
        flushTask = Bukkit.getScheduler().runTaskTimer(plugin, this::flush, 20L * 30, 20L * 60);
        monthTask = Bukkit.getScheduler().runTaskTimer(plugin, this::monthly, 20L * 90, 20L * 3600);
    }

    void stop() {
        if (flushTask != null) {
            flushTask.cancel();
            flushTask = null;
            flush();   // lo que quede en memoria
        }
        if (monthTask != null) {
            monthTask.cancel();
            monthTask = null;
        }
    }

    /** Lo llama Progress.addXp por cada acción de una habilidad. */
    void count(Player p, String skill) {
        if (!enabled()) {
            return;
        }
        String g = guildOf(p);
        if (g != null && GuildRules.counts(g, skill)) {
            pending.computeIfAbsent(g, k -> new HashMap<>()).merge(p.getUniqueId(), 1L, Long::sum);
        }
    }

    private void flush() {
        AsyncDb db = db();
        if (db == null) {
            return;
        }
        Map<String, Map<UUID, Long>> batch = new HashMap<>(pending);
        pending.clear();
        Map<String, Long> targets = new HashMap<>();
        for (String g : GuildRules.GUILDS) {
            targets.put(g, target(g));
        }
        String w = isoWeek();
        long now = System.currentTimeMillis();
        db.onMain(db.transaction(c -> {
            List<String> done = batch.isEmpty() ? List.of() : GuildStore.add(c, w, batch, targets, now);
            return new Object[]{done, GuildStore.week(c, w)};
        }), out -> {
            @SuppressWarnings("unchecked") List<String> done = (List<String>) out[0];
            @SuppressWarnings("unchecked") Map<String, long[]> state = (Map<String, long[]>) out[1];
            week = state;
            for (String g : done) {
                Bukkit.broadcast(plugin.text("guild-done", "guild", Botanic.MM.stripTags(name(g)),
                        "task", cfg().getString("lista." + g + ".encargo", "")));
                for (Player p : Bukkit.getOnlinePlayers()) {
                    if (g.equals(guildOf(p))) {
                        claim(p);
                    }
                }
            }
        }, "gremios");
    }

    /** Cobra los premios pendientes del jugador (Encargos cumplidos). */
    private void claim(Player p) {
        AsyncDb db = db();
        if (db == null) {
            return;
        }
        UUID id = p.getUniqueId();
        long min = cfg().getLong("aporte-minimo", 50);
        db.onMain(db.transaction(c -> GuildStore.claim(c, id, min)), n -> {
            if (n == null || n <= 0 || !p.isOnline()) {
                return;
            }
            int dust = n * Math.max(0, cfg().getInt("premio-polvo", 3));
            if (dust > 0) {
                plugin.items().giveEssence(p, "polvo", dust, "ENCARGO_GREMIO");
            }
            if (plugin.progress() != null) {
                plugin.progress().seasonPoints(p, 5 * n);
            }
            if (plugin.pass() != null) {
                for (int i = 0; i < n; i++) {
                    plugin.pass().xp(p, "encargo-gremio");   // T5.6
                }
            }
            plugin.send(p, "guild-reward", "dust", String.valueOf(dust));
        }, "premio de gremio de " + p.getName());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (enabled()) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (p.isOnline()) {
                    claim(p);
                }
            }, 20L * 10);   // con el monedero de esencias ya cargado
        }
    }

    /** Una vez al mes: el gremio con mejor mes pasado y quién elige el evento. */
    private void monthly() {
        AsyncDb db = db();
        if (db == null || !enabled()) {
            return;
        }
        YearMonth last = YearMonth.now().minusMonths(1);
        List<String> weeks = new ArrayList<>();
        for (LocalDate d = last.atDay(1); !d.isAfter(last.atEndOfMonth()); d = d.plusDays(1)) {
            if (d.getDayOfWeek() == DayOfWeek.MONDAY) {
                weeks.add(EssenceRules.isoWeek(d));   // la semana cuenta para el mes de su lunes
            }
        }
        String month = last.toString();
        long period = YearMonth.now().getYear() * 12L + YearMonth.now().getMonthValue();
        db.onMain(db.transaction(c -> {
            boolean fresh = false;
            if (Jobs.claim(c, "gremios-mes", period)) {
                String best = GuildRules.best(GuildStore.month(c, weeks));
                if (best != null) {
                    fresh = GuildStore.setMonth(c, month, best, GuildStore.topContributor(c, best, weeks));
                }
            }
            Object[] w = GuildStore.month(c, month);
            return new Object[]{fresh, w};
        }), out -> {
            monthWinner = (Object[]) out[1];
            if (Boolean.TRUE.equals(out[0]) && monthWinner != null) {
                UUID chooser = (UUID) monthWinner[1];
                OfflinePlayer op = chooser == null ? null : Bukkit.getOfflinePlayer(chooser);
                Bukkit.broadcast(plugin.text("guild-month", "guild", Botanic.MM.stripTags(name((String) monthWinner[0])),
                        "player", op == null || op.getName() == null ? "?" : op.getName()));
            }
        }, "gremio del mes");
    }

    // ---------------------------------------------------------------- /gremio

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            plugin.send(sender, "only-players");
            return true;
        }
        if (!enabled()) {
            plugin.send(p, "guild-off");
            return true;
        }
        if (args.length >= 1 && args[0].equalsIgnoreCase("elegir")) {
            choose(p, args.length >= 2 ? args[1].toLowerCase(Locale.ROOT) : "");
            return true;
        }
        AsyncDb db = db();
        UUID id = p.getUniqueId();
        String w = isoWeek();
        db.onMain(db.query(c -> new Object[]{GuildStore.mine(c, w, id), GuildStore.week(c, w)}), out -> {
            @SuppressWarnings("unchecked") Map<String, long[]> state = (Map<String, long[]>) out[1];
            week = state;
            menu(p, (Long) out[0]);
        }, "menú de gremios");
        return true;
    }

    private long[] stateOf(String g) {
        long[] s = week.get(g);
        return s == null ? new long[]{0, target(g), 0} : s;
    }

    private void menu(Player p, long mine) {
        String own = guildOf(p);
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<dark_green>Gremios de oficio";
            }

            @Override
            List<String> text(Player viewer) {
                List<String> out = new ArrayList<>();
                if (own == null) {
                    out.add("No estás en ningún gremio. Se entra con la vocación (/profesion): minero, leñador, granjero, pescador, cazador o explorador.");
                } else {
                    long[] s = stateOf(own);
                    out.add("Tu gremio: " + Botanic.MM.stripTags(name(own)) + ". Encargo de la semana: " + cfg().getString("lista." + own + ".encargo", "")
                            + " (" + s[0] + " / " + s[1] + (s[2] == 1 ? ", ¡cumplido!" : "") + ").");
                    out.add("Tu aporte: " + mine + " (premio desde " + cfg().getLong("aporte-minimo", 50) + ").");
                }
                if (chosenEvent() != null) {
                    out.add("Evento extra elegido por el gremio del mes: " + chosenEvent() + ".");
                }
                return out;
            }

            @Override
            List<Button> buttons(Player viewer) {
                List<Button> out = new ArrayList<>();
                for (String g : GuildRules.GUILDS) {
                    long[] s = stateOf(g);
                    int pct = (int) Math.min(100, s[0] * 100 / Math.max(1, s[1]));
                    out.add(new Button((g.equals(own) ? "<green>✔ " : "<white>") + Botanic.MM.stripTags(name(g)),
                            Material.matchMaterial(cfg().getString("lista." + g + ".icono", "BOOK")) == null ? Material.BOOK
                                    : Material.matchMaterial(cfg().getString("lista." + g + ".icono", "BOOK")),
                            List.of("<gray>" + cfg().getString("lista." + g + ".encargo", ""), "<white>" + pct + "% <gray>(" + s[0] + " / " + s[1] + ")"
                                    + (s[2] == 1 ? " <green>¡Cumplido!" : "")), v -> { }));
                }
                if (monthWinner != null && p.getUniqueId().equals(monthWinner[1]) && monthWinner[2] == null) {
                    out.add(new Button("<gold>Elegir el evento extra", Material.CLOCK, List.of("<gray>Tu gremio ganó el mes"), v -> chooseMenu(v)));
                }
                return out;
            }
        });
    }

    private List<String> events() {
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("eventos.lista");
        return s == null ? List.of() : List.copyOf(s.getKeys(false));
    }

    private void chooseMenu(Player p) {
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<gold>Evento extra";
            }

            @Override
            List<String> text(Player viewer) {
                return List.of("Tu gremio ganó el mes. Elige el evento extra de la próxima semana (una sola vez).");
            }

            @Override
            List<Button> buttons(Player viewer) {
                List<Button> out = new ArrayList<>();
                for (String e : events().subList(0, Math.min(7, events().size()))) {
                    out.add(new Button("<white>" + plugin.getConfig().getString("eventos.lista." + e + ".nombre", e), Material.CLOCK,
                            List.of("<gray>" + plugin.getConfig().getString("eventos.lista." + e + ".descripcion", "")), v -> choose(v, e)));
                }
                return out;
            }
        });
    }

    private void choose(Player p, String event) {
        if (monthWinner == null || !p.getUniqueId().equals(monthWinner[1]) || monthWinner[2] != null) {
            plugin.send(p, "guild-not-chooser");
            return;
        }
        if (!events().contains(event)) {
            plugin.send(p, "guild-choose-list", "events", String.join(", ", events()));
            return;
        }
        AsyncDb db = db();
        String month = YearMonth.now().minusMonths(1).toString();
        UUID id = p.getUniqueId();
        db.onMain(db.transaction(c -> GuildStore.choose(c, month, id, event)), ok -> {
            if (Boolean.TRUE.equals(ok)) {
                monthWinner = new Object[]{monthWinner[0], monthWinner[1], event};
                Bukkit.broadcast(plugin.text("guild-chosen", "player", p.getName(),
                        "event", plugin.getConfig().getString("eventos.lista." + event + ".nombre", event)));
            } else {
                plugin.send(p, "guild-not-chooser");
            }
        }, "elección del gremio");
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return "elegir".startsWith(args[0].toLowerCase(Locale.ROOT)) ? List.of("elegir") : List.of();
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("elegir")) {
            return events().stream().filter(e -> e.startsWith(args[1].toLowerCase(Locale.ROOT))).toList();
        }
        return List.of();
    }
}
