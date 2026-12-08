package com.minecaftnetwork.core.velocity.moderation;

import com.minecaftnetwork.core.velocity.db.Database;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Acceso a datos de sanciones, jugadores vistos e IPs. */
public final class PunishmentStore {

    public record KnownPlayer(UUID uuid, String name, String lastIp, boolean bedrock, long lastSeen) {}

    private final Database db;

    public PunishmentStore(Database db) {
        this.db = db;
    }

    /** Las UUID de Floodgate (Bedrock sin vincular) empiezan con 00000000-0000-0000. */
    public static boolean isBedrockUuid(UUID uuid) {
        return uuid.getMostSignificantBits() == 0L;
    }

    public CompletableFuture<Void> recordLogin(UUID uuid, String name, String ip) {
        long now = System.currentTimeMillis();
        return db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement("""
                    INSERT INTO mcn_players (uuid, name, last_ip, bedrock, first_seen, last_seen) VALUES (?,?,?,?,?,?)
                    ON DUPLICATE KEY UPDATE name = VALUES(name), last_ip = VALUES(last_ip), last_seen = VALUES(last_seen)""")) {
                ps.setString(1, uuid.toString());
                ps.setString(2, name);
                ps.setString(3, ip);
                ps.setBoolean(4, isBedrockUuid(uuid));
                ps.setLong(5, now);
                ps.setLong(6, now);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = c.prepareStatement("""
                    INSERT INTO mcn_player_ips (uuid, ip, last_seen) VALUES (?,?,?)
                    ON DUPLICATE KEY UPDATE last_seen = VALUES(last_seen)""")) {
                ps.setString(1, uuid.toString());
                ps.setString(2, ip);
                ps.setLong(3, now);
                ps.executeUpdate();
            }
            return null;
        });
    }

    public CompletableFuture<Optional<KnownPlayer>> findPlayer(String name) {
        return db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT uuid, name, last_ip, bedrock, last_seen FROM mcn_players WHERE name = ? ORDER BY last_seen DESC LIMIT 1")) {
                ps.setString(1, name);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        return Optional.empty();
                    }
                    return Optional.of(new KnownPlayer(UUID.fromString(rs.getString(1)), rs.getString(2),
                            rs.getString(3), rs.getBoolean(4), rs.getLong(5)));
                }
            }
        });
    }

    /** Otras cuentas que entraron desde alguna IP de este jugador. */
    public CompletableFuture<List<KnownPlayer>> alts(UUID uuid) {
        return db.run(c -> {
            List<KnownPlayer> out = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement("""
                    SELECT DISTINCT p.uuid, p.name, p.last_ip, p.bedrock, p.last_seen
                    FROM mcn_player_ips a JOIN mcn_player_ips b ON a.ip = b.ip AND b.uuid <> a.uuid
                    JOIN mcn_players p ON p.uuid = b.uuid
                    WHERE a.uuid = ? ORDER BY p.last_seen DESC LIMIT 30""")) {
                ps.setString(1, uuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(new KnownPlayer(UUID.fromString(rs.getString(1)), rs.getString(2),
                                rs.getString(3), rs.getBoolean(4), rs.getLong(5)));
                    }
                }
            }
            return out;
        });
    }

    public CompletableFuture<Long> insert(Punishment.Type type, UUID target, String targetName, String ip,
                                          boolean ipBased, String reason, UUID operator, String operatorName,
                                          String server, Long expires, boolean active) {
        return db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement("""
                    INSERT INTO mcn_punishments (type, target_uuid, target_name, target_ip, ip_based, reason,
                      operator_uuid, operator_name, server, created, expires, active)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?,?)""", Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, type.name());
                ps.setString(2, target.toString());
                ps.setString(3, targetName);
                ps.setString(4, ip);
                ps.setBoolean(5, ipBased);
                ps.setString(6, reason.length() > 255 ? reason.substring(0, 255) : reason);
                ps.setString(7, operator == null ? null : operator.toString());
                ps.setString(8, operatorName);
                ps.setString(9, server);
                ps.setLong(10, System.currentTimeMillis());
                if (expires == null) {
                    ps.setNull(11, Types.BIGINT);
                } else {
                    ps.setLong(11, expires);
                }
                ps.setBoolean(12, active);
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    return keys.next() ? keys.getLong(1) : -1L;
                }
            }
        });
    }

    /** Sanción activa de ese tipo por UUID o por IP (si ip no es null). */
    public CompletableFuture<Optional<Punishment>> active(Punishment.Type type, UUID uuid, String ip) {
        long now = System.currentTimeMillis();
        return db.run(c -> {
            String sql = "SELECT * FROM mcn_punishments WHERE type = ? AND active = TRUE AND (expires IS NULL OR expires > ?)"
                    + " AND (target_uuid = ?" + (ip == null ? "" : " OR (ip_based = TRUE AND target_ip = ?)") + ")"
                    + " ORDER BY expires IS NULL DESC, expires DESC LIMIT 1";
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setString(1, type.name());
                ps.setLong(2, now);
                ps.setString(3, uuid.toString());
                if (ip != null) {
                    ps.setString(4, ip);
                }
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(Punishment.from(rs)) : Optional.empty();
                }
            }
        });
    }

    /** Revoca todas las sanciones activas de ese tipo del jugador. Devuelve cuántas. */
    public CompletableFuture<Integer> revoke(Punishment.Type type, UUID uuid, String revokedBy) {
        return db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement("""
                    UPDATE mcn_punishments SET active = FALSE, revoked_by = ?, revoked_at = ?
                    WHERE type = ? AND target_uuid = ? AND active = TRUE""")) {
                ps.setString(1, revokedBy);
                ps.setLong(2, System.currentTimeMillis());
                ps.setString(3, type.name());
                ps.setString(4, uuid.toString());
                return ps.executeUpdate();
            }
        });
    }

    public CompletableFuture<Integer> revokeById(long id, Punishment.Type type, String revokedBy) {
        return db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement("""
                    UPDATE mcn_punishments SET active = FALSE, revoked_by = ?, revoked_at = ?
                    WHERE id = ? AND type = ? AND active = TRUE""")) {
                ps.setString(1, revokedBy);
                ps.setLong(2, System.currentTimeMillis());
                ps.setLong(3, id);
                ps.setString(4, type.name());
                return ps.executeUpdate();
            }
        });
    }

    public CompletableFuture<List<Punishment>> history(UUID uuid, Punishment.Type onlyType, int limit) {
        return db.run(c -> {
            String sql = "SELECT * FROM mcn_punishments WHERE target_uuid = ?"
                    + (onlyType == null ? "" : " AND type = ?") + " ORDER BY created DESC LIMIT ?";
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                int i = 1;
                ps.setString(i++, uuid.toString());
                if (onlyType != null) {
                    ps.setString(i++, onlyType.name());
                }
                ps.setInt(i, limit);
                List<Punishment> out = new ArrayList<>();
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(Punishment.from(rs));
                    }
                }
                return out;
            }
        });
    }

    public CompletableFuture<List<Punishment>> activeList(Punishment.Type type, int limit) {
        long now = System.currentTimeMillis();
        return db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement("""
                    SELECT * FROM mcn_punishments WHERE type = ? AND active = TRUE AND (expires IS NULL OR expires > ?)
                    ORDER BY created DESC LIMIT ?""")) {
                ps.setString(1, type.name());
                ps.setLong(2, now);
                ps.setInt(3, limit);
                List<Punishment> out = new ArrayList<>();
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(Punishment.from(rs));
                    }
                }
                return out;
            }
        });
    }
}
