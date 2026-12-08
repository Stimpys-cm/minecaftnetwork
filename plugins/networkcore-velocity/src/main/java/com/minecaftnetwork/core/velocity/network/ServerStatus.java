package com.minecaftnetwork.core.velocity.network;

import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import com.velocitypowered.api.proxy.server.RegisteredServer;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * Comprueba cada pocos segundos qué servidores responden y se lo cuenta a los lobbies
 * por el canal mcn:status (para hologramas y selector: "en línea", "apagado", "mantenimiento").
 */
public final class ServerStatus {

    public static final MinecraftChannelIdentifier CHANNEL = MinecraftChannelIdentifier.create("mcn", "status");

    public record State(boolean online, int players, long checkedAt) {}

    private final Object plugin;
    private final ProxyServer proxy;
    private final BooleanSupplier maintenance;
    private final Map<String, State> states = new ConcurrentHashMap<>();

    public ServerStatus(Object plugin, ProxyServer proxy, BooleanSupplier maintenance) {
        this.plugin = plugin;
        this.proxy = proxy;
        this.maintenance = maintenance;
    }

    public void start() {
        proxy.getChannelRegistrar().register(CHANNEL);
        proxy.getScheduler().buildTask(plugin, this::check).delay(3, TimeUnit.SECONDS).repeat(10, TimeUnit.SECONDS).schedule();
    }

    public State state(String server) {
        return states.get(server);
    }

    /** true si el servidor respondió en la última comprobación (o tiene jugadores ahora mismo). */
    public boolean isOnline(String server) {
        State s = states.get(server);
        if (s != null && s.online()) {
            return true;
        }
        return proxy.getServer(server).map(r -> !r.getPlayersConnected().isEmpty()).orElse(false);
    }

    private void check() {
        for (RegisteredServer server : proxy.getAllServers()) {
            String name = server.getServerInfo().getName();
            server.ping().orTimeout(4, TimeUnit.SECONDS).whenComplete((ping, err) -> {
                boolean up = err == null && ping != null;
                states.put(name, new State(up, server.getPlayersConnected().size(), System.currentTimeMillis()));
            });
        }
        proxy.getScheduler().buildTask(plugin, this::broadcast).delay(5, TimeUnit.SECONDS).schedule();
    }

    /** Envía el estado de todos los servidores a cada servidor que tenga jugadores. */
    private void broadcast() {
        byte[] data;
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeByte(1); // versión del formato
            out.writeBoolean(maintenance.getAsBoolean());
            var servers = proxy.getAllServers();
            out.writeInt(servers.size());
            for (RegisteredServer server : servers) {
                String name = server.getServerInfo().getName();
                out.writeUTF(name);
                out.writeBoolean(isOnline(name));
                out.writeInt(server.getPlayersConnected().size());
            }
            data = bytes.toByteArray();
        } catch (IOException e) {
            return;
        }
        for (RegisteredServer server : proxy.getAllServers()) {
            if (!server.getPlayersConnected().isEmpty()) {
                server.sendPluginMessage(CHANNEL, data);
            }
        }
    }

    /** Este canal solo va del proxy a los servidores: lo que llegue de un cliente o servidor se descarta. */
    @Subscribe
    public void onPluginMessage(PluginMessageEvent event) {
        if (event.getIdentifier().equals(CHANNEL)) {
            event.setResult(PluginMessageEvent.ForwardResult.handled());
        }
    }
}
