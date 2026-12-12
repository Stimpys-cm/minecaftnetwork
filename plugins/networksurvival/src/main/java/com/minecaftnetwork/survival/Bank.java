package com.minecaftnetwork.survival;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Botanic Economy: banco. Cada cuenta (jugador "p:&lt;uuid&gt;" o ciudad "c:&lt;id&gt;") vive en MariaDB
 * (botanic_bank); sin MariaDB el banco está cerrado, nunca se guarda dinero en otro sitio.
 *
 * <p>Seguridad del dinero:
 * <ul>
 *   <li>Depositar: primero se cobra en la economía (Vault) y después se suma en la base de datos; si la base de datos
 *   falla, se devuelve el dinero.</li>
 *   <li>Retirar: primero se resta en la base de datos solo si alcanza (una sola sentencia, sin carreras) y después se
 *   paga; si el pago falla, se vuelve a sumar.</li>
 *   <li>Un jugador no puede tener dos operaciones a la vez.</li>
 * </ul>
 * Interés diario opcional ({@code banco.interes-diario} %), con tope por día y como mucho 7 días acumulados.
 */
final class Bank implements Listener {

    private final NetworkSurvival plugin;
    private final Set<String> busy = new HashSet<>();

    Bank(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    static String account(UUID player) {
        return "p:" + player;
    }

    boolean open() {
        return plugin.getConfig().getBoolean("banco.activado", true) && plugin.db().available() && plugin.shop().hasEconomy();
    }

    void start() {
        plugin.db().write("tabla del banco", c -> {
            try (Statement st = c.createStatement()) {
                st.executeUpdate("""
                        CREATE TABLE IF NOT EXISTS botanic_bank (
                          account VARCHAR(64) NOT NULL PRIMARY KEY,
                          balance DOUBLE NOT NULL DEFAULT 0,
                          interest_day BIGINT NOT NULL DEFAULT 0
                        ) CHARACTER SET utf8mb4""");
            }
            return null;
        });
    }

    private long today() {
        String z = plugin.getConfig().getString("diario.zona-horaria", "");
        ZoneId zone;
        try {
            zone = z == null || z.isBlank() ? ZoneId.systemDefault() : ZoneId.of(z);
        } catch (RuntimeException e) {
            zone = ZoneId.systemDefault();
        }
        return LocalDate.now(zone).toEpochDay();
    }

    private static double cents(double v) {
        return Math.floor(v * 100 + 1e-6) / 100.0;
    }

    // ------------------------------------------------------------------ operaciones genéricas (ciudades usan esto)

    /** Saldo de una cuenta (0 si no existe). Responde en el hilo principal; -1 si hubo error. */
    void balance(String account, Consumer<Double> done) {
        plugin.db().run(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT balance FROM botanic_bank WHERE account = ?")) {
                ps.setString(1, account);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getDouble(1) : 0.0;
                }
            }
        }).whenComplete((v, err) -> Bukkit.getScheduler().runTask(plugin, () -> done.accept(err == null ? v : -1.0)));
    }

    /** Suma a una cuenta. done(true) si se guardó. */
    void add(String account, double amount, Consumer<Boolean> done) {
        plugin.db().run(c -> addSql(c, account, amount))
                .whenComplete((v, err) -> Bukkit.getScheduler().runTask(plugin, () -> done.accept(err == null)));
    }

    private static Void addSql(Connection c, String account, double amount) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO botanic_bank (account, balance) VALUES (?, ?) ON DUPLICATE KEY UPDATE balance = balance + VALUES(balance)")) {
            ps.setString(1, account);
            ps.setDouble(2, amount);
            ps.executeUpdate();
        }
        return null;
    }

    /** Resta de una cuenta solo si alcanza. done(true) si se restó. */
    void take(String account, double amount, Consumer<Boolean> done) {
        plugin.db().run(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE botanic_bank SET balance = balance - ? WHERE account = ? AND balance >= ?")) {
                ps.setDouble(1, amount);
                ps.setString(2, account);
                ps.setDouble(3, amount);
                return ps.executeUpdate() == 1;
            }
        }).whenComplete((ok, err) -> Bukkit.getScheduler().runTask(plugin, () -> done.accept(err == null && Boolean.TRUE.equals(ok))));
    }

    /** Vacía una cuenta y devuelve lo que tenía (o -1 si hubo error). */
    private void takeAll(String account, Consumer<Double> done) {
        plugin.db().run(c -> BotanicDb.transaction(c, conn -> {
            double bal = 0;
            try (PreparedStatement ps = conn.prepareStatement("SELECT balance FROM botanic_bank WHERE account = ? FOR UPDATE")) {
                ps.setString(1, account);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        bal = cents(rs.getDouble(1));
                    }
                }
            }
            if (bal > 0) {
                try (PreparedStatement ps = conn.prepareStatement("UPDATE botanic_bank SET balance = balance - ? WHERE account = ?")) {
                    ps.setDouble(1, bal);
                    ps.setString(2, account);
                    ps.executeUpdate();
                }
            }
            return bal;
        })).whenComplete((v, err) -> Bukkit.getScheduler().runTask(plugin, () -> done.accept(err == null ? v : -1.0)));
    }

    // ------------------------------------------------------------------ jugadores

    private boolean begin(Player p) {
        if (!open()) {
            plugin.send(p, "bank-closed");
            return false;
        }
        if (!busy.add(account(p.getUniqueId()))) {
            plugin.send(p, "bank-busy");
            return false;
        }
        return true;
    }

    private void end(Player p) {
        busy.remove(account(p.getUniqueId()));
    }

    /** null si no es un número válido; "todo" se resuelve fuera. */
    static Double parse(String text) {
        try {
            double v = Double.parseDouble(text.replace(",", ".").replace("$", ""));
            return Double.isFinite(v) && v > 0 ? cents(v) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    void show(Player p) {
        if (!open()) {
            plugin.send(p, "bank-closed");
            return;
        }
        balance(account(p.getUniqueId()), bal -> {
            if (bal < 0) {
                plugin.send(p, "bank-error");
                return;
            }
            if (plugin.isBedrock(p)) {
                BankForms.open(plugin, this, p, bal);
            } else {
                plugin.send(p, "bank-balance", "balance", plugin.shop().money(bal), "wallet", plugin.shop().money(plugin.shop().balance(p)));
            }
        });
    }

    void deposit(Player p, String text) {
        double wallet = cents(plugin.shop().balance(p));
        Double amount = "todo".equalsIgnoreCase(text) || "all".equalsIgnoreCase(text) ? (wallet > 0 ? wallet : null) : parse(text);
        if (amount == null) {
            plugin.send(p, "usage", "usage", "/banco depositar <cantidad|todo>");
            return;
        }
        if (!begin(p)) {
            return;
        }
        if (!plugin.shop().withdraw(p, amount, "banco-deposito", "")) {
            end(p);
            plugin.send(p, "shop-no-money", "price", plugin.shop().money(amount), "balance", plugin.shop().money(wallet));
            return;
        }
        add(account(p.getUniqueId()), amount, ok -> {
            if (!ok) {
                plugin.shop().payOffline(p, amount, "banco-reembolso", "falló el depósito");
                end(p);
                plugin.send(p, "bank-error");
                return;
            }
            balance(account(p.getUniqueId()), bal -> {
                end(p);
                plugin.send(p, "bank-deposited", "amount", plugin.shop().money(amount), "balance", plugin.shop().money(Math.max(0, bal)));
            });
        });
    }

    void withdraw(Player p, String text) {
        if (!begin(p)) {
            return;
        }
        String acc = account(p.getUniqueId());
        Consumer<Double> pay = amount -> {
            if (amount <= 0) {
                end(p);
                plugin.send(p, amount < 0 ? "bank-error" : "bank-not-enough");
                return;
            }
            if (!plugin.shop().payOffline(p, amount, "banco-retiro", "")) {
                add(acc, amount, ok -> {
                    end(p);
                    plugin.send(p, "bank-error");
                });
                return;
            }
            balance(acc, bal -> {
                end(p);
                plugin.send(p, "bank-withdrawn", "amount", plugin.shop().money(amount), "balance", plugin.shop().money(Math.max(0, bal)));
            });
        };
        if ("todo".equalsIgnoreCase(text) || "all".equalsIgnoreCase(text)) {
            takeAll(acc, pay);
            return;
        }
        Double amount = parse(text);
        if (amount == null) {
            end(p);
            plugin.send(p, "usage", "usage", "/banco retirar <cantidad|todo>");
            return;
        }
        take(acc, amount, ok -> pay.accept(ok ? amount : 0.0));
    }

    // ------------------------------------------------------------------ interés

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        double rate = plugin.getConfig().getDouble("banco.interes-diario", 0.2) / 100.0;
        if (!open() || rate <= 0) {
            return;
        }
        Player p = e.getPlayer();
        double cap = plugin.getConfig().getDouble("banco.interes-maximo-dia", 200);
        // T1.5: solo con una misión en las últimas 24 h y tiempo activo; si no, el día se pierde
        AntiAlt alt = plugin.antiAlt();
        boolean eligible = alt == null || !alt.known(p) || BankInterest.eligible(alt.missionRecently(p), alt.active24h(p),
                plugin.getConfig().getLong("banco.tiempo-activo-minimo-minutos", 30) * 60);
        long day = today();
        String acc = account(p.getUniqueId());
        plugin.db().run(c -> BotanicDb.transaction(c, conn -> {
            double bal;
            long last;
            try (PreparedStatement ps = conn.prepareStatement("SELECT balance, interest_day FROM botanic_bank WHERE account = ? FOR UPDATE")) {
                ps.setString(1, acc);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        return 0.0;
                    }
                    bal = rs.getDouble(1);
                    last = rs.getLong(2);
                }
            }
            long days = last <= 0 ? 0 : Math.min(7, day - last);
            double interest = days <= 0 || !eligible ? 0 : cents(Math.min(bal * rate, cap) * days);
            if (last != day) {
                try (PreparedStatement ps = conn.prepareStatement("UPDATE botanic_bank SET balance = balance + ?, interest_day = ? WHERE account = ?")) {
                    ps.setDouble(1, interest);
                    ps.setLong(2, day);
                    ps.setString(3, acc);
                    ps.executeUpdate();
                }
            }
            return interest;
        })).whenComplete((interest, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (err == null && interest != null && interest > 0) {
                plugin.ledger().log(p.getUniqueId(), p.getName(), "banco-interes", interest, "");
                if (p.isOnline()) {
                    plugin.send(p, "bank-interest", "amount", plugin.shop().money(interest));
                }
            }
        }));
    }
}
