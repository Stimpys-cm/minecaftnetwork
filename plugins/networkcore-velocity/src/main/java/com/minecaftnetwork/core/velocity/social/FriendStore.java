package com.minecaftnetwork.core.velocity.social;

import com.minecaftnetwork.core.velocity.db.Database;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Amistades en MariaDB (tabla mcn_friends, una fila por cada sentido). Los nombres salen de mcn_players. */
public final class FriendStore {

    public record Friend(UUID uuid, String name, long since, long lastSeen) {}

    public record Known(UUID uuid, String name) {}

    private final Database db;

    public FriendStore(Database db) {
        this.db = db;
    }

    public CompletableFuture<Void> createTables() {
        return db.run(c -> {
            try (Statement st = c.createStatement()) {
                st.executeUpdate("""
                        CREATE TABLE IF NOT EXISTS mcn_friends (
                          uuid CHAR(36) NOT NULL,
                          friend CHAR(36) NOT NULL,
                          since BIGINT NOT NULL,
                          PRIMARY KEY (uuid, friend),
                          INDEX idx_friend (friend)
                        ) CHARACTER SET utf8mb4""");
            }
            return null;
        });
    }

    public CompletableFuture<List<Friend>> list(UUID uuid) {
        return db.run(c -> {
            List<Friend> out = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement("""
                    SELECT f.friend, p.name, f.since, p.last_seen FROM mcn_friends f
                    LEFT JOIN mcn_players p ON p.uuid = f.friend WHERE f.uuid = ?""")) {
                ps.setString(1, uuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        String name = rs.getString(2);
                        out.add(new Friend(UUID.fromString(rs.getString(1)), name == null ? "?" : name,
                                rs.getLong(3), rs.getLong(4)));
                    }
                }
            }
            return out;
        });
    }

    public CompletableFuture<Void> add(UUID a, UUID b) {
        return db.run(c -> {
            long now = System.currentTimeMillis();
            try (PreparedStatement ps = c.prepareStatement("INSERT IGNORE INTO mcn_friends (uuid, friend, since) VALUES (?,?,?), (?,?,?)")) {
                ps.setString(1, a.toString());
                ps.setString(2, b.toString());
                ps.setLong(3, now);
                ps.setString(4, b.toString());
                ps.setString(5, a.toString());
                ps.setLong(6, now);
                ps.executeUpdate();
            }
            return null;
        });
    }

    public CompletableFuture<Integer> remove(UUID a, UUID b) {
        return db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "DELETE FROM mcn_friends WHERE (uuid = ? AND friend = ?) OR (uuid = ? AND friend = ?)")) {
                ps.setString(1, a.toString());
                ps.setString(2, b.toString());
                ps.setString(3, b.toString());
                ps.setString(4, a.toString());
                return ps.executeUpdate();
            }
        });
    }

    public CompletableFuture<Optional<Known>> find(String name) {
        return db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT uuid, name FROM mcn_players WHERE name = ? ORDER BY last_seen DESC LIMIT 1")) {
                ps.setString(1, name);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return Optional.of(new Known(UUID.fromString(rs.getString(1)), rs.getString(2)));
                    }
                }
            }
            return Optional.empty();
        });
    }
}
