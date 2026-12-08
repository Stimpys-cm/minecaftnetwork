package com.minecaftnetwork.core.velocity.command;

import com.minecaftnetwork.core.velocity.chat.ChatService;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.proxy.ProxyServer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** /networkcore reload | setupranks */
public final class CoreCommand implements SimpleCommand {

    public static final String PERM_ADMIN = "networkcore.admin";

    private final ProxyServer proxy;
    private final ChatService chat;
    private final Path dataDir;
    private final Runnable reload;

    public CoreCommand(ProxyServer proxy, ChatService chat, Path dataDir, Runnable reload) {
        this.proxy = proxy;
        this.chat = chat;
        this.dataDir = dataDir;
        this.reload = reload;
    }

    @Override
    public void execute(Invocation inv) {
        String[] a = inv.arguments();
        String sub = a.length == 0 ? "" : a[0].toLowerCase();
        switch (sub) {
            case "reload" -> {
                reload.run();
                chat.send(inv.source(), "reload-ok");
            }
            case "setupranks" -> setupRanks(inv);
            default -> inv.source().sendMessage(chat.msg("prefix").append(
                    com.minecaftnetwork.core.velocity.util.Text.MM.deserialize(
                            "<gray>/networkcore reload <dark_gray>|</dark_gray> /networkcore setupranks")));
        }
    }

    /** Ejecuta cada línea de ranks.txt como comando de consola, en orden. */
    private void setupRanks(Invocation inv) {
        Path file = dataDir.resolve("ranks.txt");
        if (Files.notExists(file)) {
            chat.send(inv.source(), "ranks-missing");
            return;
        }
        List<String> lines;
        try {
            lines = Files.readAllLines(file, StandardCharsets.UTF_8).stream()
                    .map(String::strip)
                    .filter(l -> !l.isEmpty() && !l.startsWith("#"))
                    .map(l -> l.startsWith("/") ? l.substring(1) : l)
                    .toList();
        } catch (IOException e) {
            chat.send(inv.source(), "ranks-missing");
            return;
        }
        chat.send(inv.source(), "ranks-start");
        CompletableFuture<Boolean> chain = CompletableFuture.completedFuture(true);
        for (String line : lines) {
            chain = chain.thenCompose(ok -> proxy.getCommandManager().executeAsync(proxy.getConsoleCommandSource(), line));
        }
        chain.whenComplete((ok, err) -> chat.send(inv.source(), "ranks-done", "count", String.valueOf(lines.size())));
    }

    @Override
    public boolean hasPermission(Invocation inv) {
        return inv.source().hasPermission(PERM_ADMIN);
    }

    @Override
    public List<String> suggest(Invocation inv) {
        return inv.arguments().length <= 1 ? List.of("reload", "setupranks") : List.of();
    }
}
