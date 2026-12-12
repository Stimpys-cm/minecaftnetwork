package com.minecaftnetwork.survival;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Modo staff: SQL de staff_actions (V17). Solo INSERT y SELECT. */
final class StaffStore {

    private StaffStore() {}

    record Action(long id, String staff, String action, String target, String detail, long at) {}

    static void log(Connection c, UUID staff, String staffName, String action, UUID target, String targetName, String detail, long now)
            throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO staff_actions (staff, staff_name, action, target, target_name, detail, created_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?)")) {
            ps.setBytes(1, EconomyStore.bytes(staff));
            ps.setString(2, cut(staffName, 16));
            ps.setString(3, cut(action, 24));
            ps.setBytes(4, target == null ? null : EconomyStore.bytes(target));
            ps.setString(5, targetName == null ? null : cut(targetName, 16));
            ps.setString(6, cut(detail == null ? "" : detail, 200));
            ps.setTimestamp(7, new Timestamp(now));
            ps.executeUpdate();
        }
    }

    /** Lo más nuevo primero. name null = de todos; si no, donde ese nombre es el staff o el jugador afectado. */
    static List<Action> recent(Connection c, String name, int limit) throws SQLException {
        String sql = "SELECT id, staff_name, action, target_name, detail, created_at FROM staff_actions"
                + (name == null ? "" : " WHERE staff_name = ? OR target_name = ?") + " ORDER BY id DESC LIMIT ?";
        List<Action> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            int i = 1;
            if (name != null) {
                ps.setString(i++, name);
                ps.setString(i++, name);
            }
            ps.setInt(i, Math.max(1, Math.min(100, limit)));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new Action(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                            rs.getTimestamp(6).getTime()));
                }
            }
        }
        return out;
    }

    private static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
