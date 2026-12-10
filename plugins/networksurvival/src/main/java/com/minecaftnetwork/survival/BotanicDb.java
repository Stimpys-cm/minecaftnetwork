package com.minecaftnetwork.survival;

import com.google.gson.Gson;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.logging.Level;

/**
 * Botanic Core: conexión a MariaDB (la misma base de datos que LuckPerms y NetworkCore).
 *
 * <p>Una sola conexión en un hilo propio: las escrituras salen en orden y nunca bloquean el hilo de Minecraft.
 * Solo al encender (cargar datos) y al apagar (último guardado) se espera a la base de datos, con límite de tiempo.
 *
 * <p>Credenciales en plugins/NetworkSurvival/database.json (lo escribe scripts/setup.ps1). Si no existe o MariaDB no
 * responde al encender, el Survival sigue funcionando solo con los archivos YAML, como antes.
 */
final class BotanicDb {

    static final class Settings {
        String host = "127.0.0.1";
        int port = 3306;
        String database = "minecaft_network";
        String user = "mcn";
        String password = "";
    }

    @FunctionalInterface
    interface SqlWork<T> {
        T run(Connection connection) throws SQLException;
    }

    private final NetworkSurvival plugin;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Botanic-DB");
        t.setDaemon(true);
        return t;
    });
    private Settings settings;
    private Connection connection;
    private volatile boolean available;

    BotanicDb(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    /** true si hay base de datos. Cuando es false, los módulos guardan solo en YAML. */
    boolean available() {
        return available;
    }

    /** Lee database.json, crea las tablas y comprueba la conexión. Se llama una vez al encender. */
    void start() {
        File file = new File(plugin.getDataFolder(), "database.json");
        if (!file.exists()) {
            plugin.getLogger().warning("No existe " + file + " (lo crea scripts\\setup.bat). Los datos se guardan solo en YAML.");
            return;
        }
        try {
            settings = new Gson().fromJson(Files.readString(file.toPath(), StandardCharsets.UTF_8), Settings.class);
        } catch (IOException | RuntimeException e) {
            plugin.getLogger().severe("No se pudo leer database.json: " + e.getMessage() + ". Los datos se guardan solo en YAML.");
            return;
        }
        if (settings == null) {
            return;
        }
        try {
            runSync(this::createTables, 15);
            available = true;
            plugin.getLogger().info("MariaDB conectada (" + settings.host + ":" + settings.port + "/" + settings.database + ").");
        } catch (Exception e) {
            plugin.getLogger().log(Level.SEVERE, "MariaDB no responde; los datos se guardan solo en YAML hasta reiniciar.", e);
        }
    }

    /** Trabajo en el hilo de la base de datos. */
    <T> CompletableFuture<T> run(SqlWork<T> work) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return work.run(connection());
            } catch (SQLException e) {
                closeQuietly();
                throw new CompletionException(e);
            }
        }, executor);
    }

    /** Igual que {@link #run}, pero espera el resultado. Solo para encender y apagar. */
    <T> T runSync(SqlWork<T> work, int seconds) throws SQLException {
        try {
            return run(work).get(seconds, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SQLException("interrumpido", e);
        } catch (ExecutionException e) {
            Throwable c = e.getCause() instanceof CompletionException ce && ce.getCause() != null ? ce.getCause() : e.getCause();
            throw c instanceof SQLException s ? s : new SQLException(c);
        } catch (TimeoutException e) {
            throw new SQLException("MariaDB tardó más de " + seconds + " s", e);
        }
    }

    /** Escritura en segundo plano; si falla se avisa en la consola (el YAML sigue teniendo los datos). */
    void write(String what, SqlWork<?> work) {
        if (!available) {
            return;
        }
        run(work).exceptionally(e -> {
            plugin.getLogger().warning("No se pudo guardar " + what + " en MariaDB (queda en YAML): " + e.getMessage());
            return null;
        });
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
                + "?useUnicode=true&characterEncoding=utf8&connectTimeout=5000&socketTimeout=30000";
        connection = new org.mariadb.jdbc.Driver().connect(url, props);
        if (connection == null) {
            throw new SQLException("El driver de MariaDB no aceptó la URL");
        }
        return connection;
    }

    private Void createTables(Connection c) throws SQLException {
        try (Statement st = c.createStatement()) {
            st.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS botanic_meta (
                      k VARCHAR(64) NOT NULL PRIMARY KEY,
                      v VARCHAR(255) NOT NULL
                    ) CHARACTER SET utf8mb4""");
            st.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS botanic_players (
                      uuid CHAR(36) NOT NULL PRIMARY KEY,
                      name VARCHAR(32) NOT NULL,
                      daily_day BIGINT NOT NULL,
                      streak INT NOT NULL,
                      best_streak INT NOT NULL,
                      mission_day BIGINT NOT NULL,
                      missions VARCHAR(1024) NOT NULL,
                      progress VARCHAR(1024) NOT NULL,
                      done VARCHAR(255) NOT NULL,
                      bonus_paid BOOLEAN NOT NULL,
                      missions_done INT NOT NULL,
                      ores INT NOT NULL,
                      kills INT NOT NULL,
                      crates_opened INT NOT NULL,
                      INDEX idx_name (name)
                    ) CHARACTER SET utf8mb4""");
            st.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS botanic_player_keys (
                      uuid CHAR(36) NOT NULL,
                      crate VARCHAR(64) NOT NULL,
                      amount INT NOT NULL,
                      PRIMARY KEY (uuid, crate)
                    ) CHARACTER SET utf8mb4""");
            st.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS botanic_player_skills (
                      uuid CHAR(36) NOT NULL,
                      skill VARCHAR(32) NOT NULL,
                      xp INT NOT NULL,
                      PRIMARY KEY (uuid, skill)
                    ) CHARACTER SET utf8mb4""");
            st.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS botanic_player_achievements (
                      uuid CHAR(36) NOT NULL,
                      achievement VARCHAR(64) NOT NULL,
                      PRIMARY KEY (uuid, achievement)
                    ) CHARACTER SET utf8mb4""");
            st.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS botanic_player_profile (
                      uuid CHAR(36) NOT NULL PRIMARY KEY,
                      profession VARCHAR(32) NOT NULL,
                      profession_changed BIGINT NOT NULL,
                      season VARCHAR(64) NOT NULL,
                      season_points INT NOT NULL
                    ) CHARACTER SET utf8mb4""");
            st.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS botanic_auctions (
                      id CHAR(36) NOT NULL PRIMARY KEY,
                      seller CHAR(36) NOT NULL,
                      seller_name VARCHAR(32) NOT NULL,
                      item MEDIUMBLOB NOT NULL,
                      price DOUBLE NOT NULL,
                      expires BIGINT NOT NULL,
                      INDEX idx_seller (seller)
                    ) CHARACTER SET utf8mb4""");
            st.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS botanic_auction_claims (
                      id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                      owner CHAR(36) NOT NULL,
                      item MEDIUMBLOB NOT NULL,
                      INDEX idx_owner (owner)
                    ) CHARACTER SET utf8mb4""");
        }
        return null;
    }

    /** Hora (ms) del último guardado de un módulo, o -1 si nunca se guardó en MariaDB. */
    static long savedAt(Connection c, String key) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT v FROM botanic_meta WHERE k = ?")) {
            ps.setString(1, key);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Long.parseLong(rs.getString(1)) : -1;
            }
        }
    }

    static void setSavedAt(Connection c, String key, long at) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO botanic_meta (k, v) VALUES (?, ?) ON DUPLICATE KEY UPDATE v = VALUES(v)")) {
            ps.setString(1, key);
            ps.setString(2, Long.toString(at));
            ps.executeUpdate();
        }
    }

    /** Ejecuta {@code work} en una transacción: o se guarda todo o nada. */
    static <T> T transaction(Connection c, SqlWork<T> work) throws SQLException {
        boolean auto = c.getAutoCommit();
        c.setAutoCommit(false);
        try {
            T out = work.run(c);
            c.commit();
            return out;
        } catch (SQLException | RuntimeException e) {
            try {
                c.rollback();
            } catch (SQLException ignored) {
                // la conexión se cierra y se abre otra en el próximo uso
            }
            throw e;
        } finally {
            try {
                c.setAutoCommit(auto);
            } catch (SQLException ignored) {
                // nada
            }
        }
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

    /** Al apagar: espera a que terminen las escrituras pendientes (máximo 15 s) y cierra. */
    void shutdown() {
        executor.submit(this::closeQuietly);
        executor.shutdown();
        try {
            if (!executor.awaitTermination(15, TimeUnit.SECONDS)) {
                plugin.getLogger().warning("MariaDB no terminó de guardar a tiempo; los YAML tienen la copia completa.");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
