package com.minecaftnetwork.core.velocity.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

/** Carga config.json y messages por defecto. Crea los archivos la primera vez. */
public final class ConfigManager {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private final Path dataDir;
    private final Logger logger;
    private volatile CoreConfig config = new CoreConfig();

    public ConfigManager(Path dataDir, Logger logger) {
        this.dataDir = dataDir;
        this.logger = logger;
    }

    public CoreConfig get() {
        return config;
    }

    public Path dataDir() {
        return dataDir;
    }

    public void load() throws IOException {
        Files.createDirectories(dataDir);
        Path file = dataDir.resolve("config.json");
        if (Files.notExists(file)) {
            CoreConfig defaults = new CoreConfig();
            defaults.messages = new LinkedHashMap<>(Messages.DEFAULTS);
            Files.writeString(file, GSON.toJson(defaults), StandardCharsets.UTF_8);
            logger.info("Se creó {}", file);
        }
        CoreConfig loaded = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), CoreConfig.class);
        if (loaded == null) {
            loaded = new CoreConfig();
        }
        Map<String, String> merged = new LinkedHashMap<>(Messages.DEFAULTS);
        if (loaded.messages != null) {
            merged.putAll(loaded.messages);
        }
        loaded.messages = merged;
        migrateStyle(loaded, file);
        this.config = loaded;
        syncRanks();
        writeDefaults();
    }

    /**
     * Estilo único y menos ruido al entrar (styleVersion 1; la 3 cambia "Botánica" por "Botanic" en los mensajes). Un config.json que ya existe guarda los textos de fábrica
     * de cuando se creó, así que cambiar los valores por defecto del código no le llega. Una sola vez: si el aviso de
     * bienvenida de 4 líneas sigue siendo la de fábrica, se quita; el aviso de entrada y salida se queda encendido; el prefijo de los avisos pasa al de la
     * marca y salen cada 15 min. Lo que se haya editado a mano no se toca. Antes se guarda config.json.bak-estilo.
     */
    private void migrateStyle(CoreConfig c, Path file) {
        if (c.styleVersion >= 3) {
            return;
        }
        CoreConfig fresh = new CoreConfig();
        boolean oldJoin = c.joinQuit.join != null && c.joinQuit.join.contains("llegó al jardín");
        boolean oldPrefix = c.announcements.prefix != null && c.announcements.prefix.contains("☀");
        boolean oldWelcome = c.joinQuit.welcome != null && c.joinQuit.welcome.size() == 6
                && c.joinQuit.welcome.get(3).contains("donde la infancia");
        try {
            Path backup = dataDir.resolve("config.json.bak-estilo");
            if (Files.notExists(backup)) {
                Files.copy(file, backup);
            }
            if (oldJoin) {
                c.joinQuit.enabled = true;   // a Moises le gusta el "llegó al jardín": se queda (o se vuelve a encender)
            }
            if (oldWelcome) {
                c.joinQuit.welcome = new java.util.ArrayList<>();
            }
            if (oldPrefix) {
                c.announcements.prefix = fresh.announcements.prefix;
                if (c.announcements.intervalSeconds == 300) {
                    c.announcements.intervalSeconds = fresh.announcements.intervalSeconds;
                }
            }
            // styleVersion 3: el prefijo de los mensajes decía "Botánica" (con tilde) en algunos config.json viejos.
            if (c.messages != null) {
                c.messages.replaceAll((k, v) -> v == null ? null : v.replace("Botánica", "Botanic"));
            }
            c.styleVersion = 3;
            Files.writeString(file, GSON.toJson(c), StandardCharsets.UTF_8);
            logger.info("config.json: menos ruido al entrar y prefijo único aplicados (copia en {}).", backup.getFileName());
        } catch (IOException e) {
            logger.warn("No se pudo actualizar el estilo de config.json: {}", e.getMessage());
        }
    }

    /**
     * config.defaults.json: todas las opciones con su valor por defecto, para copiar a config.json las que
     * falten. Nunca se toca config.json.
     */
    private void writeDefaults() {
        try {
            CoreConfig defaults = new CoreConfig();
            defaults.messages = new LinkedHashMap<>(Messages.DEFAULTS);
            Files.writeString(dataDir.resolve("config.defaults.json"), GSON.toJson(defaults), StandardCharsets.UTF_8);
        } catch (IOException e) {
            logger.warn("No se pudo escribir config.defaults.json: {}", e.getMessage());
        }
    }

    /**
     * Mantiene ranks.txt al día con el que trae el plugin sin pisar cambios hechos a mano:
     * - si no existe, se copia;
     * - si es el que puso el plugin la última vez (mismo hash en .ranks.sha256), se reemplaza por el nuevo;
     * - si se editó a mano, no se toca: el nuevo queda en ranks.new.txt y se avisa en la consola;
     * - si es de una instalación anterior sin hash, se guarda una copia ranks.txt.bak-fecha y se reemplaza.
     */
    private void syncRanks() throws IOException {
        byte[] fresh;
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("ranks.txt")) {
            if (in == null) {
                return;
            }
            fresh = in.readAllBytes();
        }
        Path target = dataDir.resolve("ranks.txt");
        Path hashFile = dataDir.resolve(".ranks.sha256");
        Path pending = dataDir.resolve("ranks.new.txt");
        String freshHash = sha256(fresh);
        if (Files.notExists(target)) {
            Files.write(target, fresh);
            Files.writeString(hashFile, freshHash, StandardCharsets.UTF_8);
            return;
        }
        byte[] current = Files.readAllBytes(target);
        String currentHash = sha256(current);
        if (currentHash.equals(freshHash)) {
            Files.writeString(hashFile, freshHash, StandardCharsets.UTF_8);
            Files.deleteIfExists(pending);
            return;
        }
        String installedHash = Files.exists(hashFile) ? Files.readString(hashFile, StandardCharsets.UTF_8).trim() : null;
        if (installedHash != null && !installedHash.equals(currentHash)) {
            Files.write(pending, fresh);
            logger.warn("ranks.txt fue editado a mano y no se tocó. La versión nueva del plugin está en {}: copia lo que te sirva y luego /networkcore setupranks.", pending);
            return;
        }
        if (installedHash == null) {
            Path backup = dataDir.resolve("ranks.txt.bak-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")));
            Files.write(backup, current);
            logger.info("Copia del ranks.txt anterior en {}", backup);
        }
        Files.write(target, fresh);
        Files.writeString(hashFile, freshHash, StandardCharsets.UTF_8);
        Files.deleteIfExists(pending);
        logger.info("ranks.txt actualizado con los permisos nuevos. Usa /networkcore setupranks (o \"Aplicar rangos\" en el panel) para cargarlos en LuckPerms.");
    }

    private static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
