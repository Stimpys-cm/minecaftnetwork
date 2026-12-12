package com.minecaftnetwork.survival;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** T5.1: SQL de los Proyectos de la Aldea (V10). Fuera del hilo principal, en transacciones de {@link AsyncDb}. */
final class ProjectStore {

    private ProjectStore() {}

    /** Estado de un proyecto: fase, lo donado por requisito y los mayores donantes (en orden). */
    record Snapshot(int phase, Map<String, Long> have, List<UUID> top) {}

    static Snapshot load(Connection c, String project, int topN) throws SQLException {
        int phase = 0;
        try (PreparedStatement ps = c.prepareStatement("SELECT phase FROM village_projects WHERE id = ?")) {
            ps.setString(1, project);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    phase = rs.getInt(1);
                }
            }
        }
        Map<String, Long> have = new HashMap<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT item, amount FROM village_project_progress WHERE project = ?")) {
            ps.setString(1, project);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    have.put(rs.getString(1), rs.getLong(2));
                }
            }
        }
        List<UUID> top = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT uuid FROM village_project_donors WHERE project = ? ORDER BY points DESC, first_at LIMIT ?")) {
            ps.setString(1, project);
            ps.setInt(2, topN);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    top.add(EconomyStore.uuid(rs.getBytes(1)));
                }
            }
        }
        return new Snapshot(phase, have, top);
    }

    /**
     * Dona a un requisito: acepta como mucho lo que falta (con la fila bloqueada), suma los puntos del donante y lo anota.
     * Devuelve lo aceptado (el resto se le devuelve al jugador).
     */
    static long donate(Connection c, String project, UUID player, String item, long offered, long needed, int requirements, long now)
            throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT IGNORE INTO village_projects (id) VALUES (?)")) {
            ps.setString(1, project);
            ps.executeUpdate();
        }
        try (PreparedStatement ps = c.prepareStatement("INSERT IGNORE INTO village_project_progress (project, item, amount) VALUES (?, ?, 0)")) {
            ps.setString(1, project);
            ps.setString(2, item);
            ps.executeUpdate();
        }
        long have;
        try (PreparedStatement ps = c.prepareStatement("SELECT amount FROM village_project_progress WHERE project = ? AND item = ? FOR UPDATE")) {
            ps.setString(1, project);
            ps.setString(2, item);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                have = rs.getLong(1);
            }
        }
        long accepted = ProjectRules.accept(needed, have, offered);
        if (accepted <= 0) {
            return 0;
        }
        try (PreparedStatement ps = c.prepareStatement("UPDATE village_project_progress SET amount = amount + ? WHERE project = ? AND item = ?")) {
            ps.setLong(1, accepted);
            ps.setString(2, project);
            ps.setString(3, item);
            ps.executeUpdate();
        }
        byte[] id = EconomyStore.bytes(player);
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO village_project_donors (project, uuid, points, first_at) VALUES (?, ?, ?, ?) "
                + "ON DUPLICATE KEY UPDATE points = points + VALUES(points)")) {
            ps.setString(1, project);
            ps.setBytes(2, id);
            ps.setLong(3, ProjectRules.points(accepted, needed, requirements));
            ps.setTimestamp(4, new Timestamp(now));
            ps.executeUpdate();
        }
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO village_project_log (project, uuid, item, amount, ts) VALUES (?, ?, ?, ?, ?)")) {
            ps.setString(1, project);
            ps.setBytes(2, id);
            ps.setString(3, item);
            ps.setLong(4, accepted);
            ps.setTimestamp(5, new Timestamp(now));
            ps.executeUpdate();
        }
        return accepted;
    }

    /** Sube la fase si aún no estaba (solo un servidor la anuncia y construye). true = subió. */
    static boolean advance(Connection c, String project, int phase, boolean completed, long now) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE village_projects SET phase = ?, completed_at = ? WHERE id = ? AND phase < ?")) {
            ps.setInt(1, phase);
            if (completed) {
                ps.setTimestamp(2, new Timestamp(now));
            } else {
                ps.setNull(2, java.sql.Types.TIMESTAMP);
            }
            ps.setString(3, project);
            ps.setInt(4, phase);
            return ps.executeUpdate() == 1;
        }
    }
}
