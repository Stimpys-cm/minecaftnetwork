package com.minecaftnetwork.survival;

import java.nio.ByteBuffer;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Tablas {@code balances} y {@code economy_ledger} (V1). Sin Bukkit: cada método recibe la conexión y corre en
 * el hilo de {@link AsyncDb}. Las restas usan {@code UPDATE ... WHERE wallet >= ?} y se comprueba que cambie
 * exactamente una fila; las dos patas de una transferencia se aplican juntas o ninguna (savepoint).
 */
final class EconomyStore {

    /** Todas las carteras (se cargan al encender: así Vault responde sin tocar la base de datos). */
    Map<UUID, Long> loadAll(Connection c) throws SQLException {
        Map<UUID, Long> all = new HashMap<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT uuid, wallet FROM balances");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                all.put(uuid(rs.getBytes(1)), rs.getLong(2));
            }
        }
        return all;
    }

    /**
     * Escribe un lote de movimientos en una transacción (la abre y la cierra quien llama, con
     * {@link AsyncDb#transaction}). @return los movimientos que la base de datos rechazó (no quedan en el ledger)
     */
    List<Accounts.Entry> flush(Connection c, List<Accounts.Entry> entries) throws SQLException {
        List<Accounts.Entry> failed = new ArrayList<>();
        List<Accounts.Entry> applied = new ArrayList<>();
        try (PreparedStatement add = c.prepareStatement(
                     "INSERT INTO balances (uuid, wallet) VALUES (?, ?) ON DUPLICATE KEY UPDATE wallet = wallet + VALUES(wallet), version = version + 1");
             PreparedStatement sub = c.prepareStatement(
                     "UPDATE balances SET wallet = wallet - ?, version = version + 1 WHERE uuid = ? AND wallet >= ?")) {
            for (List<Accounts.Entry> group : groups(entries)) {
                Savepoint sp = c.setSavepoint();
                boolean ok = true;
                for (Accounts.Entry e : group) {
                    int rows;
                    if (e.amount() >= 0) {
                        add.setBytes(1, bytes(e.uuid()));
                        add.setLong(2, e.amount());
                        rows = add.executeUpdate();   // 1 = fila nueva, 2 = actualizada
                    } else {
                        sub.setLong(1, -e.amount());
                        sub.setBytes(2, bytes(e.uuid()));
                        sub.setLong(3, -e.amount());
                        rows = sub.executeUpdate() == 1 ? 1 : 0;
                    }
                    if (rows == 0) {
                        ok = false;
                        break;
                    }
                }
                if (ok) {
                    c.releaseSavepoint(sp);
                    applied.addAll(group);
                } else {
                    c.rollback(sp);
                    failed.addAll(group);
                }
            }
        }
        insertLedger(c, applied);
        return failed;
    }

    /**
     * Copia saldos de otra economía (EssentialsX) solo para cuentas que todavía no existen aquí.
     * @return cuántas cuentas se crearon
     */
    int importWallets(Connection c, Map<UUID, Long> wallets, String reason) throws SQLException {
        List<Accounts.Entry> created = new ArrayList<>();
        long now = System.currentTimeMillis();
        try (PreparedStatement ps = c.prepareStatement("INSERT IGNORE INTO balances (uuid, wallet) VALUES (?, ?)")) {
            for (Map.Entry<UUID, Long> w : wallets.entrySet()) {
                long cents = Math.max(0, w.getValue());
                ps.setBytes(1, bytes(w.getKey()));
                ps.setLong(2, cents);
                if (ps.executeUpdate() == 1 && cents > 0) {
                    created.add(new Accounts.Entry(w.getKey(), cents, cents, Accounts.Flow.GRIFO, reason, null, null, now, true));
                }
            }
        }
        insertLedger(c, created);
        return created.size();
    }

    private void insertLedger(Connection c, List<Accounts.Entry> entries) throws SQLException {
        if (entries.isEmpty()) {
            return;
        }
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO economy_ledger "
                + "(ts, uuid, entity_type, account, amount, balance_after, flow, reason, ref_id, tx_group) "
                + "VALUES (?, ?, 'PLAYER', 'WALLET', ?, ?, ?, ?, ?, ?)")) {
            for (Accounts.Entry e : entries) {
                ps.setTimestamp(1, new Timestamp(e.timeMillis()));
                ps.setBytes(2, bytes(e.uuid()));
                ps.setLong(3, e.amount());
                ps.setLong(4, e.balanceAfter());
                ps.setString(5, e.flow().name());
                ps.setString(6, cut(e.reason(), 48));
                if (e.ref() == null) {
                    ps.setNull(7, Types.VARCHAR);
                } else {
                    ps.setString(7, cut(e.ref(), 64));
                }
                if (e.txGroup() == null) {
                    ps.setNull(8, Types.BINARY);
                } else {
                    ps.setBytes(8, bytes(e.txGroup()));
                }
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    /** Agrupa por txGroup conservando el orden; un movimiento sin grupo va solo. */
    static List<List<Accounts.Entry>> groups(List<Accounts.Entry> entries) {
        Map<Object, List<Accounts.Entry>> map = new LinkedHashMap<>();
        for (Accounts.Entry e : entries) {
            Object key = e.txGroup() != null ? e.txGroup() : new Object();
            map.computeIfAbsent(key, k -> new ArrayList<>()).add(e);
        }
        return new ArrayList<>(map.values());
    }

    private static String cut(String s, int max) {
        String v = s == null ? "" : s;
        return v.length() <= max ? v : v.substring(0, max);
    }

    static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }

    static UUID uuid(byte[] b) {
        ByteBuffer bb = ByteBuffer.wrap(b);
        return new UUID(bb.getLong(), bb.getLong());
    }
}
