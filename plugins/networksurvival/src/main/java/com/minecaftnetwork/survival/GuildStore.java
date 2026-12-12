package com.minecaftnetwork.survival;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** T5.2: SQL de los gremios (V11). Fuera del hilo principal, en transacciones de {@link AsyncDb}. */
final class GuildStore {

    private GuildStore() {}

    /** Suma aportes y devuelve los gremios que acaban de cumplir su Encargo (una sola vez). */
    static List<String> add(Connection c, String week, Map<String, Map<UUID, Long>> deltas, Map<String, Long> targets, long now) throws SQLException {
        List<String> done = new ArrayList<>();
        for (Map.Entry<String, Map<UUID, Long>> g : deltas.entrySet()) {
            String guild = g.getKey();
            long target = targets.getOrDefault(guild, 0L);
            if (target <= 0) {
                continue;
            }
            long sum = 0;
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO guild_contrib (week, guild, uuid, amount) VALUES (?, ?, ?, ?) "
                    + "ON DUPLICATE KEY UPDATE amount = amount + VALUES(amount)")) {
                for (Map.Entry<UUID, Long> e : g.getValue().entrySet()) {
                    ps.setString(1, week);
                    ps.setString(2, guild);
                    ps.setBytes(3, EconomyStore.bytes(e.getKey()));
                    ps.setLong(4, e.getValue());
                    ps.addBatch();
                    sum += e.getValue();
                }
                ps.executeBatch();
            }
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO guild_weeks (week, guild, total, target) VALUES (?, ?, ?, ?) "
                    + "ON DUPLICATE KEY UPDATE total = total + VALUES(total)")) {
                ps.setString(1, week);
                ps.setString(2, guild);
                ps.setLong(3, sum);
                ps.setLong(4, target);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = c.prepareStatement("UPDATE guild_weeks SET completed_at = ? WHERE week = ? AND guild = ? AND completed_at IS NULL AND total >= target")) {
                ps.setTimestamp(1, new Timestamp(now));
                ps.setString(2, week);
                ps.setString(3, guild);
                if (ps.executeUpdate() == 1) {
                    done.add(guild);
                }
            }
        }
        return done;
    }

    /** Estado de la semana: gremio → {total, objetivo, cumplido 0/1}. */
    static Map<String, long[]> week(Connection c, String week) throws SQLException {
        Map<String, long[]> out = new HashMap<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT guild, total, target, completed_at IS NOT NULL FROM guild_weeks WHERE week = ?")) {
            ps.setString(1, week);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.put(rs.getString(1), new long[]{rs.getLong(2), rs.getLong(3), rs.getBoolean(4) ? 1 : 0});
                }
            }
        }
        return out;
    }

    /** Lo que aportó un jugador esta semana a su gremio. */
    static long mine(Connection c, String week, UUID player) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT COALESCE(SUM(amount), 0) FROM guild_contrib WHERE week = ? AND uuid = ?")) {
            ps.setString(1, week);
            ps.setBytes(2, EconomyStore.bytes(player));
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    /** Premios pendientes de un jugador (Encargos cumplidos con aporte ≥ mínimo); los marca como cobrados. */
    static int claim(Connection c, UUID player, long minimum) throws SQLException {
        byte[] id = EconomyStore.bytes(player);
        List<String[]> rows = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT gc.week, gc.guild, gc.amount FROM guild_contrib gc JOIN guild_weeks gw "
                + "ON gw.week = gc.week AND gw.guild = gc.guild WHERE gc.uuid = ? AND gc.rewarded = 0 AND gw.completed_at IS NOT NULL FOR UPDATE")) {
            ps.setBytes(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    if (GuildRules.rewarded(true, rs.getLong(3), minimum)) {
                        rows.add(new String[]{rs.getString(1), rs.getString(2)});
                    }
                }
            }
        }
        int n = 0;
        try (PreparedStatement ps = c.prepareStatement("UPDATE guild_contrib SET rewarded = 1 WHERE week = ? AND guild = ? AND uuid = ? AND rewarded = 0")) {
            for (String[] r : rows) {
                ps.setString(1, r[0]);
                ps.setString(2, r[1]);
                ps.setBytes(3, id);
                n += ps.executeUpdate();
            }
        }
        return n;
    }

    /** Resultado del mes (semanas que empiezan por el prefijo de año) por gremio. weeks: las semanas ISO del mes. */
    static Map<String, GuildRules.Month> month(Connection c, List<String> weeks) throws SQLException {
        Map<String, GuildRules.Month> out = new HashMap<>();
        if (weeks.isEmpty()) {
            return out;
        }
        String in = String.join(",", java.util.Collections.nCopies(weeks.size(), "?"));
        try (PreparedStatement ps = c.prepareStatement("SELECT guild, SUM(completed_at IS NOT NULL), SUM(LEAST(1, total / target)) FROM guild_weeks "
                + "WHERE week IN (" + in + ") GROUP BY guild")) {
            for (int i = 0; i < weeks.size(); i++) {
                ps.setString(i + 1, weeks.get(i));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.put(rs.getString(1), new GuildRules.Month(rs.getInt(2), rs.getDouble(3)));
                }
            }
        }
        return out;
    }

    /** Quien más aportó a un gremio en esas semanas. */
    static UUID topContributor(Connection c, String guild, List<String> weeks) throws SQLException {
        if (weeks.isEmpty()) {
            return null;
        }
        String in = String.join(",", java.util.Collections.nCopies(weeks.size(), "?"));
        try (PreparedStatement ps = c.prepareStatement("SELECT uuid FROM guild_contrib WHERE guild = ? AND week IN (" + in + ") "
                + "GROUP BY uuid ORDER BY SUM(amount) DESC LIMIT 1")) {
            ps.setString(1, guild);
            for (int i = 0; i < weeks.size(); i++) {
                ps.setString(i + 2, weeks.get(i));
            }
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? EconomyStore.uuid(rs.getBytes(1)) : null;
            }
        }
    }

    /** Guarda el gremio ganador de un mes (una sola vez). true = era nuevo. */
    static boolean setMonth(Connection c, String month, String guild, UUID chooser) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT IGNORE INTO guild_month (month, guild, chooser) VALUES (?, ?, ?)")) {
            ps.setString(1, month);
            ps.setString(2, guild);
            ps.setBytes(3, chooser == null ? null : EconomyStore.bytes(chooser));
            return ps.executeUpdate() == 1;
        }
    }

    /** Ganador del mes: {gremio, elector (uuid o null), evento elegido (o null)}; null si no hay. */
    static Object[] month(Connection c, String month) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT guild, chooser, event FROM guild_month WHERE month = ?")) {
            ps.setString(1, month);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                byte[] b = rs.getBytes(2);
                return new Object[]{rs.getString(1), b == null ? null : EconomyStore.uuid(b), rs.getString(3)};
            }
        }
    }

    /** El elector guarda el evento extra (solo él y solo una vez). */
    static boolean choose(Connection c, String month, UUID chooser, String event) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE guild_month SET event = ? WHERE month = ? AND chooser = ? AND event IS NULL")) {
            ps.setString(1, event);
            ps.setString(2, month);
            ps.setBytes(3, EconomyStore.bytes(chooser));
            return ps.executeUpdate() == 1;
        }
    }
}
