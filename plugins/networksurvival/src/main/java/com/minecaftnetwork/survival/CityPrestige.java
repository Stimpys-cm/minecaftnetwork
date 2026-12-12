package com.minecaftnetwork.survival;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * T3.6: prestigio semanal de las ciudades ({@link PrestigeRules}) y registro público {@code /ciudades} (menú dual con
 * las ciudades destacadas por el Faro primero y luego por prestigio). Cuenta los minutos activos (no AFK) de cada
 * ciudadano por semana en {@code city_activity}; cada {@code /ciudad perfil} rellena la ficha ({@code city_profile}).
 */
final class CityPrestige {

    record Profile(String description, String style, String language, boolean newbies) {
        static final Profile EMPTY = new Profile("", "", "", true);
    }

    record Entry(CityLands.CityInfo city, int prestigeWeek, int prestigeSeason, int freePlots, Profile profile) {}

    private final NetworkSurvival plugin;
    private final Map<UUID, Integer> pending = new HashMap<>();   // minutos sin guardar
    private BukkitTask tick;
    private BukkitTask flush;

    CityPrestige(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    private AsyncDb db() {
        return plugin.dataLayer() == null ? null : plugin.dataLayer().db();
    }

    private CityLands lands() {
        return plugin.cityLands();
    }

    void start() {
        stop();
        tick = Bukkit.getScheduler().runTaskTimer(plugin, this::countMinute, 20L * 60, 20L * 60);
        flush = Bukkit.getScheduler().runTaskTimer(plugin, this::flush, 20L * 300, 20L * 300);
    }

    void stop() {
        if (tick != null) {
            tick.cancel();
            tick = null;
        }
        if (flush != null) {
            flush.cancel();
            flush = null;
        }
        flush();
    }

    /** Semana actual: el día del último cobro semanal (misma marca que el mantenimiento). */
    long week() {
        ConfigurationSection m = plugin.getConfig().getConfigurationSection("ciudades.mantenimiento");
        try {
            return UpkeepRules.period(LocalDateTime.now(), DayOfWeek.valueOf(m == null ? "SUNDAY" : m.getString("dia", "SUNDAY").toUpperCase(Locale.ROOT)),
                    LocalTime.parse(m == null ? "20:00" : m.getString("hora", "20:00")));
        } catch (RuntimeException e) {
            return UpkeepRules.period(LocalDateTime.now(), DayOfWeek.SUNDAY, LocalTime.of(20, 0));
        }
    }

    private void countMinute() {
        AntiAlt alt = plugin.antiAlt();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (lands().cityOf(p.getUniqueId()) != null && (alt == null || !alt.isAfk(p))) {
                pending.merge(p.getUniqueId(), 1, Integer::sum);
            }
        }
    }

    private void flush() {
        AsyncDb db = db();
        if (db == null || pending.isEmpty()) {
            return;
        }
        Map<UUID, Integer> batch = new HashMap<>(pending);
        pending.clear();
        long week = week();
        db.query(c -> {
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO city_activity (uuid, week, minutes) VALUES (?, ?, ?) "
                    + "ON DUPLICATE KEY UPDATE minutes = minutes + VALUES(minutes)")) {
                for (Map.Entry<UUID, Integer> e : batch.entrySet()) {
                    ps.setBytes(1, EconomyStore.bytes(e.getKey()));
                    ps.setLong(2, week);
                    ps.setInt(3, e.getValue());
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            return true;
        }).exceptionally(e -> {
            plugin.getLogger().warning("No se guardaron los minutos activos de ciudades: " + e);
            return false;
        });
    }

