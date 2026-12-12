package com.minecaftnetwork.survival;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** T6.2: cosméticos de cada jugador (cosmetics_owned de V1). Sin Bukkit. */
final class CosmeticStore {

    private CosmeticStore() {}

    /** Da un cosmético (una vez). source: TIENDA, PASE, LOGRO, EVENTO o JUEGO. true si era nuevo. */
    static boolean grant(Connection c, UUID who, String cosmetic, String source, long now) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT IGNORE INTO cosmetics_owned (uuid, cosmetic, source, obtained_at, equipped) VALUES (?, ?, ?, ?, 0)")) {
            ps.setBytes(1, EconomyStore.bytes(who));
            ps.setString(2, cosmetic);
            ps.setString(3, source);
            ps.setTimestamp(4, new Timestamp(now));
            return ps.executeUpdate() == 1;
        }
    }

    /** id → equipado, en el orden en que se obtuvieron. */
    static Map<String, Boolean> owned(Connection c, UUID who) throws SQLException {
        Map<String, Boolean> out = new LinkedHashMap<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT cosmetic, equipped FROM cosmetics_owned WHERE uuid = ? ORDER BY obtained_at")) {
            ps.setBytes(1, EconomyStore.bytes(who));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.put(rs.getString(1), rs.getBoolean(2));
                }
            }
        }
        return out;
    }

    /**
     * Equipa uno (o ninguno si {@code cosmetic} es null) dentro de su grupo: los demás de {@code group} se quitan. false
     * si no lo tiene.
     */
    static boolean equip(Connection c, UUID who, String cosmetic, Collection<String> group) throws SQLException {
        if (!group.isEmpty()) {
            String in = String.join(",", group.stream().map(x -> "?").toList());
            try (PreparedStatement ps = c.prepareStatement("UPDATE cosmetics_owned SET equipped = 0 WHERE uuid = ? AND cosmetic IN (" + in + ")")) {
                ps.setBytes(1, EconomyStore.bytes(who));
                int i = 2;
                for (String g : group) {
                    ps.setString(i++, g);
                }
                ps.executeUpdate();
            }
        }
        if (cosmetic == null) {
            return true;
        }
        try (PreparedStatement ps = c.prepareStatement("UPDATE cosmetics_owned SET equipped = 1 WHERE uuid = ? AND cosmetic = ?")) {
            ps.setBytes(1, EconomyStore.bytes(who));
            ps.setString(2, cosmetic);
            return ps.executeUpdate() == 1;
        }
    }
}
