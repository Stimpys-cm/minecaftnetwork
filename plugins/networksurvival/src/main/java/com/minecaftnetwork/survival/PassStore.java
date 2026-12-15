package com.minecaftnetwork.survival;

import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** T5.6: SQL del Pase sobre {@code seasons} y {@code season_progress} de V1. Fuera del hilo principal. */
final class PassStore {

    private PassStore() {}

    /** Id de la temporada por nombre (la crea si no existe). */
    static int season(Connection c, String name, LocalDate start, LocalDate end) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT id FROM seasons WHERE name = ? ORDER BY id LIMIT 1")) {
            ps.setString(1, name);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return rs.getInt(1);
                }
            }
        }
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO seasons (name, starts_at, ends_at) VALUES (?, ?, ?)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, name);
            ps.setDate(2, Date.valueOf(start));
            ps.setDate(3, Date.valueOf(end));
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    /** Suma XP del Pase (y del podio) y actualiza el nivel. */
    static void addXp(Connection c, int season, Map<UUID, Long> xp, int perLevel, int max) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO season_progress (season_id, uuid, pass_xp, pass_tier, season_score) VALUES (?, ?, ?, LEAST(?, ? DIV ?), ?) "
                + "ON DUPLICATE KEY UPDATE pass_xp = pass_xp + VALUES(pass_xp), season_score = season_score + VALUES(season_score), "
                + "pass_tier = LEAST(?, (pass_xp) DIV ?)")) {
            for (Map.Entry<UUID, Long> e : xp.entrySet()) {
                ps.setInt(1, season);
                ps.setBytes(2, EconomyStore.bytes(e.getKey()));
                ps.setLong(3, e.getValue());
                ps.setInt(4, max);
                ps.setLong(5, e.getValue());
                ps.setInt(6, perLevel);
                ps.setLong(7, e.getValue());
                ps.setInt(8, max);
                ps.setInt(9, perLevel);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    /** {xp, premium (0/1)} del jugador en la temporada. */
    static long[] get(Connection c, int season, UUID player) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT pass_xp, premium FROM season_progress WHERE season_id = ? AND uuid = ?")) {
            ps.setInt(1, season);
            ps.setBytes(2, EconomyStore.bytes(player));
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? new long[]{rs.getLong(1), rs.getInt(2)} : new long[]{0, 0};
            }
        }
    }

    /** Reclama los niveles gratis alcanzados que faltaban (una sola vez cada uno). Devuelve cuáles. */
    static List<Integer> claim(Connection c, int season, UUID player, int perLevel, int max) throws SQLException {
        byte[] id = EconomyStore.bytes(player);
        long xp;
        byte[] bits;
        try (PreparedStatement ps = c.prepareStatement("SELECT pass_xp, claimed_free FROM season_progress WHERE season_id = ? AND uuid = ? FOR UPDATE")) {
            ps.setInt(1, season);
            ps.setBytes(2, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return List.of();
                }
                xp = rs.getLong(1);
                bits = rs.getBytes(2);
            }
        }
        List<Integer> levels = PassRules.claimable(bits == null ? new byte[0] : bits, PassRules.tier(xp, perLevel, max));
        if (levels.isEmpty()) {
            return levels;
        }
        byte[] out = bits == null ? new byte[0] : bits;
        for (int l : levels) {
            out = PassRules.mark(out, l);
        }
        try (PreparedStatement ps = c.prepareStatement("UPDATE season_progress SET claimed_free = ? WHERE season_id = ? AND uuid = ?")) {
            ps.setBytes(1, out);
            ps.setInt(2, season);
            ps.setBytes(3, id);
            ps.executeUpdate();
        }
        return levels;
    }

    /** Los mejores de la temporada por puntaje del Pase. */
    static List<UUID> top(Connection c, int season, int n) throws SQLException {
        List<UUID> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT uuid FROM season_progress WHERE season_id = ? AND season_score > 0 ORDER BY season_score DESC LIMIT ?")) {
            ps.setInt(1, season);
            ps.setInt(2, n);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(EconomyStore.uuid(rs.getBytes(1)));
                }
            }
        }
        return out;
    }

    /** Cierre de temporada: el prestigio de temporada de las ciudades vuelve a 0 (el resto no se toca). */
    static int resetCityPrestige(Connection c) throws SQLException {
        try (Statement st = c.createStatement()) {
            return st.executeUpdate("UPDATE cities SET prestige_season = 0");
        }
    }
}