    /** Lo llama el mantenimiento semanal al cerrar la semana: paidCities pagaron a tiempo. */
    void weekly(Collection<Integer> paidCities) {
        AsyncDb db = db();
        if (db == null) {
            return;
        }
        flush();
        long closed = week() - 7;   // la semana que acaba de terminar
        double minHours = plugin.getConfig().getDouble("ciudades.prestigio.horas-ciudadano-activo", 3);
        Map<String, Integer> values = new HashMap<>();
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("ciudades.prestigio.semanal");
        if (s != null) {
            for (String k : s.getKeys(false)) {
                values.put(k, s.getInt(k));
            }
        }
        List<CityLands.CityInfo> cities = new ArrayList<>(lands().all());
        db.onMain(db.transaction(c -> {
            Map<String, Integer> out = new HashMap<>();
            if (!Jobs.claim(c, "ciudades-prestigio", closed + 7)) {
                return out;
            }
            for (CityLands.CityInfo city : cities) {
                if (city.dissolved()) {
                    continue;
                }
                int active = 0;
                try (PreparedStatement ps = c.prepareStatement("SELECT a.minutes FROM city_activity a JOIN city_members m ON m.uuid = a.uuid "
                        + "WHERE m.city_id = ? AND a.week = ?")) {
                    ps.setInt(1, city.id());
                    ps.setLong(2, closed);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            if (PrestigeRules.active(rs.getInt(1), minHours)) {
                                active++;
                            }
                        }
                    }
                }
                int plots = 0;
                try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM plots WHERE city_id = ? AND owner IS NOT NULL")) {
                    ps.setInt(1, city.id());
                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        plots = rs.getInt(1);
                    }
                }
                int koth = KothStore.captures(c, city.id(), closed);   // T4.6: KOTH capturados esa semana
                int pts = PrestigeRules.points(new PrestigeRules.Week(active, plots, paidCities.contains(city.id()), city.has("MONUMENTO"),
                        0, koth, 0, 0), values);
                try (PreparedStatement ps = c.prepareStatement("UPDATE cities SET prestige_week = ?, prestige_season = prestige_season + ? WHERE id = ?")) {
                    ps.setInt(1, pts);
                    ps.setInt(2, pts);
                    ps.setInt(3, city.id());
                    ps.executeUpdate();
                }
                FoundationStore.audit(c, city.id(), new UUID(0, 0), "PRESTIGIO", null, pts + " puntos (" + active + " activos, " + plots
                        + " parcelas)", System.currentTimeMillis());
                out.put(city.name(), pts);
            }
            return out;
        }), out -> {
            if (!out.isEmpty()) {
                plugin.getLogger().info("Prestigio semanal de ciudades: " + out);
            }
        }, "prestigio semanal");
    }

    // ------------------------------------------------------------------ /ciudades y /ciudad perfil

    void registry(Player p) {
        AsyncDb db = db();
        if (db == null) {
            plugin.send(p, "city-closed");
            return;
        }
        List<CityLands.CityInfo> cities = new ArrayList<>();
        for (CityLands.CityInfo c : lands().all()) {
            if (!c.dissolved()) {
                cities.add(c);
            }
        }
        db.onMain(db.query(c -> {
            List<Entry> out = new ArrayList<>();
            for (CityLands.CityInfo city : cities) {
                int week = 0;
                int season = 0;
                try (PreparedStatement ps = c.prepareStatement("SELECT prestige_week, prestige_season FROM cities WHERE id = ?")) {
                    ps.setInt(1, city.id());
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) {
                            week = rs.getInt(1);
                            season = rs.getInt(2);
                        }
                    }
                }
                int free = 0;
                try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM plots WHERE city_id = ? AND owner IS NULL AND price > 0")) {
                    ps.setInt(1, city.id());
                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        free = rs.getInt(1);
                    }
                }
                Profile pr = Profile.EMPTY;
                try (PreparedStatement ps = c.prepareStatement("SELECT description, style, language, accepts_newbies FROM city_profile WHERE city_id = ?")) {
                    ps.setInt(1, city.id());
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) {
                            pr = new Profile(nz(rs.getString(1)), nz(rs.getString(2)), nz(rs.getString(3)), rs.getBoolean(4));
                        }
                    }
                }
                out.add(new Entry(city, week, season, free, pr));
            }
            out.sort((a, b) -> {
                boolean fa = a.city().has("FARO");
                boolean fb = b.city().has("FARO");
                if (fa != fb) {
                    return fa ? -1 : 1;
                }
                return Integer.compare(b.prestigeWeek(), a.prestigeWeek());
            });
            return out;
        }), list -> open(p, list), "registro de ciudades");
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private void open(Player p, List<Entry> list) {
        if (list.isEmpty()) {
            plugin.send(p, "city4-registry-empty");
            return;
        }
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<dark_green>Ciudades";
            }

            @Override
            List<String> text(Player viewer) {
                return List.of(list.size() + " ciudades. Primero las destacadas (Faro) y luego por prestigio de la semana.",
                        "Toca una para ver su ficha.");
            }

            @Override
            List<Button> buttons(Player viewer) {
                List<Button> out = new ArrayList<>();
                for (Entry e : list.subList(0, Math.min(7, list.size()))) {
                    CityLands.CityInfo c = e.city();
                    List<String> desc = new ArrayList<>();
                    desc.add("<gray>Nivel " + c.level() + " · " + c.members().size() + " ciudadanos · prestigio " + e.prestigeWeek());
                    if (!e.profile().description().isEmpty()) {
                        desc.add("<white>" + e.profile().description());
                    }
                    desc.add("<gray>" + (e.profile().newbies() ? "Acepta novatos" : "No acepta novatos") + " · " + e.freePlots() + " parcelas libres");
                    out.add(new Button((c.has("FARO") ? "<gold>★ " : "<white>") + c.name(), c.has("FARO") ? Material.BEACON : Material.LODESTONE,
                            desc, v -> card(v, e)));
                }
                return out;
            }
        });
        if (list.size() > 7) {
            for (Entry e : list.subList(7, list.size())) {
                plugin.send(p, "city4-registry-line", "city", e.city().name(), "level", String.valueOf(e.city().level()),
                        "count", String.valueOf(e.city().members().size()), "prestige", String.valueOf(e.prestigeWeek()));
            }
        }
    }

    private void card(Player p, Entry e) {
        CityLands.CityInfo c = e.city();
        Profile pr = e.profile();
        plugin.send(p, "city4-card", "city", c.name(), "level", String.valueOf(c.level()),
                "level_name", plugin.getConfig().getString("ciudades.niveles." + c.level() + ".nombre", String.valueOf(c.level())),
                "count", String.valueOf(c.members().size()), "prestige", String.valueOf(e.prestigeWeek()),
                "season", String.valueOf(e.prestigeSeason()), "free", String.valueOf(e.freePlots()),
                "description", pr.description().isEmpty() ? "-" : pr.description(), "style", pr.style().isEmpty() ? "-" : pr.style(),
                "language", pr.language().isEmpty() ? "-" : pr.language(), "newbies", pr.newbies() ? "sí" : "no",
                "mayor", String.valueOf(Bukkit.getOfflinePlayer(c.mayor()).getName()), "x", String.valueOf(c.coreX()), "z", String.valueOf(c.coreZ()));
    }

    /** /ciudad perfil <descripcion|estilo|idioma|novatos> <texto> (GESTIONAR). */
    void profile(Player p, CityLands.CityInfo c, String[] args) {
        if (c == null) {
            plugin.send(p, "city2-not-member");
            return;
        }
        if (!CityPerms.has(c.role(p.getUniqueId()), c.extra(p.getUniqueId()), CityPerms.Perm.GESTIONAR)) {
            plugin.send(p, "city2-no-perm", "perm", "gestionar");
            return;
        }
        if (args.length < 3) {
            plugin.send(p, "usage", "usage", "/ciudad perfil <descripcion|estilo|idioma|novatos> <texto|si|no>");
            return;
        }
        String field = args[1].toLowerCase(Locale.ROOT);
        String value = String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length)).trim();
        String column;
        int max;
        switch (field) {
            case "descripcion", "descripción" -> {
                column = "description";
                max = 120;
            }
            case "estilo" -> {
                column = "style";
                max = 24;
            }
            case "idioma" -> {
                column = "language";
                max = 16;
            }
            case "novatos" -> {
                column = "accepts_newbies";
                max = 2;
            }
            default -> {
                plugin.send(p, "usage", "usage", "/ciudad perfil <descripcion|estilo|idioma|novatos> <texto|si|no>");
                return;
            }
        }
        if (value.length() > max && !column.equals("accepts_newbies")) {
            plugin.send(p, "city4-too-long", "max", String.valueOf(max));
            return;
        }
        boolean flag = value.equalsIgnoreCase("si") || value.equalsIgnoreCase("sí");
        UUID me = p.getUniqueId();
        db().onMain(db().transaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("INSERT INTO city_profile (city_id, " + column + ") VALUES (?, ?) "
                    + "ON DUPLICATE KEY UPDATE " + column + " = VALUES(" + column + ")")) {
                ps.setInt(1, c.id());
                if (column.equals("accepts_newbies")) {
                    ps.setBoolean(2, flag);
                } else {
                    ps.setString(2, value);
                }
                ps.executeUpdate();
            }
            FoundationStore.audit(conn, c.id(), me, "PERFIL", null, field + ": " + value, System.currentTimeMillis());
            return true;
        }), ok -> plugin.send(p, "city4-profile-set", "field", field), "perfil de ciudad");
    }
}
