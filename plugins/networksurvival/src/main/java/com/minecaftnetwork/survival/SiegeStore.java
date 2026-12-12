package com.minecaftnetwork.survival;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** T5.5: SQL de las Guerras de Asedio (V12). Fuera del hilo principal. */
final class SiegeStore {

    static final long NO_MONEY = -1;
    static final long PENDING = -2;

    private SiegeStore() {}

    record War(long id, int attacker, int defender, long startsAt, String state) {}

    /** Declara cobrando (y destruyendo) el costo de la tesorería del atacante. Devuelve el id, NO_MONEY o PENDING. */
    static long declare(Connection c, int attacker, int defender, long cost, long now, long startsAt) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM siege_wars WHERE state <> 'TERMINADA' AND "
                + "((attacker = ? AND defender = ?) OR (attacker = ? AND defender = ?)) FOR UPDATE")) {
            ps.setInt(1, attacker);
            ps.setInt(2, defender);
            ps.setInt(3, defender);
            ps.setInt(4, attacker);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return PENDING;
                }
            }
        }
        try (PreparedStatement ps = c.prepareStatement("UPDATE nations SET treasury = treasury - ? WHERE id = ? AND treasury >= ?")) {
            ps.setLong(1, cost);
            ps.setInt(2, attacker);
            ps.setLong(3, cost);
            if (ps.executeUpdate() != 1) {
                return NO_MONEY;
            }
        }
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO siege_wars (attacker, defender, declared_at, starts_at) VALUES (?, ?, ?, ?)",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.setInt(1, attacker);
            ps.setInt(2, defender);
            ps.setTimestamp(3, new Timestamp(now));
            ps.setTimestamp(4, new Timestamp(startsAt));
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    /** Guerras programadas o en curso. */
    static List<War> open(Connection c) throws SQLException {
        List<War> out = new ArrayList<>();
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT id, attacker, defender, starts_at, state FROM siege_wars "
                + "WHERE state <> 'TERMINADA' ORDER BY starts_at")) {
            while (rs.next()) {
                out.add(new War(rs.getLong(1), rs.getInt(2), rs.getInt(3), rs.getTimestamp(4).getTime(), rs.getString(5)));
            }
        }
        return out;
    }

    /** Pasa a EN_CURSO (una sola vez). */
    static boolean begin(Connection c, long war) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE siege_wars SET state = 'EN_CURSO' WHERE id = ? AND state = 'PROGRAMADA'")) {
            ps.setLong(1, war);
            return ps.executeUpdate() == 1;
        }
    }

    /** Termina (una sola vez) con ganador y premio hasta bonusUntil. */
    static boolean finish(Connection c, long war, int winner, long bonusUntil) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE siege_wars SET state = 'TERMINADA', winner = ?, bonus_until = ? WHERE id = ? AND state <> 'TERMINADA'")) {
            ps.setInt(1, winner);
            ps.setTimestamp(2, new Timestamp(bonusUntil));
            ps.setLong(3, war);
            return ps.executeUpdate() == 1;
        }
    }

    /** Naciones con premio vigente → hasta cuándo. */
    static Map<Integer, Long> bonuses(Connection c, long now) throws SQLException {
        Map<Integer, Long> out = new HashMap<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT winner, MAX(bonus_until) FROM siege_wars WHERE bonus_until > ? AND winner IS NOT NULL GROUP BY winner")) {
            ps.setTimestamp(1, new Timestamp(now));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.put(rs.getInt(1), rs.getTimestamp(2).getTime());
                }
            }
        }
        return out;
    }
}
