package com.minecaftnetwork.core.velocity.command;

import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;

import java.util.List;
import java.util.Locale;

/** Base con autocompletado de nombres de jugadores en el primer argumento. */
abstract class BaseCommand implements SimpleCommand {

    protected final ProxyServer proxy;

    BaseCommand(ProxyServer proxy) {
        this.proxy = proxy;
    }

    protected List<String> playerNames(String prefix) {
        String p = prefix.toLowerCase(Locale.ROOT);
        return proxy.getAllPlayers().stream()
                .map(Player::getUsername)
                .filter(n -> n.toLowerCase(Locale.ROOT).startsWith(p))
                .sorted()
                .toList();
    }

    @Override
    public List<String> suggest(Invocation invocation) {
        String[] args = invocation.arguments();
        if (args.length <= 1) {
            return playerNames(args.length == 0 ? "" : args[0]);
        }
        return List.of();
    }
}
