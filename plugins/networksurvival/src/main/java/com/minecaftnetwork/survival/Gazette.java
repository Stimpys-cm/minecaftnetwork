package com.minecaftnetwork.survival;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.kyori.adventure.inventory.Book;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

/**
 * T5.7: Gaceta Botánica. Cada lunes (a la hora del calendario) se arma la de la semana que terminó con datos de MariaDB
 * (Pesadilla, ciudad destacada, KOTH, Encargos de Gremio, Asedios, Índice Botánico) y el avance de los Proyectos de la Aldea; se guarda,
 * se anuncia y, si hay {@code gaceta.discord-webhook}, se publica en Discord. {@code /gaceta}: libro en Java y texto en
 * Bedrock. {@code /ns gaceta} la arma ya.
 */
final class Gazette implements TabExecutor {

    private static final Pattern NAME = Pattern.compile("@([0-9a-f-]{36})@");

    private final NetworkSurvival plugin;
    private List<String> latest;   // {semana, páginas...}
    private BukkitTask task;

    Gazette(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    private ConfigurationSection cfg() {
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("gaceta");
        return c == null ? plugin.getConfig().createSection("gaceta") : c;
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

    void start() {
        stop();
        AsyncDb db = db();
        if (db == null || !cfg().getBoolean("activado", true)) {
            return;
        }
        db.onMain(db.query(GazetteStore::latest), l -> latest = l, "Gaceta");
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::check, 20L * 120, 20L * 600);
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    private void check() {
        LocalDateTime now = LocalDateTime.now(zone());
        LocalTime at;
        try {
            at = LocalTime.parse(plugin.getConfig().getString("calendario.hora", "20:00"));
        } catch (RuntimeException e) {
            at = LocalTime.of(20, 0);
        }
        LocalDate monday = now.toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        if (now.isBefore(monday.atTime(at))) {
            return;   // aún no es la hora del lunes de esta semana
        }
        publish(monday, false);
    }

    /** Arma la Gaceta de la semana anterior a ese lunes. force: aunque ya se haya hecho. */
    void publish(LocalDate monday, boolean force) {
        AsyncDb db = db();
        if (db == null) {
            return;
        }
        LocalDate from = monday.minusDays(7);
        String week = EssenceRules.isoWeek(from);
        long fromMs = from.atStartOfDay(zone()).toInstant().toEpochMilli();
        long toMs = monday.atStartOfDay(zone()).toInstant().toEpochMilli();
        db.onMain(db.transaction(c -> {
            if (!Jobs.claim(c, "gaceta", monday.toEpochDay()) && !force) {
                return null;
            }
            return GazetteStore.collect(c, week, fromMs, toMs, id -> "@" + id + "@");
        }), sections -> {
            if (sections == null) {
                return;
            }
            List<GazetteRules.Section> all = new ArrayList<>();
            for (GazetteRules.Section s : sections) {
                List<String> lines = new ArrayList<>();
                for (String l : s.lines()) {
                    lines.add(names(l));
                }
                all.add(new GazetteRules.Section(s.title(), lines));
            }
            all.add(new GazetteRules.Section("Proyectos de la Aldea", projects()));
            List<String> pages = GazetteRules.pages(week, all);
            long now = System.currentTimeMillis();
            List<String> stored = new ArrayList<>();
            stored.add(week);
            stored.addAll(pages);
            latest = stored;
            db.transaction(c -> {
                GazetteStore.save(c, week, pages, now);
                return true;
            }).exceptionally(e -> {
                plugin.getLogger().warning("Gaceta: no se pudo guardar: " + AsyncDb.unwrap(e).getMessage());
                return false;
            });
            Bukkit.broadcast(plugin.text("gazette-new", "week", week));
            discord(GazetteRules.discord(week, all, 1900));
        }, "Gaceta");
    }

    /** Cambia @uuid@ por el nombre del jugador (en el hilo principal). */
    private static String names(String line) {
        Matcher m = NAME.matcher(line);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String n;
            try {
                OfflinePlayer op = Bukkit.getOfflinePlayer(UUID.fromString(m.group(1)));
                n = op.getName() == null ? "?" : op.getName();
            } catch (IllegalArgumentException e) {
                n = "?";
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(n));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private List<String> projects() {
        List<String> out = new ArrayList<>();
        VillageProjects vp = plugin.villageProjects();
        if (vp == null) {
            return out;
        }
        for (String id : vp.active()) {
            out.add(Botanic.MM.stripTags(plugin.getConfig().getString("aldea-proyectos.lista." + id + ".nombre", id)) + ": "
                    + Math.round(vp.progress(id) * 100) + "%");
        }
        return out;
    }

    /** Publica en Discord si hay webhook (fuera del hilo principal). */
    private void discord(String text) {
        String url = cfg().getString("discord-webhook", "");
        if (url == null || !url.startsWith("https://")) {
            return;
        }
        String json = "{\"content\":" + quote(text) + "}";
        HttpClient.newHttpClient().sendAsync(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10))
                        .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json)).build(),
                HttpResponse.BodyHandlers.discarding()).whenComplete((r, e) -> {
            if (e != null || r == null || r.statusCode() >= 300) {
                plugin.getLogger().warning("Gaceta: Discord no aceptó la publicación (" + (e != null ? e.getMessage() : r == null ? "?" : r.statusCode()) + ").");
            }
        });
    }

    static String quote(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char ch : s.toCharArray()) {
            switch (ch) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (ch < 0x20) {
                        sb.append(String.format("\\u%04x", (int) ch));
                    } else {
                        sb.append(ch);
                    }
                }
            }
        }
        return sb.append('"').toString();
    }

    // ---------------------------------------------------------------- /gaceta

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            plugin.send(sender, "only-players");
            return true;
        }
        if (latest == null || latest.size() < 2) {
            plugin.send(p, "gazette-none");
            return true;
        }
        List<String> pages = latest.subList(1, latest.size());
        if (plugin.isBedrock(p)) {
            List<String> text = new ArrayList<>();
            for (String page : pages) {
                text.add(Botanic.MM.stripTags(page));
            }
            plugin.menus().open(p, new Menu() {
                @Override
                String title() {
                    return "<dark_green>Gaceta Botánica " + latest.get(0);
                }

                @Override
                List<String> text(Player viewer) {
                    return text;
                }

                @Override
                List<Button> buttons(Player viewer) {
                    return List.of();
                }
            });
            return true;
        }
        List<Component> comps = new ArrayList<>();
        for (String page : pages) {
            comps.add(Botanic.MM.deserialize(page));
        }
        p.openBook(Book.book(Botanic.MM.deserialize("Gaceta " + latest.get(0)), Botanic.MM.deserialize("Botanic"), comps));
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return List.of();
    }
}
