package com.minecaftnetwork.survival;

import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

/**
 * Lotería del domingo (T1.5). /loteria muestra el bote; /loteria comprar &lt;n&gt; compra boletos (sumidero). El domingo
 * a {@code loteria.hora-sorteo} se elige un ganador (más boletos, más probabilidad) que se lleva el 75 % del bote; el
 * resto se destruye. Boletos y sorteos en MariaDB ({@code lottery_tickets}, {@code lottery_draws}); sin MariaDB no abre.
 */
final class Lottery implements TabExecutor {

    private final NetworkSurvival plugin;
    private final Map<UUID, Integer> tickets = new LinkedHashMap<>();
    private long week = monday(LocalDate.now());
    private boolean drawn;
    private boolean open;
    private BukkitTask task;

    Lottery(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    static long monday(LocalDate d) {
        return d.with(DayOfWeek.MONDAY).toEpochDay();
    }

    void start() {
        AsyncDb db = db();
        if (db == null || !plugin.getConfig().getBoolean("loteria.activa", true)) {
            return;
        }
        long w = week;
        db.onMain(db.query(c -> {
            Snapshot snap = new Snapshot();
            try (PreparedStatement ps = c.prepareStatement("SELECT week_start, uuid, tickets FROM lottery_tickets t "
                    + "WHERE t.week_start <= ? AND NOT EXISTS (SELECT 1 FROM lottery_draws d WHERE d.week_start = t.week_start) "
                    + "ORDER BY week_start, uuid")) {
                ps.setDate(1, Date.valueOf(LocalDate.ofEpochDay(w)));
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        long ws = rs.getDate(1).toLocalDate().toEpochDay();
                        snap.weeks.computeIfAbsent(ws, k -> new LinkedHashMap<>()).put(EconomyStore.uuid(rs.getBytes(2)), rs.getInt(3));
                    }
                }
            }
            try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM lottery_draws WHERE week_start = ?")) {
                ps.setDate(1, Date.valueOf(LocalDate.ofEpochDay(w)));
                try (ResultSet rs = ps.executeQuery()) {
                    snap.drawn = rs.next();
                }
            }
            return snap;
        }), snap -> {
            Map<UUID, Integer> now = snap.weeks.remove(w);
            if (now != null && !snap.drawn) {
                tickets.putAll(now);
            }
            drawn = snap.drawn;
            // semanas anteriores que no se sortearon (el servidor estaba apagado el domingo)
            snap.weeks.forEach(this::drawOld);
            open = true;
            task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 200, 1200);
        }, "lotería (arranque)");
    }

    private static final class Snapshot {
        final Map<Long, Map<UUID, Integer>> weeks = new LinkedHashMap<>();
        boolean drawn;
    }

    void stop() {
        if (task != null) {
            task.cancel();
        }
    }

    /** Cada minuto: sorteo del domingo y cambio de semana. */
    private void tick() {
        LocalDateTime now = LocalDateTime.now();
        long current = monday(now.toLocalDate());
        if (current != week) {
            if (!drawn) {
                draw();   // no se sorteó (p. ej. hora-sorteo muy tarde): se sortea ahora
            }
            week = current;
            tickets.clear();
            drawn = false;
        }
        if (!drawn && now.getDayOfWeek() == DayOfWeek.SUNDAY && now.getHour() >= plugin.getConfig().getInt("loteria.hora-sorteo", 20)) {
            draw();
        }
    }

    private long price() {
        return EconomyService.cents(plugin.getConfig().getDouble("loteria.precio-boleto", 250));
    }

    private long pot() {
        long n = 0;
        for (int t : tickets.values()) {
            n += t;
        }
        return n * price();
    }

    /** Sorteo de la semana actual (main thread). */
    private void draw() {
        drawn = true;
        long pot = pot();
        UUID winner = LotteryDraw.pick(tickets, ThreadLocalRandom.current().nextDouble());
        long prize = winner == null ? 0 : LotteryDraw.prize(pot, plugin.getConfig().getDouble("loteria.porcentaje-ganador", 0.75));
        if (winner == null) {
            Bukkit.getOnlinePlayers().forEach(p -> plugin.send(p, "lottery-empty"));
        } else {
            OfflinePlayer o = Bukkit.getOfflinePlayer(winner);
            plugin.shop().payOffline(o, EconomyService.dollars(prize), "loteria-premio", "semana " + LocalDate.ofEpochDay(week));
            String name = String.valueOf(o.getName());
            int t = tickets.get(winner);
            Bukkit.getOnlinePlayers().forEach(p -> plugin.send(p, "lottery-winner", "jugador", name,
                    "premio", plugin.shop().money(EconomyService.dollars(prize)), "boletos", String.valueOf(t)));
            plugin.getLogger().info("Lotería: ganó " + name + " " + EconomyService.dollars(prize) + " de un bote de " + EconomyService.dollars(pot));
        }
        saveDraw(week, winner, pot, prize);
    }

    /** Sorteo atrasado de una semana anterior (al encender). */
    private void drawOld(long w, Map<UUID, Integer> old) {
        long n = old.values().stream().mapToLong(Integer::longValue).sum();
        long pot = n * price();
        UUID winner = LotteryDraw.pick(old, ThreadLocalRandom.current().nextDouble());
        long prize = winner == null ? 0 : LotteryDraw.prize(pot, plugin.getConfig().getDouble("loteria.porcentaje-ganador", 0.75));
        if (winner != null) {
            plugin.shop().payOffline(Bukkit.getOfflinePlayer(winner), EconomyService.dollars(prize), "loteria-premio",
                    "semana " + LocalDate.ofEpochDay(w) + " (atrasada)");
        }
        saveDraw(w, winner, pot, prize);
        plugin.getLogger().info("Lotería atrasada de la semana " + LocalDate.ofEpochDay(w) + ": premio " + EconomyService.dollars(prize));
    }

    private void saveDraw(long w, UUID winner, long pot, long prize) {
        AsyncDb db = db();
        if (db == null) {
            return;
        }
        db.query(c -> {
            try (PreparedStatement ps = c.prepareStatement("INSERT IGNORE INTO lottery_draws (week_start, winner, pot, prize, drawn_at) VALUES (?, ?, ?, ?, ?)")) {
                ps.setDate(1, Date.valueOf(LocalDate.ofEpochDay(w)));
                ps.setBytes(2, winner == null ? null : EconomyStore.bytes(winner));
                ps.setLong(3, pot);
                ps.setLong(4, prize);
                ps.setTimestamp(5, new Timestamp(System.currentTimeMillis()));
                return ps.executeUpdate();
            }
        }).exceptionally(e -> {
            plugin.getLogger().warning("Lotería: no se pudo guardar el sorteo: " + AsyncDb.unwrap(e).getMessage());
            return 0;
        });
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] args) {
        if (!open) {
            plugin.send(s, "lottery-closed");
            return true;
        }
        if (args.length == 0 || args[0].equalsIgnoreCase("info")) {
            info(s);
            return true;
        }
        if (!(s instanceof Player p)) {
            plugin.send(s, "only-players");
            return true;
        }
        if (!args[0].equalsIgnoreCase("comprar")) {
            plugin.send(p, "lottery-usage");
            return true;
        }
        int n;
        try {
            n = args.length >= 2 ? Integer.parseInt(args[1]) : 1;
        } catch (NumberFormatException e) {
            plugin.send(p, "lottery-usage");
            return true;
        }
        buy(p, n);
        return true;
    }

    private void info(CommandSender s) {
        FileConfiguration c = plugin.getConfig();
        int mine = s instanceof Player p ? tickets.getOrDefault(p.getUniqueId(), 0) : 0;
        int total = tickets.values().stream().mapToInt(Integer::intValue).sum();
        plugin.send(s, "lottery-info", "bote", plugin.shop().money(EconomyService.dollars(pot())), "boletos", String.valueOf(total),
                "tuyos", String.valueOf(mine), "max", String.valueOf(c.getInt("loteria.max-boletos-por-jugador", 10)),
                "cuando", drawn ? "la próxima semana" : "domingo " + c.getInt("loteria.hora-sorteo", 20) + ":00");
    }

    private void buy(Player p, int n) {
        FileConfiguration c = plugin.getConfig();
        long minActive = c.getLong("loteria.tiempo-activo-minimo-horas", 2) * 3600;
        if (plugin.antiAlt().totalActive(p) < minActive && !p.hasPermission(Commands.ADMIN)) {
            plugin.send(p, "lottery-too-new", "horas", String.valueOf(minActive / 3600));
            return;
        }
        int max = c.getInt("loteria.max-boletos-por-jugador", 10);
        int have = tickets.getOrDefault(p.getUniqueId(), 0);
        if (drawn) {
            plugin.send(p, "lottery-closed");
            return;
        }
        if (n <= 0 || have + n > max) {
            plugin.send(p, "lottery-max", "max", String.valueOf(max));
            return;
        }
        double cost = EconomyService.dollars(price() * n);
        if (!plugin.shop().withdraw(p, cost, "loteria-boleto", n + " boleto(s)")) {
            plugin.send(p, "lottery-no-money", "precio", plugin.shop().money(cost), "dinero", plugin.shop().money(plugin.shop().balance(p)));
            return;
        }
        tickets.put(p.getUniqueId(), have + n);
        plugin.send(p, "lottery-bought", "n", String.valueOf(n), "precio", plugin.shop().money(cost), "tuyos", String.valueOf(have + n));
        long w = week;
        UUID id = p.getUniqueId();
        db().query(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("INSERT INTO lottery_tickets (week_start, uuid, tickets) VALUES (?, ?, ?) "
                    + "ON DUPLICATE KEY UPDATE tickets = tickets + VALUES(tickets)")) {
                ps.setDate(1, Date.valueOf(LocalDate.ofEpochDay(w)));
                ps.setBytes(2, EconomyStore.bytes(id));
                ps.setInt(3, n);
                return ps.executeUpdate();
            }
        }).exceptionally(e -> {
            plugin.getLogger().warning("Lotería: no se pudo guardar el boleto de " + p.getName() + ": " + AsyncDb.unwrap(e).getMessage());
            return 0;
        });
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] args) {
        if (args.length == 1) {
            return List.of("info", "comprar").stream().filter(o -> o.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("comprar")) {
            return List.of("1", "5", "10");
        }
        return List.of();
    }

    private AsyncDb db() {
        return plugin.dataLayer() == null ? null : plugin.dataLayer().db();
    }
}
