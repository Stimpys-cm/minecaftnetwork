package com.minecaftnetwork.core.velocity.moderation;

import com.minecaftnetwork.core.velocity.config.ConfigManager;
import com.velocitypowered.api.event.PostOrder;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.proxy.Player;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Registra en logs/staff-actions.log cada comando que ejecuta el staff (en cualquier servidor). */
public final class StaffLogger {

    public static final String PERM_LOGGED = "networkcore.staff";
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final ConfigManager configs;
    private final Path file;
    private final Logger logger;
    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "NetworkCore-StaffLog");
        t.setDaemon(true);
        return t;
    });

    public StaffLogger(ConfigManager configs, Logger logger) {
        this.configs = configs;
        this.file = configs.dataDir().resolve("logs").resolve("staff-actions.log");
        this.logger = logger;
    }

    @Subscribe(order = PostOrder.LAST)
    public void onCommand(CommandExecuteEvent event) {
        if (!configs.get().moderation.logStaffCommands) {
            return;
        }
        if (!(event.getCommandSource() instanceof Player p) || !p.hasPermission(PERM_LOGGED)) {
            return;
        }
        String server = p.getCurrentServer().map(s -> s.getServerInfo().getName()).orElse("?");
        String status = event.getResult().isAllowed() ? "" : " [BLOQUEADO]";
        log(String.format("%s [%s] %s (%s): /%s%s",
                LocalDateTime.now().format(FMT), server, p.getUsername(), p.getUniqueId(), event.getCommand(), status));
    }

    public void log(String line) {
        io.execute(() -> {
            try {
                Files.createDirectories(file.getParent());
                Files.writeString(file, line + System.lineSeparator(), StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException e) {
                logger.warn("No se pudo escribir staff-actions.log: {}", e.getMessage());
            }
        });
    }

    public void shutdown() {
        io.shutdown();
    }
}
