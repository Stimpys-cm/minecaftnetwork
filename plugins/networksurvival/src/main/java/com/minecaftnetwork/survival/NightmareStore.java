package com.minecaftnetwork.survival;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * T4.4: SQL de Pesadilla sobre las tablas de V1 ({@code dungeon_runs}, {@code dungeon_run_players},
 * {@code weekly_counters}). Todo corre fuera del hilo principal, dentro de una transacción de {@link AsyncDb}.
 */
final class NightmareStore {

    private NightmareStore() {}

    /** Guarda una partida terminada. deaths/lost: por jugador. Devuelve el id. */
    static long record(Connection c, String dungeon, int level, String week, long started, long ended, boolean won,
                       Map<UUID, Integer> deaths, Map<UUID, Long> lost) throws SQLException {
        long id;
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO dungeon_runs (dungeon, difficulty, affix_week, started_at, ended_at, result, clear_ms)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, dungeon);
            ps.setInt(2, level);
            ps.setString(3, week);
            ps.setTimestamp(4, new Timestamp(started));
            ps.setTimestamp(5, new Timestamp(ended));
            ps.setString(6, won ? "VICTORIA" : "DERROTA");
            if (won) {
                ps.setLong(7, Math.max(0, ended - started));
            } else {
                ps.setNull(7, java.sql.Types.INTEGER);
            }
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                id = rs.getLong(1);
            }
        }
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO dungeon_run_players (run_id, uuid, deaths, wallet_lost) VALUES (?, ?, ?, ?)")) {
            for (Map.Entry<UUID, Integer> e : deaths.entrySet()) {
                ps.setLong(1, id);
                ps.setBytes(2, EconomyStore.bytes(e.getKey()));
                ps.setInt(3, Math.min(255, e.getValue()));
                ps.setLong(4, lost.getOrDefault(e.getKey(), 0L));
                ps.addBatch();
            }
            ps.executeBatch();
        }
        return id;
    }

    /** ¿Ya ganó esa mazmorra en Normal sin morir? (requisito de Pesadilla) */
    static boolean clearedNormal(Connection c, UUID player, String dungeon) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM dungeon_runs r JOIN dungeon_run_players p ON p.run_id = r.id"
                + " WHERE p.uuid = ? AND r.dungeon = ? AND r.difficulty = 0 AND r.result = 'VICTORIA' AND p.deaths = 0 LIMIT 1")) {
            ps.setBytes(1, EconomyStore.bytes(player));
            ps.setString(2, dungeon);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    /** Cuenta una corrida con premio si aún no llega al tope de la semana. true = le toca premio. */
    static boolean claimReward(Connection c, UUID player, String week, int cap) throws SQLException {
        byte[] id = EconomyStore.bytes(player);
        try (PreparedStatement ps = c.prepareStatement("INSERT IGNORE INTO weekly_counters (uuid, iso_week) VALUES (?, ?)")) {
            ps.setBytes(1, id);
            ps.setString(2, week);
            ps.executeUpdate();
        }
        int runs;
        try (PreparedStatement ps = c.prepareStatement("SELECT nightmare_runs FROM weekly_counters WHERE uuid = ? AND iso_week = ? FOR UPDATE")) {
            ps.setBytes(1, id);
            ps.setString(2, week);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                runs = rs.getInt(1);
            }
        }
        if (runs >= cap) {
            return false;
        }
        try (PreparedStatement ps = c.prepareStatement("UPDATE weekly_counters SET nightmare_runs = nightmare_runs + 1 WHERE uuid = ? AND iso_week = ?")) {
            ps.setBytes(1, id);
            ps.setString(2, week);
            ps.executeUpdate();
        }
        return true;
    }

    /** Victorias de Pesadilla de la semana sin morir (para el ranking). */
    static List<NightmareRules.Clear> clears(Connection c, String week) throws SQLException {
        List<NightmareRules.Clear> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT p.uuid, r.difficulty, r.clear_ms FROM dungeon_runs r JOIN dungeon_run_players p ON p.run_id = r.id"
                + " WHERE r.affix_week = ? AND r.result = 'VICTORIA' AND r.difficulty > 0 AND p.deaths = 0 ORDER BY r.ended_at, r.id")) {
            ps.setString(1, week);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new NightmareRules.Clear(EconomyStore.uuid(rs.getBytes(1)), rs.getInt(2), rs.getLong(3)));
                }
            }
        }
        return out;
    }

    /** Da un título guardado (aunque el jugador no esté conectado). true = era nuevo. */
    static boolean giveTitle(Connection c, UUID player, String titleId, long now) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT IGNORE INTO player_titles (uuid, title_id, earned_at) VALUES (?, ?, ?)")) {
            ps.setBytes(1, EconomyStore.bytes(player));
            ps.setString(2, titleId);
            ps.setTimestamp(3, new Timestamp(now));
            return ps.executeUpdate() == 1;
        }
    }
}
