package com.minecaftnetwork.core.velocity.db;

import com.google.gson.Gson;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Conexión a MariaDB (misma base de datos que LuckPerms). Una sola conexión en un hilo propio:
 * suficiente para sanciones y datos sociales, y nunca bloquea el hilo del proxy.
 * Credenciales en plugins/networkcore/database.json (lo escribe scripts/setup.ps1).
 */
public final class Database {

    public static final class Settings {
        public String host = "127.0.0.1";
        public int port = 3306;
        public String database = "minecaft_network";
        public String user = "mcn";
        public String password = "";
    }

    @FunctionalInterface
    public interface SqlWork<T> {
        T run(Connection connection) throws SQLException;
    }

    private final Logger logger;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "NetworkCore-DB");
        t.setDaemon(true);
        return t;
    });
    private Settings settings;
    private Connection connection;

    public Database(Logger logger) {
        this.logger = logger;
    }

    /** Lee database.json. Devuelve false si no existe (la moderación queda desactivada). */
    public boolean load(Path dataDir) throws IOException {
        Path file = dataDir.resolve("database.json");
        if (Files.notExists(file)) {
            logger.warn("No existe {}. Ejecuta scripts/setup.bat para crearlo; la moderación queda desactivada.", file);
            return false;
        }
        settings = new Gson().fromJson(Files.readString(file, StandardCharsets.UTF_8), Settings.class);
        return settings != null;
    }

    public <T> CompletableFuture<T> run(SqlWork<T> work) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return work.run(connection());
            } catch (SQLException e) {
                closeQuietly();
                throw new CompletionException(e);
            }
        }, executor);
    }

    private Connection connection() throws SQLException {
        if (connection != null && connection.isValid(2)) {
            return connection;
        }
        closeQuietly();
        Properties props = new Properties();
        props.setProperty("user", settings.user);
        props.setProperty("password", settings.password);
        String url = "jdbc:mariadb://" + settings.host + ":" + settings.port + "/" + settings.database
                + "?useUnicode=true&characterEncoding=utf8&connectTimeout=5000&socketTimeout=15000";
        connection = new org.mariadb.jdbc.Driver().connect(url, props);
        if (connection == null) {
            throw new SQLException("El driver de MariaDB no aceptó la URL " + url);
        }
        return connection;
    }

    public CompletableFuture<Void> createTables() {
        return run(c -> {
            try (Statement st = c.createStatement()) {
                st.executeUpdate("""
                        CREATE TABLE IF NOT EXISTS mcn_players (
                          uuid CHAR(36) NOT NULL PRIMARY KEY,
                          name VARCHAR(32) NOT NULL,
                          last_ip VARCHAR(45) NULL,
                          bedrock BOOLEAN NOT NULL DEFAULT FALSE,
                          first_seen BIGINT NOT NULL,
                          last_seen BIGINT NOT NULL,
                          INDEX idx_name (name)
                        ) CHARACTER SET utf8mb4""");
                st.executeUpdate("""
                        CREATE TABLE IF NOT EXISTS mcn_player_ips (
                          uuid CHAR(36) NOT NULL,
                          ip VARCHAR(45) NOT NULL,
                          last_seen BIGINT NOT NULL,
                          PRIMARY KEY (uuid, ip),
                          INDEX idx_ip (ip)
                        ) CHARACTER SET utf8mb4""");
                st.executeUpdate("""
                        CREATE TABLE IF NOT EXISTS mcn_punishments (
                          id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                          type VARCHAR(8) NOT NULL,
                          target_uuid CHAR(36) NOT NULL,
                          target_name VARCHAR(32) NOT NULL,
                          target_ip VARCHAR(45) NULL,
                          ip_based BOOLEAN NOT NULL DEFAULT FALSE,
                          reason VARCHAR(255) NOT NULL,
                          operator_uuid CHAR(36) NULL,
                          operator_name VARCHAR(32) NOT NULL,
                          server VARCHAR(32) NULL,
                          created BIGINT NOT NULL,
                          expires BIGINT NULL,
                          active BOOLEAN NOT NULL DEFAULT TRUE,
                          revoked_by VARCHAR(32) NULL,
                          revoked_at BIGINT NULL,
                          INDEX idx_target (target_uuid, type, active),
                          INDEX idx_ip (target_ip, type, active)
                        ) CHARACTER SET utf8mb4""");
            }
            return null;
        });
    }

    private void closeQuietly() {
        if (connection != null) {
            try {
                connection.close();
            } catch (SQLException ignored) {
                // nada
            }
            connection = null;
        }
    }

    public void shutdown() {
        executor.submit(this::closeQuietly);
        executor.shutdown();
    }
}
