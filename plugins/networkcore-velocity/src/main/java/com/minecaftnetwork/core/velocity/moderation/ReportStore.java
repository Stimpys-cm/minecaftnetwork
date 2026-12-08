package com.minecaftnetwork.core.velocity.moderation;

import com.minecaftnetwork.core.velocity.db.Database;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Reportes de jugadores. Con MariaDB se guardan en la tabla mcn_reports; sin base de datos
 * se quedan en memoria (se pierden al reiniciar el proxy).
 */
public final class ReportStore {

    public record Report(long id, UUID reporter, String reporterName, UUID target, String targetName,
                         String reason, String server, long created, String closedBy, long closedAt) {
        public boolean open() {
            return closedBy == null;
        }
    }

    private final Database db;
    private final Map<Long, Report> memory = new ConcurrentHashMap<>();
    private final AtomicLong nextId = new AtomicLong(1);

    /** db puede ser null: reportes en memoria. */
    public ReportStore(Database db) {
        this.db = db;
    }

    public boolean persistent() {
        return db != null;
    }

    public CompletableFuture<Void> createTables() {
        if (db == null) {
            return CompletableFuture.completedFuture(null);
        }
        return db.run(c -> {
            try (Statement st = c.createStatement()) {
                st.executeUpdate("""
                        CREATE TABLE IF NOT EXISTS mcn_reports (
                          id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                          reporter_uuid CHAR(36) NOT NULL,
                          reporter_name VARCHAR(32) NOT NULL,
                          target_uuid CHAR(36) NOT NULL,
                          target_name VARCHAR(32) NOT NULL,
                          reason VARCHAR(255) NOT NULL,
                          server VARCHAR(32) NULL,
                          created BIGINT NOT NULL,
                          closed_by VARCHAR(32) NULL,
                          closed_at BIGINT NULL,
                          INDEX idx_open (closed_at, created)
                        ) CHARACTER SET utf8mb4""");
            }
            return null;
        });
    }

    private static String cut(String s, int max) {
        return s == null ? null : s.length() > max ? s.substring(0, max) : s;
    }

    public CompletableFuture<Report> add(UUID reporter, String reporterName, UUID target, String targetName,
                                         String reason, String server) {
        long now = System.currentTimeMillis();
        String r = cut(reason, 255);
        if (db == null) {
            Report rep = new Report(nextId.getAndIncrement(), reporter, reporterName, target, targetName, r, server, now, null, 0);
            memory.put(rep.id(), rep);
            return CompletableFuture.completedFuture(rep);
        }
        return db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement("""
                    INSERT INTO mcn_reports (reporter_uuid, reporter_name, target_uuid, target_name, reason, server, created)
                    VALUES (?,?,?,?,?,?,?)""", Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, reporter.toString());
                ps.setString(2, cut(reporterName, 32));
                ps.setString(3, target.toString());
                ps.setString(4, cut(targetName, 32));
                ps.setString(5, r);
                ps.setString(6, cut(server, 32));
                ps.setLong(7, now);
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    long id = keys.next() ? keys.getLong(1) : -1L;
                    return new Report(id, reporter, reporterName, target, targetName, r, server, now, null, 0);
                }
            }
        });
    }

    private static Report read(ResultSet rs) throws java.sql.SQLException {
        long id = rs.getLong(1);
        UUID reporter = UUID.fromString(rs.getString(2));
        String reporterName = rs.getString(3);
        UUID target = UUID.fromString(rs.getString(4));
        String targetName = rs.getString(5);
        String reason = rs.getString(6);
        String server = rs.getString(7);
        long created = rs.getLong(8);
        String closedBy = rs.getString(9);
        long closedAt = rs.getLong(10);
        if (rs.wasNull()) {
            closedAt = 0;
        }
        return new Report(id, reporter, reporterName, target, targetName, reason, server, created, closedBy, closedAt);
    }

    private static final String COLUMNS =
            "id, reporter_uuid, reporter_name, target_uuid, target_name, reason, server, created, closed_by, closed_at";

    /** Reportes abiertos, los más nuevos primero. */
    public CompletableFuture<List<Report>> open(int limit) {
        if (db == null) {
            List<Report> out = new ArrayList<>(memory.values().stream().filter(Report::open)
                    .sorted(Comparator.comparingLong(Report::created).reversed()).limit(limit).toList());
            return CompletableFuture.completedFuture(out);
        }
        return db.run(c -> {
            List<Report> out = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT " + COLUMNS
                    + " FROM mcn_reports WHERE closed_by IS NULL ORDER BY created DESC LIMIT ?")) {
                ps.setInt(1, limit);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(read(rs));
                    }
                }
            }
            return out;
        });
    }

    public CompletableFuture<Integer> countOpen() {
        if (db == null) {
            return CompletableFuture.completedFuture((int) memory.values().stream().filter(Report::open).count());
        }
        return db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM mcn_reports WHERE closed_by IS NULL");
                 ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        });
    }

    public CompletableFuture<Optional<Report>> get(long id) {
        if (db == null) {
            return CompletableFuture.completedFuture(Optional.ofNullable(memory.get(id)));
        }
        return db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT " + COLUMNS + " FROM mcn_reports WHERE id = ?")) {
                ps.setLong(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(read(rs)) : Optional.<Report>empty();
                }
            }
        });
    }

    /** ¿Este jugador ya tiene un reporte abierto contra ese otro? */
    public CompletableFuture<Boolean> hasOpen(UUID reporter, UUID target) {
        if (db == null) {
            return CompletableFuture.completedFuture(memory.values().stream()
                    .anyMatch(r -> r.open() && r.reporter().equals(reporter) && r.target().equals(target)));
        }
        return db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT 1 FROM mcn_reports WHERE closed_by IS NULL AND reporter_uuid = ? AND target_uuid = ? LIMIT 1")) {
                ps.setString(1, reporter.toString());
                ps.setString(2, target.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next();
                }
            }
        });
    }

    /** Cierra el reporte; devuelve el reporte cerrado, o vacío si no existía o ya estaba cerrado. */
    public CompletableFuture<Optional<Report>> close(long id, String staffName) {
        long now = System.currentTimeMillis();
        if (db == null) {
            Report r = memory.get(id);
            if (r == null || !r.open()) {
                return CompletableFuture.completedFuture(Optional.empty());
            }
            Report closed = new Report(r.id(), r.reporter(), r.reporterName(), r.target(), r.targetName(),
                    r.reason(), r.server(), r.created(), staffName, now);
            memory.put(id, closed);
            return CompletableFuture.completedFuture(Optional.of(closed));
        }
        return db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE mcn_reports SET closed_by = ?, closed_at = ? WHERE id = ? AND closed_by IS NULL")) {
                ps.setString(1, cut(staffName, 32));
                ps.setLong(2, now);
                ps.setLong(3, id);
                if (ps.executeUpdate() == 0) {
                    return Optional.<Report>empty();
                }
            }
            try (PreparedStatement ps = c.prepareStatement("SELECT " + COLUMNS + " FROM mcn_reports WHERE id = ?")) {
                ps.setLong(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(read(rs)) : Optional.<Report>empty();
                }
            }
        });
    }
}
