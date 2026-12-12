package com.minecaftnetwork.survival;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Kit de Anfitrión: SQL de host_events (V16). Cada cierre es un UPDATE condicionado a ABIERTO: el premio sale una sola vez. */
final class HostStore {

    private HostStore() {}

    record HostEvent(long id, UUID host, String name, long prize, String world, int x, int y, int z, int radius, long endsAt) {}

    static long open(Connection c, UUID host, String name, long prize, String world, int x, int y, int z, int radius, long now, long endsAt)
            throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO host_events (host, name, prize, world, x, y, z, radius, created_at, ends_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setBytes(1, EconomyStore.bytes(host));
            ps.setString(2, name);
            ps.setLong(3, prize);
            ps.setString(4, world);
            ps.setInt(5, x);
            ps.setInt(6, y);
            ps.setInt(7, z);
            ps.setInt(8, radius);
            ps.setTimestamp(9, new Timestamp(now));
            ps.setTimestamp(10, new Timestamp(endsAt));
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    /** Cierra si sigue ABIERTO. true = este llamado lo cerró (y le toca pagar o devolver). */
    static boolean close(Connection c, long id, String state, UUID winner, long now) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE host_events SET state = ?, winner = ?, closed_at = ? WHERE id = ? AND state = 'ABIERTO'")) {
            ps.setString(1, state);
            ps.setBytes(2, winner == null ? null : EconomyStore.bytes(winner));
            ps.setTimestamp(3, new Timestamp(now));
            ps.setLong(4, id);
            return ps.executeUpdate() == 1;
        }
    }

    static List<HostEvent> openEvents(Connection c) throws SQLException {
        List<HostEvent> out = new ArrayList<>();
        try (Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT id, host, name, prize, world, x, y, z, radius, ends_at FROM host_events WHERE state = 'ABIERTO' ORDER BY id")) {
            while (rs.next()) {
                out.add(new HostEvent(rs.getLong(1), EconomyStore.uuid(rs.getBytes(2)), rs.getString(3), rs.getLong(4), rs.getString(5),
                        rs.getInt(6), rs.getInt(7), rs.getInt(8), rs.getInt(9), rs.getTimestamp(10).getTime()));
            }
        }
        return out;
    }

    /** Cuándo organizó por última vez (0 = nunca). */
    static long lastHosted(Connection c, UUID host) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT MAX(created_at) FROM host_events WHERE host = ?")) {
            ps.setBytes(1, EconomyStore.bytes(host));
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getTimestamp(1) != null ? rs.getTimestamp(1).getTime() : 0;
            }
        }
    }
}
