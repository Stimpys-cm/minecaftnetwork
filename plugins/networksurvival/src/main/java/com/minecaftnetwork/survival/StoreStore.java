package com.minecaftnetwork.survival;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * T6.1: compras de la tienda propia (store_purchases de V1, EXPIRADO de V14). La entrega es idempotente: solo quien
 * pasa la compra de PENDIENTE a ENTREGADO (UPDATE condicionado) entrega el paquete, aunque el pago se revise dos veces
 * o desde dos servidores.
 */
final class StoreStore {

    private StoreStore() {}

    record Purchase(String transactionId, UUID player, String packageKey, long cents, String currency, long received) {}

    static void create(Connection c, String transactionId, UUID player, String packageKey, long cents, String currency, long now)
            throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO store_purchases (transaction_id, uuid, package_key, amount_cents, "
                + "currency, status, received_at) VALUES (?, ?, ?, ?, ?, 'PENDIENTE', ?)")) {
            ps.setString(1, transactionId);
            ps.setBytes(2, EconomyStore.bytes(player));
            ps.setString(3, packageKey);
            ps.setLong(4, cents);
            ps.setString(5, currency);
            ps.setTimestamp(6, new Timestamp(now));
            ps.executeUpdate();
        }
    }

    /** Pendientes creadas desde {@code since}, las más viejas primero. */
    static List<Purchase> pending(Connection c, long since, int limit) throws SQLException {
        List<Purchase> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT transaction_id, uuid, package_key, amount_cents, currency, received_at "
                + "FROM store_purchases WHERE status = 'PENDIENTE' AND received_at >= ? ORDER BY received_at LIMIT ?")) {
            ps.setTimestamp(1, new Timestamp(since));
            ps.setInt(2, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new Purchase(rs.getString(1), EconomyStore.uuid(rs.getBytes(2)), rs.getString(3), rs.getLong(4),
                            rs.getString(5), rs.getTimestamp(6).getTime()));
                }
            }
        }
        return out;
    }

    /** PENDIENTE → ENTREGADO. true solo para quien la cambió (entonces entrega). */
    static boolean markDelivered(Connection c, String transactionId, long now) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE store_purchases SET status = 'ENTREGADO', delivered_at = ? WHERE transaction_id = ? AND status = 'PENDIENTE'")) {
            ps.setTimestamp(1, new Timestamp(now));
            ps.setString(2, transactionId);
            return ps.executeUpdate() == 1;
        }
    }

    /** PENDIENTE → EXPIRADO (venció sin pagarse). Las viejas de más de {@code before} también. */
    static int expire(Connection c, String transactionId, long before) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE store_purchases SET status = 'EXPIRADO' "
                + "WHERE status = 'PENDIENTE' AND (transaction_id = ? OR received_at < ?)")) {
            ps.setString(1, transactionId == null ? "" : transactionId);
            ps.setTimestamp(2, new Timestamp(before));
            return ps.executeUpdate();
        }
    }

    /** Centavos entregados a ese jugador desde {@code since} (para el aviso de gasto). */
    static long spentSince(Connection c, UUID player, long since) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT COALESCE(SUM(amount_cents), 0) FROM store_purchases "
                + "WHERE uuid = ? AND status = 'ENTREGADO' AND received_at >= ?")) {
            ps.setBytes(1, EconomyStore.bytes(player));
            ps.setTimestamp(2, new Timestamp(since));
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }
}
