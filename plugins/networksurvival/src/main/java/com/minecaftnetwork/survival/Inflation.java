package com.minecaftnetwork.survival;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.scheduler.BukkitTask;

/**
 * Regulador de inflación e Índice Botánico (T1.7). Cada hora guarda una foto en {@code economy_snapshots} (masa
 * monetaria = carteras + banco + tesorerías de ciudad, grifos y sumideros de 24 h, jugadores activos) y recalcula el
 * factor de los grifos con {@link InflationMath}. {@code Shop.pay} (recompensas del servidor y ventas al Comerciante)
 * multiplica por ese factor. /indice muestra el índice a cualquiera.
 */
final class Inflation implements TabExecutor {

    record Snapshot(long supply, long faucet24h, long sink24h, int active24h, long weekAgo, double historyDays, long trade24h) {}

    private final NetworkSurvival plugin;
    private volatile double factor = 1.0;
    private Snapshot last;
    private BukkitTask task;

    Inflation(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    private AsyncDb db() {
        return plugin.dataLayer() == null ? null : plugin.dataLayer().db();
    }

    private FileConfiguration c() {
        return plugin.getConfig();
    }

    /** Factor actual de los grifos (1.0 si está apagado o aún no hay datos). */
    double factor() {
        return c().getBoolean("inflacion.activo", true) ? factor : 1.0;
    }

    void start() {
        stop();
        AsyncDb db = db();
        if (db == null) {
            return;
        }
        // el último factor calculado sigue valiendo hasta la próxima foto
        db.onMain(db.query(conn -> {
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery("SELECT faucet_factor FROM economy_snapshots ORDER BY ts DESC LIMIT 1")) {
                return rs.next() ? rs.getDouble(1) : 1.0;
            }
        }), f -> factor = f, "factor de inflación");
        long hour = 72_000L;
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::snapshot, 1200L, hour);
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    /** Foto horaria: las carteras se suman en el main thread (memoria); el resto, en la BD. */
    void snapshot() {
        AsyncDb db = db();
        EconomyService eco = plugin.economy();
        if (db == null || eco == null || !eco.active()) {
            return;
        }
        long wallets = eco.accounts().total();
        double target = c().getDouble("inflacion.crecimiento-semanal-objetivo", 0.03);
        double k = c().getDouble("inflacion.sensibilidad", 2.0);
        double min = c().getDouble("inflacion.factor-minimo", 0.70);
        double max = c().getDouble("inflacion.factor-maximo", 1.10);
        double after = c().getDouble("inflacion.activar-despues-de-dias", 14);
        long now = System.currentTimeMillis() / 1000 * 1000;
        db.onMain(db.query(conn -> {
            Snapshot s = read(conn, wallets, now);
            double f = InflationMath.factor(s.supply(), s.weekAgo(), s.historyDays(), after, target, k, min, max);
            try (PreparedStatement ps = conn.prepareStatement("INSERT IGNORE INTO economy_snapshots "
                    + "(ts, money_supply, faucet_24h, sink_24h, active_players_24h, faucet_factor) VALUES (?, ?, ?, ?, ?, ?)")) {
                ps.setTimestamp(1, new Timestamp(now));
                ps.setLong(2, s.supply());
                ps.setLong(3, s.faucet24h());
                ps.setLong(4, s.sink24h());
                ps.setInt(5, s.active24h());
                ps.setBigDecimal(6, java.math.BigDecimal.valueOf(f).setScale(4, java.math.RoundingMode.HALF_UP));
                ps.executeUpdate();
            }
            return new Object[] {s, f};
        }), r -> {
            last = (Snapshot) r[0];
            double f = (double) r[1];
            if (Math.abs(f - factor) >= 0.0001) {
                plugin.getLogger().info(String.format(Locale.ROOT, "Inflación: masa %s, crecimiento semanal %.2f%%, factor de grifos %.4f → %.4f",
                        EconomyService.dollars(last.supply()), InflationMath.growth(last.supply(), last.weekAgo()) * 100, factor, f));
            }
            factor = f;
        }, "foto de la economía");
    }

