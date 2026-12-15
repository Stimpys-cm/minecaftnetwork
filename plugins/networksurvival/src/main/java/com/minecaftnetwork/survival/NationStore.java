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
import java.util.UUID;

/** T5.4: SQL de las naciones nuevas sobre las tablas de V1 ({@code nations}, {@code cities.nation_id}, {@code nation_wonders}). */
final class NationStore {

    static final int NAME_TAKEN = -1;
    static final int NO_MONEY = -2;
    static final int IN_NATION = -3;

    private NationStore() {}

    record Nation(int id, String name, int capital, long treasury, double rate) {}

    /** Todo lo que hace falta en memoria: naciones, ciudad → nación y Maravillas (nación → maravilla → requisito → donado). */
    record Snapshot(Map<Integer, Nation> nations, Map<Integer, Integer> cityNation, Map<Integer, Map<String, Map<String, Long>>> wonders,
                    Map<Integer, List<String>> completed) {}

    static Snapshot load(Connection c) throws SQLException {
        Map<Integer, Nation> nations = new HashMap<>();
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT id, name, capital_city, treasury, tribute_rate FROM nations")) {
            while (rs.next()) {
                nations.put(rs.getInt(1), new Nation(rs.getInt(1), rs.getString(2), rs.getInt(3), rs.getLong(4), rs.getDouble(5)));
            }
        }
        Map<Integer, Integer> cityNation = new HashMap<>();
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT id, nation_id FROM cities WHERE nation_id IS NOT NULL AND state <> 'DISUELTA'")) {
            while (rs.next()) {
                cityNation.put(rs.getInt(1), rs.getInt(2));
            }
        }
        Map<Integer, Map<String, Map<String, Long>>> wonders = new HashMap<>();
        Map<Integer, List<String>> completed = new HashMap<>();
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT nation_id, wonder_key, requirement_key, donated, completed_at IS NOT NULL FROM nation_wonders")) {
            while (rs.next()) {
                wonders.computeIfAbsent(rs.getInt(1), k -> new HashMap<>()).computeIfAbsent(rs.getString(2), k -> new HashMap<>())
                        .put(rs.getString(3), rs.getLong(4));
                if (rs.getBoolean(5)) {
                    List<String> l = completed.computeIfAbsent(rs.getInt(1), k -> new ArrayList<>());
                    if (!l.contains(rs.getString(2))) {
                        l.add(rs.getString(2));
                    }
                }
            }
        }
        return new Snapshot(nations, cityNation, wonders, completed);
    }

    /** Funda la nación cobrando de la tesorería de la capital. Devuelve el id o NAME_TAKEN / NO_MONEY / IN_NATION. */
    static int found(Connection c, String name, int capital, UUID founder, long cost, double rate, long now) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT nation_id, treasury FROM cities WHERE id = ? FOR UPDATE")) {
            ps.setInt(1, capital);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return IN_NATION;
                }
                rs.getInt(1);
                if (!rs.wasNull()) {
                    return IN_NATION;
                }
                if (rs.getLong(2) < cost) {
                    return NO_MONEY;
                }
            }
        }
        try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM nations WHERE name = ?")) {
            ps.setString(1, name);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return NAME_TAKEN;
                }
            }
        }
        int id;
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO nations (name, capital_city, tribute_rate, created_at) VALUES (?, ?, ?, ?)",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, name);
            ps.setInt(2, capital);
            ps.setDouble(3, rate);
            ps.setTimestamp(4, new Timestamp(now));
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                id = rs.getInt(1);
            }
        }
        try (PreparedStatement ps = c.prepareStatement("UPDATE cities SET treasury = treasury - ?, nation_id = ? WHERE id = ?")) {
            ps.setLong(1, cost);
            ps.setInt(2, id);
            ps.setInt(3, capital);
            ps.executeUpdate();
        }
        FoundationStore.audit(c, capital, founder, "NACION_FUNDAR", null, name + " · " + cost + " centavos", now);
        return id;
    }

    /** Una ciudad entra (si no está en otra). */
    static boolean join(Connection c, int nation, int city, UUID actor, long now) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE cities SET nation_id = ? WHERE id = ? AND nation_id IS NULL")) {
            ps.setInt(1, nation);
            ps.setInt(2, city);
            if (ps.executeUpdate() != 1) {
                return false;
            }
        }
        FoundationStore.audit(c, city, actor, "NACION_UNIRSE", null, "nación " + nation, now);
        return true;
    }

    /** Una ciudad sale (la capital no puede). */
    static boolean leave(Connection c, int city, UUID actor, long now) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE cities c SET c.nation_id = NULL WHERE c.id = ? AND c.nation_id IS NOT NULL "
                + "AND NOT EXISTS (SELECT 1 FROM nations n WHERE n.capital_city = c.id)")) {
            ps.setInt(1, city);
            if (ps.executeUpdate() != 1) {
                return false;
            }
        }
        FoundationStore.audit(c, city, actor, "NACION_SALIR", null, null, now);
        return true;
    }

    static void setRate(Connection c, int nation, double rate) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE nations SET tribute_rate = ? WHERE id = ?")) {
            ps.setDouble(1, rate);
            ps.setInt(2, nation);
            ps.executeUpdate();
        }
    }

    /**
     * Tributo semanal de una ciudad que pagó su mantenimiento (dentro de la misma transacción). La capital no paga y la
     * nación debe tener el mínimo de ciudades. Devuelve lo cobrado (0 si no tocaba o no alcanzaba).
     */
    static long tribute(Connection c, int city, long upkeep, double destroyedShare, int minCities, double minRate, double maxRate, long now)
            throws SQLException {
        int nation;
        double rate;
        int capital;
        try (PreparedStatement ps = c.prepareStatement("SELECT n.id, n.tribute_rate, n.capital_city, "
                + "(SELECT COUNT(*) FROM cities x WHERE x.nation_id = n.id AND x.state <> 'DISUELTA') "
                + "FROM cities ci JOIN nations n ON n.id = ci.nation_id WHERE ci.id = ?")) {
            ps.setInt(1, city);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return 0;
                }
                nation = rs.getInt(1);
                rate = NationRules.clampRate(rs.getDouble(2), minRate, maxRate);
                capital = rs.getInt(3);
                if (!NationRules.active(rs.getInt(4), minCities)) {
                    return 0;
                }
            }
        }
        if (capital == city) {
            return 0;
        }
        NationRules.Tribute t = NationRules.tribute(upkeep, rate, destroyedShare);
        if (t.total() <= 0) {
            return 0;
        }
        try (PreparedStatement ps = c.prepareStatement("UPDATE cities SET treasury = treasury - ? WHERE id = ? AND treasury >= ?")) {
            ps.setLong(1, t.total());
            ps.setInt(2, city);
            ps.setLong(3, t.total());
            if (ps.executeUpdate() != 1) {
                return 0;
            }
        }
        try (PreparedStatement ps = c.prepareStatement("UPDATE nations SET treasury = treasury + ? WHERE id = ?")) {
            ps.setLong(1, t.kept());
            ps.setInt(2, nation);
            ps.executeUpdate();
        }
        FoundationStore.audit(c, city, new UUID(0, 0), "TRIBUTO", null, t.total() + " centavos (" + t.destroyed() + " destruidos)", now);
        return t.total();
    }

    /** Dona a un requisito de una Maravilla (como mucho lo que falta). Devuelve lo aceptado. */
    static long donate(Connection c, int nation, String wonder, String req, long required, long offered) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT IGNORE INTO nation_wonders (nation_id, wonder_key, requirement_key, required) VALUES (?, ?, ?, ?)")) {
            ps.setInt(1, nation);
            ps.setString(2, wonder);
            ps.setString(3, req);
            ps.setLong(4, required);
            ps.executeUpdate();
        }
        long have;
        try (PreparedStatement ps = c.prepareStatement("SELECT donated FROM nation_wonders WHERE nation_id = ? AND wonder_key = ? AND requirement_key = ? FOR UPDATE")) {
            ps.setInt(1, nation);
            ps.setString(2, wonder);
            ps.setString(3, req);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                have = rs.getLong(1);
            }
        }
        long accepted = ProjectRules.accept(required, have, offered);
        if (accepted > 0) {
            try (PreparedStatement ps = c.prepareStatement("UPDATE nation_wonders SET donated = donated + ? WHERE nation_id = ? AND wonder_key = ? AND requirement_key = ?")) {
                ps.setLong(1, accepted);
                ps.setInt(2, nation);
                ps.setString(3, wonder);
                ps.setString(4, req);
                ps.executeUpdate();
            }
        }
        return accepted;
    }

    /** Si todos los requisitos están cubiertos, la marca como terminada. true = se terminó ahora (una sola vez). */
    static boolean completeIfDone(Connection c, int nation, String wonder, Map<String, Long> required, long now) throws SQLException {
        Map<String, Long> donated = new HashMap<>();
        boolean already = false;
        try (PreparedStatement ps = c.prepareStatement("SELECT requirement_key, donated, completed_at IS NOT NULL FROM nation_wonders WHERE nation_id = ? AND wonder_key = ? FOR UPDATE")) {
            ps.setInt(1, nation);
            ps.setString(2, wonder);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    donated.put(rs.getString(1), rs.getLong(2));
                    already |= rs.getBoolean(3);
                }
            }
        }
        if (already || !NationRules.complete(required, donated)) {
            return false;
        }
        try (PreparedStatement ps = c.prepareStatement("UPDATE nation_wonders SET completed_at = ? WHERE nation_id = ? AND wonder_key = ?")) {
            ps.setTimestamp(1, new Timestamp(now));
            ps.setInt(2, nation);
            ps.setString(3, wonder);
            ps.executeUpdate();
        }
        return true;
    }
}
