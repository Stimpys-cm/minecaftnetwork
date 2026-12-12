package com.minecaftnetwork.survival;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** T7.3: ranking ELO de los duelos clasificatorios (duel_ratings, V15). Sin Bukkit. */
final class RatingStore {

    private RatingStore() {}

    record Rating(UUID player, int rating, int wins, int losses) {}

    /** Puntos del jugador en esa temporada y liga (o {@code start} si todavía no jugó). */
    static int get(Connection c, String season, String league, UUID who, int start) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT rating FROM duel_ratings WHERE season = ? AND league = ? AND uuid = ?")) {
            ps.setString(1, season);
            ps.setString(2, league);
            ps.setBytes(3, EconomyStore.bytes(who));
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : start;
            }
        }
    }

    private static int lock(Connection c, String season, String league, UUID who, int start) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT IGNORE INTO duel_ratings (season, league, uuid, rating) VALUES (?, ?, ?, ?)")) {
            ps.setString(1, season);
            ps.setString(2, league);
            ps.setBytes(3, EconomyStore.bytes(who));
            ps.setInt(4, start);
            ps.executeUpdate();
        }
        try (PreparedStatement ps = c.prepareStatement("SELECT rating FROM duel_ratings WHERE season = ? AND league = ? AND uuid = ? FOR UPDATE")) {
            ps.setString(1, season);
            ps.setString(2, league);
            ps.setBytes(3, EconomyStore.bytes(who));
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    private static void set(Connection c, String season, String league, UUID who, int rating, boolean won) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE duel_ratings SET rating = ?, " + (won ? "wins = wins + 1" : "losses = losses + 1")
                + " WHERE season = ? AND league = ? AND uuid = ?")) {
            ps.setInt(1, rating);
            ps.setString(2, season);
            ps.setString(3, league);
            ps.setBytes(4, EconomyStore.bytes(who));
            ps.executeUpdate();
        }
    }

    /** Registra un resultado. Devuelve {antes ganador, después ganador, antes perdedor, después perdedor}. */
    static int[] record(Connection c, String season, String league, UUID winner, UUID loser, int start, int k, int floor) throws SQLException {
        int w = lock(c, season, league, winner, start);
        int l = lock(c, season, league, loser, start);
        int[] next = DuelRules.elo(w, l, k, floor);
        set(c, season, league, winner, next[0], true);
        set(c, season, league, loser, next[1], false);
        return new int[] {w, next[0], l, next[1]};
    }

    static List<Rating> top(Connection c, String season, String league, int n) throws SQLException {
        List<Rating> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT uuid, rating, wins, losses FROM duel_ratings WHERE season = ? AND league = ? "
                + "ORDER BY rating DESC, wins DESC LIMIT ?")) {
            ps.setString(1, season);
            ps.setString(2, league);
            ps.setInt(3, n);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new Rating(EconomyStore.uuid(rs.getBytes(1)), rs.getInt(2), rs.getInt(3), rs.getInt(4)));
                }
            }
        }
        return out;
    }
}
