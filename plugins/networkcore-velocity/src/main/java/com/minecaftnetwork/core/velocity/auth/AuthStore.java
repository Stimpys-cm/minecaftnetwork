package com.minecaftnetwork.core.velocity.auth;

import com.minecaftnetwork.core.velocity.db.Database;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.sql.Statement;
import java.sql.Types;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Cuentas de la network en MariaDB (tabla mcn_auth). */
public final class AuthStore {

    /** Una cuenta. Se modifica solo en memoria del proxy y se guarda con los métodos de abajo. */
    public static final class Account {
        public volatile String name;
        public volatile UUID uuid;
        public volatile String password;
        public volatile boolean premium;
        public volatile UUID premiumUuid;
        public volatile boolean premiumPending;
        public volatile String regIp;
        public volatile String lastIp;
        public volatile long created;
        public volatile long lastLogin;

        public String key() {
            return AuthRules.key(name);
        }
    }

    private final Database db;

    public AuthStore(Database db) {
        this.db = db;
    }

    public CompletableFuture<Void> createTables() {
        return db.run(c -> {
            try (Statement st = c.createStatement()) {
                st.executeUpdate("""
                        CREATE TABLE IF NOT EXISTS mcn_auth (
                          name_lower VARCHAR(16) NOT NULL PRIMARY KEY,
                          name VARCHAR(16) NOT NULL,
                          uuid CHAR(36) NOT NULL,
                          password VARCHAR(255) NULL,
                          premium BOOLEAN NOT NULL DEFAULT FALSE,
                          premium_uuid CHAR(36) NULL,
                          premium_pending BOOLEAN NOT NULL DEFAULT FALSE,
                          reg_ip VARCHAR(45) NULL,
                          last_ip VARCHAR(45) NULL,
                          created BIGINT NOT NULL,
                          last_login BIGINT NOT NULL DEFAULT 0,
                          UNIQUE KEY uq_uuid (uuid),
                          INDEX idx_premium_uuid (premium_uuid),
                          INDEX idx_reg_ip (reg_ip)
                        ) CHARACTER SET utf8mb4""");
            }
            return null;
        });
    }

    public CompletableFuture<Account> find(String key) {
        return db.run(c -> one(c, "SELECT * FROM mcn_auth WHERE name_lower = ?", key));
    }

    public CompletableFuture<Account> findByPremiumUuid(UUID premiumUuid) {
        return db.run(c -> one(c, "SELECT * FROM mcn_auth WHERE premium_uuid = ? LIMIT 1", premiumUuid.toString()));
    }

    public CompletableFuture<Account> findByUuid(UUID uuid) {
        return db.run(c -> one(c, "SELECT * FROM mcn_auth WHERE uuid = ? LIMIT 1", uuid.toString()));
    }

    /**
     * UUID de cuenta original con el que ya jugó alguien con este nombre antes de que existieran las cuentas
     * (la network era solo premium). Se busca en los jugadores de NetworkCore y en LuckPerms.
     */
    public CompletableFuture<UUID> knownPremiumUuid(String key) {
        return db.run(c -> {
            UUID found = firstMojangUuid(c, "SELECT uuid FROM mcn_players WHERE LOWER(name) = ? ORDER BY last_seen DESC", key);
            if (found == null) {
                found = firstMojangUuid(c, "SELECT uuid FROM luckperms_players WHERE LOWER(username) = ?", key);
            }
            return found;
        });
    }

