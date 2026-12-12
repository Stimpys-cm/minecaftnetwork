package com.minecaftnetwork.survival;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/** T5.7: datos de la semana para la Gaceta y la Gaceta guardada (V13). Fuera del hilo principal. */
final class GazetteStore {

    private GazetteStore() {}

    /** Junta las secciones de la semana. names: uuid → nombre (lo da el llamador). from/to: la semana en milisegundos. */
    static List<GazetteRules.Section> collect(Connection c, String week, long from, long to, Function<UUID, String> names) throws SQLException {
        List<GazetteRules.Section> out = new ArrayList<>();
        // Pesadilla: los 3 mejores
        List<String> nm = new ArrayList<>();
        int i = 1;
        for (NightmareRules.Clear cl : NightmareRules.rank(NightmareStore.clears(c, week), 3)) {
            long s = cl.millis() / 1000;
            nm.add(i++ + ". " + names.apply(cl.player()) + " · Pesadilla " + NightmareRules.roman(cl.level()) + " · " + (s / 60) + ":" + String.format("%02d", s % 60));
        }
        out.add(new GazetteRules.Section("Pesadilla", nm));
        // Ciudad destacada
        List<String> city = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT name, prestige_week, level FROM cities WHERE state <> 'DISUELTA' AND prestige_week > 0 "
                + "ORDER BY prestige_week DESC LIMIT 1")) {
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    city.add(rs.getString(1) + " (nivel " + rs.getInt(3) + ") con " + rs.getInt(2) + " de prestigio.");
                }
            }
        }
        out.add(new GazetteRules.Section("Ciudad destacada", city));
        // KOTH
        List<String> koth = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT winner_uuid FROM koth_events WHERE ended_at >= ? AND ended_at < ? AND winner_uuid IS NOT NULL ORDER BY ended_at")) {
            ps.setTimestamp(1, new Timestamp(from));
            ps.setTimestamp(2, new Timestamp(to));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    koth.add("Capturó: " + names.apply(EconomyStore.uuid(rs.getBytes(1))));
                }
            }
        }
        out.add(new GazetteRules.Section("KOTH", koth));
        // Gremios
        List<String> guilds = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT guild, total, target, completed_at IS NOT NULL FROM guild_weeks WHERE week = ? ORDER BY guild")) {
            ps.setString(1, week);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    guilds.add(rs.getString(1) + ": " + rs.getLong(2) + "/" + rs.getLong(3) + (rs.getBoolean(4) ? " ✔" : ""));
                }
            }
        }
        out.add(new GazetteRules.Section("Encargos de Gremio", guilds));
        // Asedios
        List<String> sieges = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT a.name, d.name, w.name FROM siege_wars s JOIN nations a ON a.id = s.attacker "
                + "JOIN nations d ON d.id = s.defender LEFT JOIN nations w ON w.id = s.winner WHERE s.state = 'TERMINADA' AND s.starts_at >= ? AND s.starts_at < ?")) {
            ps.setTimestamp(1, new Timestamp(from));
            ps.setTimestamp(2, new Timestamp(to));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    sieges.add(rs.getString(1) + " contra " + rs.getString(2) + ": ganó " + rs.getString(3));
                }
            }
        }
        out.add(new GazetteRules.Section("Guerras de Asedio", sieges));
        // Índice Botánico (fotos horarias de la inflación, T1.7)
        long supply = 0;
        double factor = 0;
        try (PreparedStatement ps = c.prepareStatement("SELECT money_supply, faucet_factor FROM economy_snapshots WHERE ts < ? ORDER BY ts DESC LIMIT 1")) {
            ps.setTimestamp(1, new Timestamp(to));
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    supply = rs.getLong(1);
                    factor = rs.getDouble(2);
                }
            }
        }
        long before = 0;
        try (PreparedStatement ps = c.prepareStatement("SELECT money_supply FROM economy_snapshots WHERE ts <= ? ORDER BY ts DESC LIMIT 1")) {
            ps.setTimestamp(1, new Timestamp(from));
            try (ResultSet rs = ps.executeQuery()) {
                before = rs.next() ? rs.getLong(1) : 0;
            }
        }
        out.add(new GazetteRules.Section("Índice Botánico", GazetteRules.index(supply, before, factor)));
        return out;
    }

    static void save(Connection c, String week, List<String> pages, long now) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO gazette (week, pages, published_at) VALUES (?, ?, ?) "
                + "ON DUPLICATE KEY UPDATE pages = VALUES(pages), published_at = VALUES(published_at)")) {
            ps.setString(1, week);
            ps.setString(2, String.join("\f", pages));
            ps.setTimestamp(3, new Timestamp(now));
            ps.executeUpdate();
        }
    }

    /** La última Gaceta: {semana, páginas...} o null. */
    static List<String> latest(Connection c) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT week, pages FROM gazette ORDER BY published_at DESC LIMIT 1");
             ResultSet rs = ps.executeQuery()) {
            if (!rs.next()) {
                return null;
            }
            List<String> out = new ArrayList<>();
            out.add(rs.getString(1));
            out.addAll(Arrays.asList(rs.getString(2).split("\f")));
            return out;
        }
    }
}
