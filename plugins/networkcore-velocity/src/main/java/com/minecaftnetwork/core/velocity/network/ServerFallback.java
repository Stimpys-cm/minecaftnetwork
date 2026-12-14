package com.minecaftnetwork.core.velocity.network;

import com.minecaftnetwork.core.velocity.chat.ChatService;
import com.minecaftnetwork.core.velocity.config.ConfigManager;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.player.KickedFromServerEvent;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import java.util.Locale;
import java.util.Optional;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TranslatableComponent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

/**
 * Si un servidor de juego (Survival, SkyWars) se apaga o se cae con gente dentro, los jugadores no salen de la
 * network: pasan al lobby con un aviso. Así se puede reiniciar solo el Survival después de un cambio. Las
 * expulsiones de verdad (ban, kick del staff) siguen sacándolos como siempre.
 */
public final class ServerFallback {

    private final ProxyServer proxy;
    private final ConfigManager configs;
    private final ChatService chat;

    public ServerFallback(ProxyServer proxy, ConfigManager configs, ChatService chat) {
        this.proxy = proxy;
        this.configs = configs;
        this.chat = chat;
    }

    @Subscribe
    public void onKick(KickedFromServerEvent event) {
        if (event.kickedDuringServerConnect()) {
            return;
        }
        String from = event.getServer().getServerInfo().getName().toLowerCase(Locale.ROOT);
        String lobby = configs.get().hub.server;
        if (configs.get().hub.lobbyServers.stream().anyMatch(s -> s.equalsIgnoreCase(from))) {
            return;
        }
        if (!isShutdown(event.getServerKickReason())) {
            return;
        }
        Optional<RegisteredServer> target = proxy.getServer(lobby);
        if (target.isEmpty()) {
            return;
        }
        event.setResult(KickedFromServerEvent.RedirectPlayer.create(target.get(),
                chat.msg("server-restart-to-lobby", "server", chat.prettyServer(from))));
    }

    /** Sin motivo (se cayó o se cortó la conexión) o el "Servidor cerrado" de Minecraft al hacer stop. */
    static boolean isShutdown(Optional<Component> reason) {
        if (reason.isEmpty()) {
            return true;
        }
        Component c = reason.get();
        if (c instanceof TranslatableComponent t && t.key().contains("server_shutdown")) {
            return true;
        }
        String plain = PlainTextComponentSerializer.plainText().serialize(c).toLowerCase(Locale.ROOT);
        return plain.contains("server closed") || plain.contains("servidor cerrado") || plain.contains("restarting")
                || plain.contains("reiniciando");
    }
}
