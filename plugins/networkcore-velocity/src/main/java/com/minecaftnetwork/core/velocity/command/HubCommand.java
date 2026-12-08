package com.minecaftnetwork.core.velocity.command;

import com.minecaftnetwork.core.velocity.chat.ChatService;
import com.minecaftnetwork.core.velocity.config.ConfigManager;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;

/**
 * /hub y /lobby desde cualquier modalidad. Si el jugador ya está en un lobby, Velocity pasa el comando
 * al propio lobby (hasPermission devuelve false), que lo lleva al spawn o atiende /lobby reload, etc.
 */
public final class HubCommand implements SimpleCommand {

    private final ProxyServer proxy;
    private final ConfigManager configs;
    private final ChatService chat;

    public HubCommand(ProxyServer proxy, ConfigManager configs, ChatService chat) {
        this.proxy = proxy;
        this.configs = configs;
        this.chat = chat;
    }

    private boolean onLobby(Player p) {
        return p.getCurrentServer()
                .map(s -> configs.get().hub.lobbyServers.contains(s.getServerInfo().getName()))
                .orElse(false);
    }

    @Override
    public void execute(Invocation inv) {
        if (!(inv.source() instanceof Player p)) {
            chat.send(inv.source(), "player-only");
            return;
        }
        String target = configs.get().hub.server;
        var server = proxy.getServer(target);
        if (server.isEmpty()) {
            chat.send(p, "hub-missing", "server", target);
            return;
        }
        chat.send(p, "hub-connecting");
        p.createConnectionRequest(server.get()).connect().whenComplete((result, err) -> {
            if (err != null || result == null || !result.isSuccessful()) {
                chat.send(p, "hub-failed");
            }
        });
    }

    @Override
    public boolean hasPermission(Invocation inv) {
        // En el lobby lo atiende el lobby (spawn y comandos de administración).
        return !(inv.source() instanceof Player p) || !onLobby(p);
    }
}
