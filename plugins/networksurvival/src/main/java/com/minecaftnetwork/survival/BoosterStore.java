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
 * T6.2/T6.3: cola de boosters (boosters_queue, booster_thanks de V1) y Puntos de Gratitud (V14). Sin Bukkit: corre en
 * el hilo de la base de datos. Empezar boosters va en una transacción con FOR UPDATE, así dos servidores no arrancan
 * el mismo.
 */
final class BoosterStore {

    private BoosterStore() {}

    /** Booster con su comprador y sus gracias. */
    record Booster(BoosterRules.Row row, UUID buyer, int thanks) {}

    static long enqueue(Connection c, String type, UUID buyer, int minutes, long now) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO boosters_queue (booster, buyer, minutes, queued_at) VALUES (?, ?, ?, ?)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, type);
            ps.setBytes(2, EconomyStore.bytes(buyer));
            ps.setInt(3, minutes);
            ps.setTimestamp(4, new Timestamp(now));
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    /** Pendientes, activos y los que empezaron desde {@code since} (para el tope diario). */
    static List<Booster> load(Connection c, long since, boolean lock) throws SQLException {
        List<Booster> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT id, booster, buyer, minutes, queued_at, started_at, ends_at, thanks "
                + "FROM boosters_queue WHERE started_at IS NULL OR started_at >= ? OR ends_at > ? ORDER BY queued_at, id" + (lock ? " FOR UPDATE" : ""))) {
            ps.setTimestamp(1, new Timestamp(since));
            ps.setTimestamp(2, new Timestamp(since));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Timestamp st = rs.getTimestamp(6);
                    Timestamp en = rs.getTimestamp(7);
                    BoosterRules.Row r = new BoosterRules.Row(rs.getLong(1), rs.getString(2), rs.getInt(4), rs.getTimestamp(5).getTime(),
                            st == null ? 0 : st.getTime(), en == null ? 0 : en.getTime());
                    out.add(new Booster(r, EconomyStore.uuid(rs.getBytes(3)), rs.getInt(8)));
                }
            }
        }
        return out;
    }

    /** Arranca los que tocan (cola, uno por tipo, tope de esencia del día). Devuelve los que empezaron. */
    static List<Booster> startDue(Connection c, long now, long dayStart, int concurrent, int maxEssenceMinutes) throws SQLException {
        List<Booster> all = load(c, dayStart, true);
        List<BoosterRules.Row> rows = all.stream().map(Booster::row).toList();
        int used = BoosterRules.startedMinutes(rows, BoosterRules.ESSENCE, dayStart, Long.MAX_VALUE);
        List<Booster> started = new ArrayList<>();
        for (BoosterRules.Row r : BoosterRules.toStart(rows, now, concurrent, maxEssenceMinutes, used)) {
            long ends = now + r.minutes() * 60_000L;
            try (PreparedStatement ps = c.prepareStatement("UPDATE boosters_queue SET started_at = ?, ends_at = ? WHERE id = ? AND started_at IS NULL")) {
                ps.setTimestamp(1, new Timestamp(now));
                ps.setTimestamp(2, new Timestamp(ends));
                ps.setLong(3, r.id());
                if (ps.executeUpdate() == 1) {
                    Booster b = all.stream().filter(x -> x.row().id() == r.id()).findFirst().orElseThrow();
                    started.add(new Booster(new BoosterRules.Row(r.id(), r.type(), r.minutes(), r.queued(), now, ends), b.buyer(), b.thanks()));
                }
            }
        }
        return started;
    }

    /**
     * Gracias a un booster activo: una por jugador y booster, nunca al propio. Si cuenta, el comprador gana
     * {@code points} Puntos de Gratitud en la misma transacción. Devuelve el comprador, o null si no contó.
     */
    static UUID thank(Connection c, long boosterId, UUID who, long now, int points) throws SQLException {
        UUID buyer;
        try (PreparedStatement ps = c.prepareStatement("SELECT buyer FROM boosters_queue WHERE id = ? AND started_at <= ? AND ends_at > ? FOR UPDATE")) {
            ps.setLong(1, boosterId);
            ps.setTimestamp(2, new Timestamp(now));
            ps.setTimestamp(3, new Timestamp(now));
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                buyer = EconomyStore.uuid(rs.getBytes(1));
            }
        }
        if (buyer.equals(who)) {
            return null;
        }
        try (PreparedStatement ps = c.prepareStatement("INSERT IGNORE INTO booster_thanks (booster_id, uuid, ts) VALUES (?, ?, ?)")) {
            ps.setLong(1, boosterId);
            ps.setBytes(2, EconomyStore.bytes(who));
            ps.setTimestamp(3, new Timestamp(now));
            if (ps.executeUpdate() != 1) {
                return null;
            }
        }
        try (PreparedStatement ps = c.prepareStatement("UPDATE boosters_queue SET thanks = thanks + 1 WHERE id = ?")) {
            ps.setLong(1, boosterId);
            ps.executeUpdate();
        }
        if (points > 0) {
            addPoints(c, buyer, points);
        }
        return buyer;
    }

    static void addPoints(Connection c, UUID who, int points) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO gratitude_points (uuid, points, earned) VALUES (?, ?, ?) "
                + "ON DUPLICATE KEY UPDATE points = points + VALUES(points), earned = earned + VALUES(earned)")) {
            ps.setBytes(1, EconomyStore.bytes(who));
            ps.setInt(2, points);
            ps.setInt(3, points);
            ps.executeUpdate();
        }
    }

    static int points(Connection c, UUID who) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT points FROM gratitude_points WHERE uuid = ?")) {
            ps.setBytes(1, EconomyStore.bytes(who));
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    /** Gasta puntos solo si alcanzan (UPDATE condicionado). */
    static boolean spend(Connection c, UUID who, int cost) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE gratitude_points SET points = points - ? WHERE uuid = ? AND points >= ?")) {
            ps.setInt(1, cost);
            ps.setBytes(2, EconomyStore.bytes(who));
            ps.setInt(3, cost);
            return ps.executeUpdate() == 1;
        }
    }
}
