package com.minecaftnetwork.core.velocity.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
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
        this.config = loaded;
        copyResourceIfMissing("ranks.txt");
        writeDefaults();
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

    private void copyResourceIfMissing(String name) throws IOException {
        Path target = dataDir.resolve(name);
        if (Files.exists(target)) {
            return;
        }
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(name)) {
            if (in != null) {
                Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }
}