    private static UUID firstMojangUuid(Connection c, String sql, String key) {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, key);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    try {
                        UUID u = UUID.fromString(rs.getString(1));
                        if (AuthRules.isMojangUuid(u)) {
                            return u;
                        }
                    } catch (IllegalArgumentException ignored) {
                        // fila rara: se salta
                    }
                }
            }
        } catch (SQLException e) {
            // La tabla puede no existir todavía (instalación nueva): no es un error.
        }
        return null;
    }

    /** false si el nombre o el UUID ya tienen cuenta. */
    public CompletableFuture<Boolean> insert(Account a) {
        return db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement("""
                    INSERT INTO mcn_auth (name_lower, name, uuid, password, premium, premium_uuid, premium_pending,
                      reg_ip, last_ip, created, last_login) VALUES (?,?,?,?,?,?,?,?,?,?,?)""")) {
                ps.setString(1, a.key());
                ps.setString(2, a.name);
                ps.setString(3, a.uuid.toString());
                ps.setString(4, a.password);
                ps.setBoolean(5, a.premium);
                setUuid(ps, 6, a.premiumUuid);
                ps.setBoolean(7, a.premiumPending);
                ps.setString(8, a.regIp);
                ps.setString(9, a.lastIp);
                ps.setLong(10, a.created);
                ps.setLong(11, a.lastLogin);
                ps.executeUpdate();
                return true;
            } catch (SQLIntegrityConstraintViolationException e) {
                return false;
            }
        });
    }

    public CompletableFuture<Void> setPassword(String key, String hash) {
        return update("UPDATE mcn_auth SET password = ? WHERE name_lower = ?", hash, key);
    }

    public CompletableFuture<Void> setPremium(String key, boolean premium, UUID premiumUuid) {
        return db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE mcn_auth SET premium = ?, premium_uuid = ?, premium_pending = FALSE WHERE name_lower = ?")) {
                ps.setBoolean(1, premium);
                setUuid(ps, 2, premiumUuid);
                ps.setString(3, key);
                ps.executeUpdate();
            }
            return null;
        });
    }

    public CompletableFuture<Void> setPending(String key, boolean pending) {
        return db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE mcn_auth SET premium_pending = ? WHERE name_lower = ?")) {
                ps.setBoolean(1, pending);
                ps.setString(2, key);
                ps.executeUpdate();
            }
            return null;
        });
    }

    /** Cuenta premium que cambió de nombre en Mojang: se mueve al nombre nuevo (mismo UUID, mismos datos). */
    public CompletableFuture<Void> rename(String oldKey, String newName) {
        return update("UPDATE mcn_auth SET name_lower = ?, name = ? WHERE name_lower = ?",
                AuthRules.key(newName), newName, oldKey);
    }

    public CompletableFuture<Void> touch(String key, String name, String ip, long time) {
        return update("UPDATE mcn_auth SET name = ?, last_ip = ?, last_login = ? WHERE name_lower = ?",
                name, ip, Long.toString(time), key);
    }

    public CompletableFuture<Boolean> delete(String key) {
        return db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM mcn_auth WHERE name_lower = ?")) {
                ps.setString(1, key);
                return ps.executeUpdate() > 0;
            }
        });
    }

    public CompletableFuture<Integer> countByRegIp(String ip) {
        return db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM mcn_auth WHERE reg_ip = ?")) {
                ps.setString(1, ip);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getInt(1) : 0;
                }
            }
        });
    }

    // ------------------------------------------------------------------ ayuda

    private CompletableFuture<Void> update(String sql, String... params) {
        return db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                for (int i = 0; i < params.length; i++) {
                    ps.setString(i + 1, params[i]);
                }
                ps.executeUpdate();
            }
            return null;
        });
    }

    private static void setUuid(PreparedStatement ps, int index, UUID uuid) throws SQLException {
        if (uuid == null) {
            ps.setNull(index, Types.CHAR);
        } else {
            ps.setString(index, uuid.toString());
        }
    }

    private static Account one(Connection c, String sql, String param) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, param);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                Account a = new Account();
                a.name = rs.getString("name");
                a.uuid = UUID.fromString(rs.getString("uuid"));
                a.password = rs.getString("password");
                a.premium = rs.getBoolean("premium");
                String pu = rs.getString("premium_uuid");
                a.premiumUuid = pu == null ? null : UUID.fromString(pu);
                a.premiumPending = rs.getBoolean("premium_pending");
                a.regIp = rs.getString("reg_ip");
                a.lastIp = rs.getString("last_ip");
                a.created = rs.getLong("created");
                a.lastLogin = rs.getLong("last_login");
                return a;
            }
        }
    }
}
