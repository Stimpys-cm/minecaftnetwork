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

/**
 * Contratos P2P en MariaDB (T3.7), JDBC puro para poder probarlo sin servidor. El dinero ya se descontó al que
 * publica (garantía); cada cierre (cumplir, cancelar, vencer) es un UPDATE condicionado a status = 'OPEN', así que
 * solo uno gana aunque lleguen a la vez, y solo quien gana mueve el dinero.
 */
final class ContractStore {

    record Contract(long id, UUID poster, String material, int amount, long reward, long fee, String status, long expiresAt) {}

    private ContractStore() {}

    static long insert(Connection c, UUID poster, String material, int amount, long reward, long fee, long now, long expires) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO p2p_contracts (poster, material, amount, reward, fee, created_at, expires_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setBytes(1, EconomyStore.bytes(poster));
            ps.setString(2, material);
            ps.setInt(3, amount);
            ps.setLong(4, reward);
            ps.setLong(5, fee);
            ps.setTimestamp(6, new Timestamp(now));
            ps.setTimestamp(7, new Timestamp(expires));
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    /** Lo cumple filler (no puede ser quien lo publicó). true = este cierre ganó. */
    static boolean fill(Connection c, long id, UUID filler, long now) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE p2p_contracts FORCE INDEX (PRIMARY) SET status = 'DONE', filler = ?, closed_at = ? "
                + "WHERE id = ? AND status = 'OPEN' AND expires_at > ? AND poster <> ?")) {
            ps.setBytes(1, EconomyStore.bytes(filler));
            ps.setTimestamp(2, new Timestamp(now));
            ps.setLong(3, id);
            ps.setTimestamp(4, new Timestamp(now));
            ps.setBytes(5, EconomyStore.bytes(filler));
            return update(ps);
        }
    }

    /** Lo cancela quien lo publicó. true = ganó (hay que devolverle la garantía). */
    static boolean cancel(Connection c, long id, UUID poster, long now) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE p2p_contracts FORCE INDEX (PRIMARY) SET status = 'CANCELLED', closed_at = ? "
                + "WHERE id = ? AND status = 'OPEN' AND poster = ?")) {
            ps.setTimestamp(1, new Timestamp(now));
            ps.setLong(2, id);
            ps.setBytes(3, EconomyStore.bytes(poster));
            return update(ps);
        }
    }

    /** Vence uno (lo llama el barrido). true = ganó (hay que devolver la garantía). */
    static boolean expire(Connection c, long id, long now) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE p2p_contracts FORCE INDEX (PRIMARY) SET status = 'EXPIRED', closed_at = ? "
                + "WHERE id = ? AND status = 'OPEN' AND expires_at <= ?")) {
            ps.setTimestamp(1, new Timestamp(now));
            ps.setLong(2, id);
            ps.setTimestamp(3, new Timestamp(now));
            return update(ps);
        }
    }

    /**
     * Si dos cierres chocan, InnoDB puede abortar uno por bloqueo mutuo: ese no ganó (el otro sigue), así que no mueve
     * nada. Se trata como "no ganó".
     */
    private static boolean update(PreparedStatement ps) throws SQLException {
        try {
            return ps.executeUpdate() == 1;
        } catch (java.sql.SQLTransactionRollbackException deadlock) {
            return false;
        }
    }

    static List<Contract> open(Connection c, long now) throws SQLException {
        return list(c, "SELECT id, poster, material, amount, reward, fee, status, expires_at FROM p2p_contracts "
                + "WHERE status = 'OPEN' AND expires_at > ? ORDER BY reward DESC, id LIMIT 200", now);
    }

    static List<Contract> expired(Connection c, long now) throws SQLException {
        return list(c, "SELECT id, poster, material, amount, reward, fee, status, expires_at FROM p2p_contracts "
                + "WHERE status = 'OPEN' AND expires_at <= ? LIMIT 200", now);
    }

    static Contract byId(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT id, poster, material, amount, reward, fee, status, expires_at FROM p2p_contracts WHERE id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? new Contract(rs.getLong(1), EconomyStore.uuid(rs.getBytes(2)), rs.getString(3), rs.getInt(4),
                        rs.getLong(5), rs.getLong(6), rs.getString(7), rs.getTimestamp(8).getTime()) : null;
            }
        }
    }

    static int openCount(Connection c, UUID poster) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM p2p_contracts WHERE poster = ? AND status = 'OPEN'")) {
            ps.setBytes(1, EconomyStore.bytes(poster));
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    private static List<Contract> list(Connection c, String sql, long now) throws SQLException {
        List<Contract> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setTimestamp(1, new Timestamp(now));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new Contract(rs.getLong(1), EconomyStore.uuid(rs.getBytes(2)), rs.getString(3), rs.getInt(4),
                            rs.getLong(5), rs.getLong(6), rs.getString(7), rs.getTimestamp(8).getTime()));
                }
            }
        }
        return out;
    }

    /** Comisión que se destruye al cumplirse (redondeo hacia abajo, nunca negativa ni mayor que el pago). */
    static long fee(long reward, double rate) {
        if (reward <= 0 || rate <= 0) {
            return 0;
        }
        return Math.min(reward, (long) Math.floor(reward * Math.min(rate, 1.0)));
    }
}
