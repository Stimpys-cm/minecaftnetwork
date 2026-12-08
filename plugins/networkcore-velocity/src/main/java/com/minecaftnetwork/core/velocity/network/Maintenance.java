package com.minecaftnetwork.core.velocity.network;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.minecaftnetwork.core.velocity.chat.ChatService;
import com.minecaftnetwork.core.velocity.util.Text;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.ResultedEvent;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.LoginEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Modo mantenimiento: solo entra quien tenga networkcore.maintenance.bypass.
 * El estado se guarda en maintenance.json y sobrevive a reinicios.
 */
public final class Maintenance implements SimpleCommand {

    public static final String PERM = "networkcore.maintenance";
    public static final String PERM_BYPASS = "networkcore.maintenance.bypass";
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static final class State {
        boolean enabled;
        String by = "";
        long since;
    }

    private final ProxyServer proxy;
    private final ChatService chat;
    private final Path file;
    private final Logger logger;
    private volatile State state = new State();

    public Maintenance(ProxyServer proxy, ChatService chat, Path dataDir, Logger logger) {
        this.proxy = proxy;
        this.chat = chat;
        this.file = dataDir.resolve("maintenance.json");
        this.logger = logger;
        load();
    }

    public boolean enabled() {
        return state.enabled;
    }

    private void load() {
        try {
            if (Files.exists(file)) {
                State s = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), State.class);
                if (s != null) {
                    state = s;
                }
            }
        } catch (IOException | RuntimeException e) {
            logger.warn("No se pudo leer maintenance.json: {}", e.getMessage());
        }
        if (state.enabled) {
            logger.info("La network está en MANTENIMIENTO (activado por {}). /mantenimiento off para abrirla.", state.by);
        }
    }

    private void save() {
        try {
            Files.writeString(file, GSON.toJson(state), StandardCharsets.UTF_8);
        } catch (IOException e) {
            logger.warn("No se pudo guardar maintenance.json: {}", e.getMessage());
        }
    }

    /** Se ejecuta el último, cuando LuckPerms ya cargó los permisos del jugador. */
    @Subscribe(priority = Short.MIN_VALUE)
    public void onLogin(LoginEvent event) {
        if (!state.enabled || !event.getResult().isAllowed()) {
            return;
        }
        if (!event.getPlayer().hasPermission(PERM_BYPASS)) {
            event.setResult(ResultedEvent.ComponentResult.denied(kickScreen()));
        }
    }

    private net.kyori.adventure.text.Component kickScreen() {
        String template = chat.fillNetwork(proxyMessage("maintenance-kick"));
        return Text.MM.deserialize(template);
    }

    private String proxyMessage(String key) {
        return chat.rawMessage(key);
    }

    @Override
    public void execute(Invocation inv) {
        String[] a = inv.arguments();
        String sub = a.length == 0 ? "estado" : a[0].toLowerCase();
        String who = inv.source() instanceof Player p ? p.getUsername() : "Consola";
        switch (sub) {
            case "on", "activar" -> {
                if (state.enabled) {
                    chat.send(inv.source(), "maintenance-already-on");
                    return;
                }
                State s = new State();
                s.enabled = true;
                s.by = who;
                s.since = System.currentTimeMillis();
                state = s;
                save();
                int kicked = 0;
                for (Player p : proxy.getAllPlayers()) {
                    if (!p.hasPermission(PERM_BYPASS)) {
                        p.disconnect(kickScreen());
                        kicked++;
                    }
                }
                chat.send(inv.source(), "maintenance-on", "count", String.valueOf(kicked));
                logger.info("{} activó el mantenimiento ({} jugadores expulsados).", who, kicked);
            }
            case "off", "desactivar" -> {
                if (!state.enabled) {
                    chat.send(inv.source(), "maintenance-already-off");
                    return;
                }
                state = new State();
                save();
                chat.send(inv.source(), "maintenance-off");
                logger.info("{} desactivó el mantenimiento.", who);
            }
            default -> chat.send(inv.source(), state.enabled ? "maintenance-status-on" : "maintenance-status-off",
                    "by", state.by);
        }
    }

    @Override
    public boolean hasPermission(Invocation inv) {
        return inv.source().hasPermission(PERM);
    }

    @Override
    public List<String> suggest(Invocation inv) {
        return inv.arguments().length <= 1 ? List.of("on", "off", "estado") : List.of();
    }
}
