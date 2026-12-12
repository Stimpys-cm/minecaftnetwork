package com.minecaftnetwork.survival;

import com.google.gson.Gson;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Enumeration;
import java.util.concurrent.CompletableFuture;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;

/**
 * Capa de datos nueva (T0.4): pool HikariCP + migraciones Flyway + {@link AsyncDb}.
 * Convive con {@link BotanicDb}, que sigue igual. Usa las mismas credenciales (database.json) y la misma base de datos.
 * Todo se prepara fuera del main thread; si MariaDB no responde, el Survival sigue como antes y {@link #db()} queda vacío.
 */
final class DataLayer {

    /** Tabla de historial de Flyway, con prefijo para no mezclarse con las de otros plugins. */
    static final String HISTORY_TABLE = "botanic_flyway_history";
    static final String MIGRATIONS = "db/migration/";

    private final NetworkSurvival plugin;
    private volatile HikariDataSource pool;
    private volatile AsyncDb db;
    private final CompletableFuture<Void> ready = new CompletableFuture<>();

    DataLayer(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    /** null mientras arranca o si la base de datos no está disponible. */
    AsyncDb db() {
        return db;
    }

    /** Se completa cuando las migraciones terminaron (o falla si no se pudo). */
    CompletableFuture<Void> ready() {
        return ready;
    }

    void start() {
        File settingsFile = new File(plugin.getDataFolder(), "database.json");
        FileConfiguration cfg = plugin.getConfig();
        int threads = cfg.getInt("rendimiento.hilos_db", 4);
        HikariConfig hikari = poolConfig(cfg.getConfigurationSection("base_datos"));
        File jar = plugin.pluginJar();
        Path cache = plugin.getDataFolder().toPath().resolve("migraciones");
        Thread t = new Thread(() -> {
            try {
                BotanicDb.Settings s = new Gson().fromJson(Files.readString(settingsFile.toPath(), StandardCharsets.UTF_8),
                        BotanicDb.Settings.class);
                if (s == null) {
                    throw new IOException("database.json vacío");
                }
                hikari.setJdbcUrl("jdbc:mariadb://" + s.host + ":" + s.port + "/" + s.database);
                hikari.setUsername(s.user);
                hikari.setPassword(s.password);
                pool = new HikariDataSource(hikari);
                int copied = extractMigrations(jar, cache);
                MigrateResult result = Flyway.configure(DataLayer.class.getClassLoader())
                        .dataSource(pool)
                        .locations("filesystem:" + cache.toAbsolutePath())
                        .table(HISTORY_TABLE)
                        // la base de datos ya tiene tablas (botanic_*, mcn_*, LuckPerms): se marca la versión 0 y se aplica V1
                        .baselineOnMigrate(true)
                        .baselineVersion("0")
                        .load()
                        .migrate();
                db = new AsyncDb(pool, threads, r -> Bukkit.getScheduler().runTask(plugin, r), plugin.getLogger());
                plugin.getLogger().info("Capa de datos lista: " + copied + " migraciones en el jar, " + result.migrationsExecuted
                        + " aplicadas ahora" + (result.targetSchemaVersion == null ? " (ya estaba al día)."
                        : ", esquema en la versión " + result.targetSchemaVersion + "."));
                ready.complete(null);
            } catch (Exception | LinkageError e) {
                plugin.getLogger().log(Level.SEVERE, "La capa de datos nueva (HikariCP + Flyway) no arrancó; el Survival sigue como antes.", e);
                closePool();
                ready.completeExceptionally(e);
            }
        }, "Botanic-DataLayer");
        t.setDaemon(true);
        if (!settingsFile.exists()) {
            plugin.getLogger().warning("Capa de datos nueva: no existe " + settingsFile + "; no se usa.");
            ready.completeExceptionally(new IOException("sin database.json"));
            return;
        }
        t.start();
    }

    void stop() {
        AsyncDb current = db;
        db = null;
        if (current != null) {
            current.shutdown(10);
        }
        closePool();
    }

    private void closePool() {
        HikariDataSource p = pool;
        pool = null;
        if (p != null) {
            p.close();
        }
    }

    /** Valores de base_datos.pool y base_datos.propiedades de config.yml. */
    private static HikariConfig poolConfig(ConfigurationSection c) {
        HikariConfig h = new HikariConfig();
        h.setPoolName("Botanic-Pool");
        h.setDriverClassName(org.mariadb.jdbc.Driver.class.getName());
        ConfigurationSection pool = c == null ? null : c.getConfigurationSection("pool");
        if (pool != null) {
            h.setMaximumPoolSize(pool.getInt("tamano_maximo", 10));
            h.setMinimumIdle(pool.getInt("minimo_inactivo", 4));
            h.setConnectionTimeout(pool.getLong("timeout_conexion_ms", 5000));
            h.setMaxLifetime(pool.getLong("max_lifetime_ms", 1_500_000));
            h.setLeakDetectionThreshold(pool.getLong("leak_detection_ms", 8000));
        }
        ConfigurationSection props = c == null ? null : c.getConfigurationSection("propiedades");
        if (props != null) {
            for (String k : props.getKeys(false)) {
                h.addDataSourceProperty(k, String.valueOf(props.get(k)));
            }
        }
        return h;
    }

    /**
     * Copia db/migration/*.sql del jar a una carpeta para que Flyway los lea con "filesystem:" (leer el classpath
     * del cargador de plugins depende de cómo se armó el jar). Se sobrescriben en cada arranque: el jar manda.
     */
    static int extractMigrations(File jar, Path dir) throws IOException {
        Files.createDirectories(dir);
        int n = 0;
        try (JarFile file = new JarFile(jar)) {
            Enumeration<JarEntry> entries = file.entries();
            while (entries.hasMoreElements()) {
                JarEntry e = entries.nextElement();
                String name = e.getName();
                if (e.isDirectory() || !name.startsWith(MIGRATIONS) || !name.endsWith(".sql")) {
                    continue;
                }
                try (InputStream in = file.getInputStream(e)) {
                    Files.copy(in, dir.resolve(name.substring(MIGRATIONS.length())), StandardCopyOption.REPLACE_EXISTING);
                }
                n++;
            }
        }
        return n;
    }
}
