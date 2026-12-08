package com.minecaftnetwork.core.velocity.data;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import org.slf4j.Logger;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Guarda ignore, socialspy, mensajes privados y canal en plugins/networkcore/players.json.
 * Solo el proxy usa estos datos, así que un archivo local es suficiente.
 */
public final class PlayerDataStore {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Type TYPE = new TypeToken<Map<UUID, PlayerSettings>>() {}.getType();

    private final Path file;
    private final Logger logger;
    private final Map<UUID, PlayerSettings> data = new ConcurrentHashMap<>();
    private final ScheduledExecutorService io = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "NetworkCore-Data");
        t.setDaemon(true);
        return t;
    });
    private ScheduledFuture<?> pendingSave;

    public PlayerDataStore(Path dataDir, Logger logger) {
        this.file = dataDir.resolve("players.json");
        this.logger = logger;
    }

    public void load() throws IOException {
        if (Files.notExists(file)) {
            return;
        }
        Map<UUID, PlayerSettings> loaded = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), TYPE);
        if (loaded != null) {
            data.putAll(loaded);
        }
    }

    public PlayerSettings get(UUID uuid) {
        return data.computeIfAbsent(uuid, u -> new PlayerSettings());
    }

    /** UUID de un nombre visto antes (para mostrar la lista de ignorados). */
    public String nameOf(UUID uuid) {
        PlayerSettings s = data.get(uuid);
        return s == null || s.lastName.isEmpty() ? uuid.toString() : s.lastName;
    }

    /** Agenda un guardado en 2 segundos (agrupa varios cambios seguidos). */
    public synchronized void markDirty() {
        if (pendingSave != null && !pendingSave.isDone()) {
            return;
        }
        pendingSave = io.schedule(this::saveNow, 2, TimeUnit.SECONDS);
    }

    public void saveNow() {
        try {
            Path tmp = file.resolveSibling("players.json.tmp");
            Files.writeString(tmp, GSON.toJson(data, TYPE), StandardCharsets.UTF_8);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            logger.error("No se pudo guardar players.json", e);
        }
    }

    public void shutdown() {
        io.shutdown();
        saveNow();
    }
}
