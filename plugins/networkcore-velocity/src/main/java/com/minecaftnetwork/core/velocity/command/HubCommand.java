package com.minecaftnetwork.core.velocity.command;

import com.minecaftnetwork.core.velocity.chat.ChatService;
import com.minecaftnetwork.core.velocity.config.ConfigManager;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.velocitypowered.api.command.BrigadierCommand;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;

/**
 * /hub y /lobby desde cualquier modalidad.
 *
 * Si el jugador ya está en un lobby, el proxy no se queda con el comando: la condición está en el propio
 * comando (no en sus argumentos), así Velocity lo pasa entero al lobby, que lo lleva al spawn o atiende
 * /lobby navidad, /lobby cajas, /lobby save, etc. Con un SimpleCommand, "/lobby algo" daba
 * "Incorrect argument" en el proxy y nunca llegaba al lobby.
 */
public final class HubCommand {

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

    /** El comando para registrar (con el alias "lobby" en el CommandMeta). */
    public BrigadierCommand command() {
        LiteralArgumentBuilder<CommandSource> root = LiteralArgumentBuilder.<CommandSource>literal("hub")
                .requires(src -> !(src instanceof Player p) || !onLobby(p))
                .executes(ctx -> run(ctx.getSource()))
                .then(RequiredArgumentBuilder.<CommandSource, String>argument("args", StringArgumentType.greedyString())
                        .executes(ctx -> run(ctx.getSource())));
        return new BrigadierCommand(root);
    }

    private int run(CommandSource source) {
        if (!(source instanceof Player p)) {
            chat.send(source, "player-only");
            return Command.SINGLE_SUCCESS;
        }
        send(p);
        return Command.SINGLE_SUCCESS;
    }

    private void send(Player p) {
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

}
