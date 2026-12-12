package com.minecaftnetwork.survival;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLTransactionRollbackException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * SQL de la Piedra de Fundación (T3.2): contrato de fundación (escrow del clan en {@code foundation_escrow}), tokens de
 * un solo uso ({@code foundation_tokens}) y la fundación de la ciudad. Sin Bukkit: se prueba contra MariaDB.
 * Dinero en centavos. Los ids de clan son los de {@code botanic_clans} (el sistema de clanes que ya existe).
 */
final class FoundationStore {

    record Contribution(UUID uuid, long money, int stars, int piedra, int bosque, long openedAt) {}

    record Totals(long money, int stars, int piedra, int bosque, long openedAt, int people) {
        static final Totals EMPTY = new Totals(0, 0, 0, 0, 0, 0);
    }

    /** Lo que cuesta la piedra (centavos y esencias). */
    record Cost(long money, int stars, int piedra, int bosque) {}

    /** Resultado de fundar: id de la ciudad (> 0) o un motivo. */
    static final int TOKEN_USED = -1;
    static final int NAME_TAKEN = -2;
    static final int CLAN_HAS_CITY = -3;
    static final int ALREADY_MEMBER = -4;

    private FoundationStore() {}

    static void contribute(Connection c, int clan, UUID who, long money, int stars, int piedra, int bosque, long now) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO foundation_escrow (clan_id, uuid, money, stars, piedra, bosque, opened_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?) ON DUPLICATE KEY UPDATE money = money + VALUES(money), stars = stars + VALUES(stars), "
                + "piedra = piedra + VALUES(piedra), bosque = bosque + VALUES(bosque)")) {
            ps.setInt(1, clan);
            ps.setBytes(2, EconomyStore.bytes(who));
            ps.setLong(3, Math.max(0, money));
            ps.setInt(4, Math.max(0, stars));
            ps.setInt(5, Math.max(0, piedra));
            ps.setInt(6, Math.max(0, bosque));
            ps.setTimestamp(7, new Timestamp(now));
            ps.executeUpdate();
        }
    }

    static List<Contribution> rows(Connection c, int clan, boolean lock) throws SQLException {
        List<Contribution> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT uuid, money, stars, piedra, bosque, opened_at FROM foundation_escrow "
                + "WHERE clan_id = ? ORDER BY opened_at" + (lock ? " FOR UPDATE" : ""))) {
            ps.setInt(1, clan);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new Contribution(EconomyStore.uuid(rs.getBytes(1)), rs.getLong(2), rs.getInt(3), rs.getInt(4), rs.getInt(5),
                            rs.getTimestamp(6).getTime()));
                }
            }
        }
        return out;
    }

    static Totals sum(Collection<Contribution> rows) {
        if (rows.isEmpty()) {
            return Totals.EMPTY;
        }
        long m = 0;
        int s = 0;
        int p = 0;
        int b = 0;
        long first = Long.MAX_VALUE;
        for (Contribution r : rows) {
            m += r.money();
            s += r.stars();
            p += r.piedra();
            b += r.bosque();
            first = Math.min(first, r.openedAt());
        }
        return new Totals(m, s, p, b, first, rows.size());
    }

    static boolean covered(Totals t, Cost cost) {
        return FoundationRules.covered(t.money(), cost.money(), t.stars(), cost.stars(), t.piedra(), cost.piedra(), t.bosque(), cost.bosque());
    }

    /**
     * Compra la piedra con lo del contrato: si alcanza, borra el contrato (el pago se destruye: es un sumidero; lo que
     * sobre se devuelve aparte) y emite el token. Devuelve las aportaciones consumidas, o null si no alcanza.
     */
    static List<Contribution> buy(Connection c, int clan, UUID token, UUID buyer, Cost cost, long now) throws SQLException {
        List<Contribution> rows = rows(c, clan, true);
        if (!covered(sum(rows), cost)) {
            return null;
        }
        try (PreparedStatement ps = c.prepareStatement("DELETE FROM foundation_escrow WHERE clan_id = ?")) {
            ps.setInt(1, clan);
            ps.executeUpdate();
        }
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO foundation_tokens (token, buyer, clan_id, bought_at, status) VALUES (?, ?, ?, ?, 'ISSUED')")) {
            ps.setBytes(1, EconomyStore.bytes(token));
            ps.setBytes(2, EconomyStore.bytes(buyer));
            ps.setInt(3, clan);
            ps.setTimestamp(4, new Timestamp(now));
            ps.executeUpdate();
        }
        return rows;
    }

    /** Quita todo el contrato del clan y devuelve las filas para reembolsarlas (cancelar o vencido). */
    static List<Contribution> takeAll(Connection c, int clan) throws SQLException {
        List<Contribution> rows = rows(c, clan, true);
        try (PreparedStatement ps = c.prepareStatement("DELETE FROM foundation_escrow WHERE clan_id = ?")) {
            ps.setInt(1, clan);
            ps.executeUpdate();
        }
        return rows;
    }

    /** Clanes cuyo contrato empezó antes de cutoff (vencidos). */
    static List<Integer> expired(Connection c, long cutoff) throws SQLException {
        List<Integer> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT clan_id FROM foundation_escrow GROUP BY clan_id HAVING MIN(opened_at) < ?")) {
            ps.setTimestamp(1, new Timestamp(cutoff));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(rs.getInt(1));
                }
            }
        }
        return out;
    }

    /** Estado del token ("ISSUED", "PLACED"...) o null si no existe. */
    static String status(Connection c, UUID token) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT status FROM foundation_tokens WHERE token = ?")) {
            ps.setBytes(1, EconomyStore.bytes(token));
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    /** Token sin usar del clan (para reponer una piedra perdida), o null. */
    static UUID issued(Connection c, int clan) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT token FROM foundation_tokens WHERE clan_id = ? AND status = 'ISSUED' ORDER BY bought_at LIMIT 1")) {
            ps.setInt(1, clan);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? EconomyStore.uuid(rs.getBytes(1)) : null;
            }
        }
    }

    /**
     * Funda la ciudad: el token pasa de ISSUED a PLACED (solo gana uno), se crea la ciudad con el alcalde y los
     * miembros del clan que no estén ya en otra ciudad, y queda en la auditoría. Devuelve el id o un motivo negativo.
     */
    static int found(Connection c, UUID token, String name, int clan, UUID mayor, Collection<UUID> members, String world,
                     int x, int y, int z, long now) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM cities WHERE name = ? OR clan_id = ?")) {
            ps.setString(1, name);
            ps.setInt(2, clan);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return byName(c, name) ? NAME_TAKEN : CLAN_HAS_CITY;
                }
            }
        }
        try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM city_members WHERE uuid = ?")) {
            ps.setBytes(1, EconomyStore.bytes(mayor));
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return ALREADY_MEMBER;
                }
            }
        }
        try (PreparedStatement ps = c.prepareStatement("UPDATE foundation_tokens FORCE INDEX (PRIMARY) SET status = 'PLACED' "
                + "WHERE token = ? AND status = 'ISSUED'")) {
            ps.setBytes(1, EconomyStore.bytes(token));
            try {
                if (ps.executeUpdate() != 1) {
                    return TOKEN_USED;
                }
            } catch (SQLTransactionRollbackException e) {
                return TOKEN_USED;   // otro la está colocando a la vez
            }
        }
        int id;
        Timestamp ts = new Timestamp(now);
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO cities (name, clan_id, mayor, world, core_x, core_y, core_z, founded_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, name);
            ps.setInt(2, clan);
            ps.setBytes(3, EconomyStore.bytes(mayor));
            ps.setString(4, world);
            ps.setInt(5, x);
            ps.setInt(6, y);
            ps.setInt(7, z);
            ps.setTimestamp(8, ts);
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                id = rs.getInt(1);
            }
        }
        try (PreparedStatement ps = c.prepareStatement("UPDATE foundation_tokens SET city_id = ? WHERE token = ?")) {
            ps.setInt(1, id);
            ps.setBytes(2, EconomyStore.bytes(token));
            ps.executeUpdate();
        }
        try (PreparedStatement ps = c.prepareStatement("INSERT IGNORE INTO city_members (city_id, uuid, role, joined_at) VALUES (?, ?, ?, ?)")) {
            ps.setInt(1, id);
            ps.setBytes(2, EconomyStore.bytes(mayor));
            ps.setString(3, "ALCALDE");
            ps.setTimestamp(4, ts);
            ps.addBatch();
            for (UUID m : members) {
                if (!m.equals(mayor)) {
                    ps.setInt(1, id);
                    ps.setBytes(2, EconomyStore.bytes(m));
                    ps.setString(3, "CIUDADANO");
                    ps.setTimestamp(4, ts);
                    ps.addBatch();
                }
            }
            ps.executeBatch();
        }
        audit(c, id, mayor, "FUNDAR", null, name + " en " + world + " " + x + " " + y + " " + z, now);
        return id;
    }

    private static boolean byName(Connection c, String name) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM cities WHERE name = ?")) {
            ps.setString(1, name);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    /** Una línea en la auditoría pública de la ciudad. */
    static void audit(Connection c, int city, UUID actor, String action, UUID target, String detail, long now) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO city_audit (city_id, ts, actor, action, target, detail) VALUES (?, ?, ?, ?, ?, ?)")) {
            ps.setInt(1, city);
            ps.setTimestamp(2, new Timestamp(now));
            ps.setBytes(3, EconomyStore.bytes(actor));
            ps.setString(4, action);
            ps.setBytes(5, target == null ? null : EconomyStore.bytes(target));
            ps.setString(6, detail == null ? null : detail.length() > 255 ? detail.substring(0, 255) : detail);
            ps.executeUpdate();
        }
    }
}
