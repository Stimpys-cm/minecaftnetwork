package com.minecaftnetwork.survival;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.UUID;

/** T4.6: SQL del KOTH ({@code koth_events}, V1 + V9). Fuera del hilo principal. */
final class KothStore {

    private KothStore() {}

    /** Guarda un KOTH terminado. Sin ganador: winner null. city: su ciudad nueva (para el prestigio de esa semana). */
    static void record(Connection c, long started, long ended, UUID winner, Integer clan, Integer city, long prestigeWeek) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO koth_events (started_at, ended_at, winner_clan, winner_uuid, winner_city, prestige_week)"
                + " VALUES (?, ?, ?, ?, ?, ?)")) {
            ps.setTimestamp(1, new Timestamp(started));
            ps.setTimestamp(2, new Timestamp(ended));
            if (clan == null) {
                ps.setNull(3, Types.INTEGER);
            } else {
                ps.setInt(3, clan);
            }
            if (winner == null) {
                ps.setNull(4, Types.BINARY);
            } else {
                ps.setBytes(4, EconomyStore.bytes(winner));
            }
            if (city == null) {
                ps.setNull(5, Types.INTEGER);
            } else {
                ps.setInt(5, city);
            }
            ps.setLong(6, prestigeWeek);
            ps.executeUpdate();
        }
    }

    /** KOTH capturados por una ciudad en una semana de prestigio. */
    static int captures(Connection c, int city, long prestigeWeek) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM koth_events WHERE winner_city = ? AND prestige_week = ?")) {
            ps.setInt(1, city);
            ps.setLong(2, prestigeWeek);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }
}
