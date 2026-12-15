package com.minecaftnetwork.survival;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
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
 * SQL de las subastas y del buzón (T1.6), sin Bukkit para probarlo contra MariaDB. Cada cambio de estado es un
 * {@code UPDATE ... WHERE status='ACTIVE'}: si no cambia exactamente una fila, otro llegó antes y no se entrega nada.
 * Los objetos van en bytes ({@code ItemStack#serializeAsBytes}); el dinero en centavos.
 */
final class AuctionStore {

    record Row(long id, UUID seller, byte[] item, long price, long listedAt, long expiresAt) {}

    record Mail(long id, String kind, byte[] payload, long amount, String source, long createdAt) {}

    private AuctionStore() {}

    // ------------------------------------------------------------------ subastas

    static long insert(Connection c, UUID seller, byte[] item, long price, long listedAt, long expiresAt) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO auctions (seller, item, item_hash, price, listed_at, expires_at, status) "
                + "VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE')", Statement.RETURN_GENERATED_KEYS)) {
            ps.setBytes(1, EconomyStore.bytes(seller));
            ps.setBytes(2, item);
            ps.setBytes(3, sha256(item));
            ps.setLong(4, price);
            ps.setTimestamp(5, new Timestamp(listedAt));
            ps.setTimestamp(6, new Timestamp(expiresAt));
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                if (!rs.next()) {
                    throw new SQLException("La subasta no devolvió id");
                }
                return rs.getLong(1);
            }
        }
    }

    /** Compra: true solo para quien cambia la fila de ACTIVE a SOLD (y si no ha caducado). */
    static boolean buy(Connection c, long id, UUID buyer, long now) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE auctions SET status = 'SOLD', buyer = ?, closed_at = ? "
                + "WHERE id = ? AND status = 'ACTIVE' AND expires_at > ?")) {
            ps.setBytes(1, EconomyStore.bytes(buyer));
            ps.setTimestamp(2, new Timestamp(now));
            ps.setLong(3, id);
            ps.setTimestamp(4, new Timestamp(now));
            return ps.executeUpdate() == 1;
        }
    }

    /** El vendedor la quita. */
    static boolean cancel(Connection c, long id, UUID seller, long now) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE auctions SET status = 'CANCELLED', closed_at = ? "
                + "WHERE id = ? AND seller = ? AND status = 'ACTIVE'")) {
            ps.setTimestamp(1, new Timestamp(now));
            ps.setLong(2, id);
            ps.setBytes(3, EconomyStore.bytes(seller));
            return ps.executeUpdate() == 1;
        }
    }

    /** Caduca y manda el objeto al buzón del vendedor, en la misma transacción (la llama {@code AsyncDb.transaction}). */
    static boolean expire(Connection c, long id, long now) throws SQLException {
        UUID seller;
        byte[] item;
        try (PreparedStatement ps = c.prepareStatement("SELECT seller, item FROM auctions WHERE id = ? AND status = 'ACTIVE' "
                + "AND expires_at <= ? FOR UPDATE")) {
            ps.setLong(1, id);
            ps.setTimestamp(2, new Timestamp(now));
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return false;
                }
                seller = EconomyStore.uuid(rs.getBytes(1));
                item = rs.getBytes(2);
            }
        }
        try (PreparedStatement ps = c.prepareStatement("UPDATE auctions SET status = 'EXPIRED', closed_at = ? WHERE id = ? AND status = 'ACTIVE'")) {
            ps.setTimestamp(1, new Timestamp(now));
            ps.setLong(2, id);
            if (ps.executeUpdate() != 1) {
                return false;
            }
        }
        mailItem(c, seller, item, "subasta-caducada", now);
        return true;
    }

    static List<Row> active(Connection c) throws SQLException {
        List<Row> out = new ArrayList<>();
        try (Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT id, seller, item, price, listed_at, expires_at FROM auctions "
                     + "WHERE status = 'ACTIVE' ORDER BY id")) {
            while (rs.next()) {
                out.add(new Row(rs.getLong(1), EconomyStore.uuid(rs.getBytes(2)), rs.getBytes(3), rs.getLong(4),
                        rs.getTimestamp(5).getTime(), rs.getTimestamp(6).getTime()));
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ buzón

    static long mailItem(Connection c, UUID owner, byte[] item, String source, long now) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO mailbox (uuid, created_at, kind, payload, source) VALUES (?, ?, 'ITEM', ?, ?)",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.setBytes(1, EconomyStore.bytes(owner));
            ps.setTimestamp(2, new Timestamp(now));
            ps.setBytes(3, item);
            ps.setString(4, source.length() > 48 ? source.substring(0, 48) : source);
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                return rs.next() ? rs.getLong(1) : -1;
            }
        }
    }

    /** Lo pendiente de un jugador, más viejo primero. */
    static List<Mail> unclaimed(Connection c, UUID owner) throws SQLException {
        List<Mail> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT id, kind, payload, amount, source, created_at FROM mailbox "
                + "WHERE uuid = ? AND claimed_at IS NULL ORDER BY id")) {
            ps.setBytes(1, EconomyStore.bytes(owner));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new Mail(rs.getLong(1), rs.getString(2), rs.getBytes(3), rs.getLong(4), rs.getString(5),
                            rs.getTimestamp(6).getTime()));
                }
            }
        }
        return out;
    }

    /** Marca como recogido; true solo la primera vez (dos clics rápidos no duplican). */
    static boolean claim(Connection c, long id, UUID owner, long now) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE mailbox SET claimed_at = ? WHERE id = ? AND uuid = ? AND claimed_at IS NULL")) {
            ps.setTimestamp(1, new Timestamp(now));
            ps.setLong(2, id);
            ps.setBytes(3, EconomyStore.bytes(owner));
            return ps.executeUpdate() == 1;
        }
    }

    static byte[] sha256(byte[] b) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(b);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