    private static Snapshot read(java.sql.Connection conn, long wallets, long now) throws SQLException {
        long bank = 0;
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT COALESCE(SUM(balance), 0) FROM botanic_bank")) {
            if (rs.next()) {
                bank = Math.round(rs.getDouble(1) * 100);   // el banco (y las tesorerías "c:") aún va en dólares
            }
        } catch (SQLException e) {
            bank = 0;   // banco sin crear todavía
        }
        long faucet = 0;
        long sink = 0;
        try (PreparedStatement ps = conn.prepareStatement("SELECT flow, COALESCE(SUM(amount), 0) FROM economy_ledger "
                + "WHERE ts >= ? AND flow IN ('GRIFO', 'SUMIDERO') GROUP BY flow")) {
            ps.setTimestamp(1, new Timestamp(now - 86_400_000L));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    if ("GRIFO".equals(rs.getString(1))) {
                        faucet = rs.getLong(2);
                    } else {
                        sink = -rs.getLong(2);
                    }
                }
            }
        }
        int active = 0;
        try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM players WHERE last_seen >= ?")) {
            ps.setTimestamp(1, new Timestamp(now - 86_400_000L));
            try (ResultSet rs = ps.executeQuery()) {
                active = rs.next() ? rs.getInt(1) : 0;
            }
        }
        long weekAgo = 0;
        try (PreparedStatement ps = conn.prepareStatement("SELECT money_supply FROM economy_snapshots WHERE ts <= ? ORDER BY ts DESC LIMIT 1")) {
            ps.setTimestamp(1, new Timestamp(now - 7 * 86_400_000L));
            try (ResultSet rs = ps.executeQuery()) {
                weekAgo = rs.next() ? rs.getLong(1) : 0;
            }
        }
        double days = 0;
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery("SELECT MIN(ts) FROM economy_snapshots")) {
            if (rs.next() && rs.getTimestamp(1) != null) {
                days = (now - rs.getTimestamp(1).getTime()) / 86_400_000.0;
            }
        }
        long trade = 0;
        try (PreparedStatement ps = conn.prepareStatement("SELECT COALESCE(SUM(price), 0) FROM auctions WHERE status = 'SOLD' AND closed_at >= ?")) {
            ps.setTimestamp(1, new Timestamp(now - 86_400_000L));
            try (ResultSet rs = ps.executeQuery()) {
                trade = rs.next() ? rs.getLong(1) : 0;
            }
        }
        return new Snapshot(wallets + bank + Cash.outstandingCents(conn), faucet, sink, active, weekAgo, days, trade);
    }

    // ------------------------------------------------------------------ /indice

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] args) {
        if (args.length > 0 && args[0].equalsIgnoreCase("actualizar") && s.hasPermission(Commands.ADMIN)) {
            snapshot();
            s.sendMessage("Foto de la economía pedida; vuelve a escribir /indice en un momento.");
            return true;
        }
        if (last == null) {
            plugin.send(s, "index-empty");
            return true;
        }
        Shop shop = plugin.shop();
        double growth = InflationMath.growth(last.supply(), last.weekAgo()) * 100;
        plugin.send(s, "index-header");
        plugin.send(s, "index-line", "nombre", "Dinero en circulación", "valor", shop.money(EconomyService.dollars(last.supply())));
        plugin.send(s, "index-line", "nombre", "Cambio en 7 días", "valor",
                last.weekAgo() > 0 ? String.format(Locale.ROOT, "%+.1f%%", growth) : "aún sin datos");
        plugin.send(s, "index-line", "nombre", "Pagos del servidor", "valor", String.format(Locale.ROOT, "×%.2f", factor()));
        plugin.send(s, "index-line", "nombre", "Entró en 24 h", "valor", shop.money(EconomyService.dollars(last.faucet24h())));
        plugin.send(s, "index-line", "nombre", "Salió en 24 h", "valor", shop.money(EconomyService.dollars(last.sink24h())));
        plugin.send(s, "index-line", "nombre", "Subastas en 24 h", "valor", shop.money(EconomyService.dollars(last.trade24h())));
        plugin.send(s, "index-line", "nombre", "Jugadores en 24 h", "valor", String.valueOf(last.active24h()));
        List<String> prices = new ArrayList<>();
        double sum = 0;
        int n = 0;
        for (String id : c().getStringList("inflacion.indice-items")) {
            Material m = Material.matchMaterial(id);
            Shop.Entry e = m == null ? null : shop.find(m.getKey().getKey());
            if (e == null || e.sell() <= 0) {
                continue;
            }
            double price = e.sell() * plugin.market().priceMult(m) * factor();
            sum += price;
            n++;
            prices.add(e.name() + " " + shop.money(price));
        }
        if (n > 0) {
            plugin.send(s, "index-line", "nombre", "Precio medio de " + n + " ítems clave", "valor", shop.money(sum / n));
            plugin.send(s, "index-items", "lista", String.join(", ", prices));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] args) {
        return args.length == 1 && s.hasPermission(Commands.ADMIN) ? List.of("actualizar") : List.of();
    }
}
