package com.minecaftnetwork.survival;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Botanic Economy: registro de cada movimiento de dinero que hace el Survival (tienda, subastas, misiones, cajas,
 * recompensas, banco, tiendas de jugadores).
 *
 * <p>Se guarda en MariaDB (botanic_transactions) cada 10 segundos en un lote. Si no hay base de datos, va a
 * plugins/NetworkSurvival/registros/economia-AAAA-MM-DD.log. Los pagos que hace EssentialsX por su cuenta (/pay)
 * no pasan por aquí.
 *
 * <p>Control de duplicaciones: si un jugador gana más de {@code economia.alerta-por-hora} en una hora, se avisa una vez
 * al staff conectado y a la consola.
 */
final class Ledger {

    record Entry(long at, String uuid, String name, String type, double amount, String detail) {}

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final NetworkSurvival plugin;
    private final List<Entry> queue = new ArrayList<>();
    private final Map<UUID, double[]> hourly = new HashMap<>();   // uuid → {ganado, hora, ya avisado}
    private BukkitTask task;

    Ledger(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    void start() {
        if (plugin.db().available()) {
            plugin.db().write("tabla de transacciones", c -> {
                try (Statement st = c.createStatement()) {
                    st.executeUpdate("""
                            CREATE TABLE IF NOT EXISTS botanic_transactions (
                              id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                              at BIGINT NOT NULL,
                              uuid CHAR(36) NOT NULL,
                              name VARCHAR(32) NOT NULL,
                              type VARCHAR(32) NOT NULL,
                              amount DOUBLE NOT NULL,
                              detail VARCHAR(255) NOT NULL,
                              INDEX idx_uuid (uuid, at),
                              INDEX idx_at (at)
                            ) CHARACTER SET utf8mb4""");
                }
                return null;
            });
        }
        stop();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::flush, 200L, 200L);
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    void shutdown() {
        stop();
        flush();
    }

    /**
     * Anota un movimiento. {@code amount} positivo = el jugador recibe, negativo = paga.
     * Tipos usados: tienda-compra, tienda-venta, monstruo, diario, mision, mision-bonus, caja, subasta-compra,
     * subasta-venta, banco-deposito, banco-retiro, banco-interes, tienda-jugador-compra, tienda-jugador-venta.
     */
    void log(UUID id, String name, String type, double amount, String detail) {
        if (amount == 0 || id == null) {
            return;
        }
        String n = name == null ? "?" : name.length() > 32 ? name.substring(0, 32) : name;
        String d = detail == null ? "" : detail.length() > 255 ? detail.substring(0, 255) : detail;
        queue.add(new Entry(System.currentTimeMillis(), id.toString(), n, type, Math.round(amount * 100) / 100.0, d));
        if (amount > 0) {
            watch(id, n, amount);
        }
    }

    void log(Player p, String type, double amount, String detail) {
        log(p.getUniqueId(), p.getName(), type, amount, detail);
    }

    private void watch(UUID id, String name, double amount) {
        double limit = plugin.getConfig().getDouble("economia.alerta-por-hora", 50_000);
        if (limit <= 0) {
            return;
        }
        long hour = System.currentTimeMillis() / 3_600_000L;
        double[] st = hourly.computeIfAbsent(id, k -> new double[]{0, hour, 0});
        if (st[1] != hour) {
            st[0] = 0;
            st[1] = hour;
            st[2] = 0;
        }
        st[0] += amount;
        if (st[0] > limit && st[2] == 0) {
            st[2] = 1;
            String msg = "<red>[Economía]</red> <white>" + Botanic.MM.escapeTags(name) + "</white> <gray>ganó <white>"
                    + plugin.shop().money(st[0]) + "</white> en esta hora (límite de aviso " + plugin.shop().money(limit)
                    + "). Revisa /ns economia " + Botanic.MM.escapeTags(name);
            plugin.getLogger().warning("Economía: " + name + " ganó " + st[0] + " en una hora (límite de aviso " + limit + ")");
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.hasPermission(Commands.ADMIN)) {
                    p.sendMessage(Botanic.MM.deserialize(msg));
                }
            }
        }
    }

    void forget(UUID id) {
        hourly.remove(id);
    }

    private void flush() {
        if (queue.isEmpty()) {
            return;
        }
        List<Entry> batch = new ArrayList<>(queue);
        queue.clear();
        if (plugin.db().available()) {
            plugin.db().run(c -> {
                try (PreparedStatement ps = c.prepareStatement(
                        "INSERT INTO botanic_transactions (at, uuid, name, type, amount, detail) VALUES (?, ?, ?, ?, ?, ?)")) {
                    for (Entry e : batch) {
                        ps.setLong(1, e.at());
                        ps.setString(2, e.uuid());
                        ps.setString(3, e.name());
                        ps.setString(4, e.type());
                        ps.setDouble(5, e.amount());
                        ps.setString(6, e.detail());
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
                return null;
            }).exceptionally(e -> {
                plugin.getLogger().warning("No se pudo guardar el registro de economía en MariaDB; va al archivo: " + e.getMessage());
                writeFile(batch);
                return null;
            });
        } else {
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> writeFile(batch));
        }
    }

    private synchronized void writeFile(List<Entry> batch) {
        File dir = new File(plugin.getDataFolder(), "registros");
        if (!dir.exists() && !dir.mkdirs()) {
            return;
        }
        File f = new File(dir, "economia-" + LocalDate.now() + ".log");
        StringBuilder sb = new StringBuilder();
        for (Entry e : batch) {
            sb.append(LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(e.at()), java.time.ZoneId.systemDefault()).format(TIME))
                    .append(' ').append(e.name()).append(' ').append(e.uuid()).append(' ').append(e.type()).append(' ')
                    .append(e.amount()).append(' ').append(e.detail()).append('\n');
        }
        try {
            Files.writeString(f.toPath(), sb.toString(), StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            plugin.getLogger().warning("No se pudo escribir " + f + ": " + e.getMessage());
        }
    }

    /** Últimos movimientos de un jugador (para /ns economia). Responde en el hilo principal. */
    void recent(String name, int limit, java.util.function.Consumer<List<Entry>> done) {
        if (!plugin.db().available()) {
            done.accept(List.of());
            return;
        }
        plugin.db().run(c -> {
            List<Entry> out = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT at, uuid, name, type, amount, detail FROM botanic_transactions WHERE name = ? ORDER BY id DESC LIMIT ?")) {
                ps.setString(1, name);
                ps.setInt(2, limit);
                try (var rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(new Entry(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getDouble(5), rs.getString(6)));
                    }
                }
            }
            return out;
        }).whenComplete((list, err) -> Bukkit.getScheduler().runTask(plugin, () -> done.accept(err == null ? list : List.of())));
    }

    static String time(long at) {
        return LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(at), java.time.ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("dd/MM HH:mm"));
    }

}
