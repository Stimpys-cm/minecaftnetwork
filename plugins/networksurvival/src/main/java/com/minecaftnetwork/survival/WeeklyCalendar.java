package com.minecaftnetwork.survival;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

/**
 * T5.3: calendario semanal fijo. Cada día a {@code calendario.hora} (hora de {@code zona-horaria}) se anuncia lo del día
 * y, si tiene, se lanza su evento ({@code eventos.lista}) o el KOTH especial. Los primeros 7 días del mes, a
 * {@code hora-gremio}, se lanza el evento que eligió el gremio ganador del mes. Cada lanzamiento corre una sola vez por día
 * aunque haya reinicios ({@code server_jobs}). {@code /calendario}: menú dual con la semana.
 */
final class WeeklyCalendar implements TabExecutor {

    private final NetworkSurvival plugin;
    private BukkitTask task;
    private long lastDay = -1;
    private long lastGuildDay = -1;

    WeeklyCalendar(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    private ConfigurationSection cfg() {
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("calendario");
        return c == null ? plugin.getConfig().createSection("calendario") : c;
    }

    private ZoneId zone() {
        try {
            return ZoneId.of(cfg().getString("zona-horaria", "America/Mexico_City"));
        } catch (RuntimeException e) {
            return ZoneId.systemDefault();
        }
    }

    private LocalTime time(String path, String def) {
        try {
            return LocalTime.parse(cfg().getString(path, def));
        } catch (RuntimeException e) {
            return LocalTime.parse(def);
        }
    }

    private Map<String, String> days() {
        Map<String, String> out = new HashMap<>();
        ConfigurationSection d = cfg().getConfigurationSection("dias");
        if (d != null) {
            for (String k : d.getKeys(false)) {
                out.put(k, d.getString(k + ".evento", ""));
            }
        }
        return out;
    }

    void start() {
        stop();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L * 20, 20L * 20);
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    private void tick() {
        if (!cfg().getBoolean("activado", true)) {
            return;
        }
        LocalDateTime now = LocalDateTime.now(zone());
        int window = cfg().getInt("ventana-minutos", 30);
        long today = now.toLocalDate().toEpochDay();
        if (CalendarRules.due(now, time("hora", "20:00"), window, lastDay)) {
            lastDay = today;
            once("calendario", today, () -> fire(now.getDayOfWeek()));
        }
        String chosen = plugin.guilds() == null ? null : plugin.guilds().chosenEvent();
        if (chosen != null && CalendarRules.guildWeek(now.toLocalDate()) && CalendarRules.due(now, time("hora-gremio", "21:00"), window, lastGuildDay)) {
            lastGuildDay = today;
            once("calendario-gremio", today, () -> {
                if (plugin.events().current() == null && plugin.events().begin(chosen)) {
                    plugin.getLogger().info("Calendario: evento del gremio " + chosen);
                }
            });
        }
    }

    /** Corre run una sola vez por día entre reinicios (con la base de datos; sin ella, en memoria). */
    private void once(String job, long day, Runnable run) {
        AsyncDb db = plugin.dataLayer() == null ? null : plugin.dataLayer().db();
        if (db == null) {
            run.run();
            return;
        }
        db.onMain(db.transaction(c -> Jobs.claim(c, job, day)), ok -> {
            if (Boolean.TRUE.equals(ok)) {
                run.run();
            }
        }, "calendario");
    }

    private void fire(DayOfWeek day) {
        String key = CalendarRules.dayKey(day);
        String notice = cfg().getString("dias." + key + ".aviso", "");
        if (!notice.isEmpty()) {
            Bukkit.broadcast(plugin.text("calendar-today", "text", notice));
        }
        if (cfg().getBoolean("dias." + key + ".koth", false) && plugin.koth() != null) {
            String why = plugin.koth().begin(true);
            if (why != null) {
                plugin.getLogger().info("Calendario: KOTH especial no empezó: " + why);
            }
        }
        String id = CalendarRules.eventOf(days(), day);
        if (id.isEmpty()) {
            return;
        }
        Events.Event e = plugin.events().event(id);
        if (e == null) {
            plugin.getLogger().warning("Calendario: el evento " + id + " (" + key + ") no está en eventos.lista");
            return;
        }
        if (!plugin.events().available(e)) {
            Bukkit.broadcast(plugin.text("calendar-locked", "event", e.name()));
            return;
        }
        plugin.events().begin(id);
    }

    // ---------------------------------------------------------------- /calendario

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            for (DayOfWeek d : DayOfWeek.values()) {
                sender.sendMessage(Botanic.MM.deserialize("<gray>" + line(d)));
            }
            return true;
        }
        DayOfWeek today = LocalDate.now(zone()).getDayOfWeek();
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<dark_green>Calendario semanal";
            }

            @Override
            List<String> text(Player viewer) {
                List<String> out = new ArrayList<>();
                out.add("Cada día a las " + cfg().getString("hora", "20:00") + " (hora del centro de México) pasa algo.");
                long next = plugin.events().minutesToNext();
                out.add(next < 0 ? "Ahora hay un evento: " + plugin.events().current().name() + "." : "Próximo evento por hora en unos " + next + " min.");
                return out;
            }

            @Override
            List<Button> buttons(Player viewer) {
                List<Button> out = new ArrayList<>();
                for (DayOfWeek d : DayOfWeek.values()) {
                    out.add(new Button((d == today ? "<green>Hoy · " : "<white>") + name(d), d == today ? Material.CLOCK : Material.PAPER,
                            List.of("<gray>" + line(d)), v -> { }));
                }
                return out;
            }
        });
        return true;
    }

    private static String name(DayOfWeek d) {
        return switch (d) {
            case MONDAY -> "Lunes";
            case TUESDAY -> "Martes";
            case WEDNESDAY -> "Miércoles";
            case THURSDAY -> "Jueves";
            case FRIDAY -> "Viernes";
            case SATURDAY -> "Sábado";
            case SUNDAY -> "Domingo";
        };
    }

    private String line(DayOfWeek d) {
        String key = CalendarRules.dayKey(d);
        String text = cfg().getString("dias." + key + ".aviso", "");
        String id = cfg().getString("dias." + key + ".evento", "");
        Events.Event e = id.isEmpty() ? null : plugin.events().event(id);
        String ev = e == null ? "" : (text.isEmpty() ? "" : " · ") + e.name() + (plugin.events().available(e) ? "" : " (falta su Proyecto de la Aldea)");
        return name(d) + ": " + Botanic.MM.stripTags(text) + ev;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return List.of();
    }
}
