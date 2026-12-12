package com.minecaftnetwork.core.velocity.chat;

import com.minecaftnetwork.core.velocity.config.ConfigManager;
import com.minecaftnetwork.core.velocity.config.CoreConfig;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import com.velocitypowered.api.scheduler.ScheduledTask;
import com.minecaftnetwork.core.velocity.data.PlayerDataStore;
import com.minecaftnetwork.core.velocity.util.Text;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Chat que llega desde los servidores Paper, entradas/salidas de la network y anuncios automáticos. */
public final class NetworkListener {

    public static final MinecraftChannelIdentifier CHAT_CHANNEL = MinecraftChannelIdentifier.create("mcn", "chat");

    private final Object plugin;
    private final ProxyServer proxy;
    private final ConfigManager configs;
    private final ChatService chat;
    private final PlayerDataStore store;
    private final AtomicInteger announcementIndex = new AtomicInteger();
    private ScheduledTask announcer;

    public NetworkListener(Object plugin, ProxyServer proxy, ConfigManager configs, ChatService chat, PlayerDataStore store) {
        this.plugin = plugin;
        this.proxy = proxy;
        this.configs = configs;
        this.chat = chat;
        this.store = store;
    }

    // ------------------------------------------------------------------ chat desde Paper

    @Subscribe
    public void onPluginMessage(PluginMessageEvent event) {
        if (!event.getIdentifier().equals(CHAT_CHANNEL)) {
            return;
        }
        // Nunca reenviar este canal; y solo aceptarlo si viene de un servidor, no de un cliente.
        event.setResult(PluginMessageEvent.ForwardResult.handled());
        if (!(event.getSource() instanceof ServerConnection connection)) {
            return;
        }
        Player player = connection.getPlayer();
        String message;
        String title = "";
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(event.getData()))) {
            message = in.readUTF();
            if (in.available() > 0) {
                title = in.readUTF();   // título elegido en el servidor (NetworkCore Paper nuevo); los viejos no lo mandan
            }
        } catch (IOException e) {
            return;
        }
        if (message.length() > 256) {
            message = message.substring(0, 256);
        }
        chat.handleChat(player, message, title);
    }

    // ------------------------------------------------------------------ entrar / salir

    @Subscribe(priority = Short.MIN_VALUE)
    public void onServerConnected(ServerPostConnectEvent event) {
        if (event.getPreviousServer() != null) {
            return; // Solo la primera conexión: cambiar de servidor no es "entrar a la network".
        }
        Player p = event.getPlayer();
        store.get(p.getUniqueId()).lastName = p.getUsername();
        store.markDirty();
        CoreConfig.JoinQuit jq = configs.get().joinQuit;
        TagResolver tags = chat.playerTags(p);
        for (String line : jq.welcome) {
            p.sendMessage(Text.MM.deserialize(line, tags));
        }
        if (jq.enabled) {
            proxy.getAllPlayers().forEach(to -> to.sendMessage(Text.MM.deserialize(jq.join, chat.playerTags(p, to))));
        }
    }

    @Subscribe
    public void onDisconnect(DisconnectEvent event) {
        Player p = event.getPlayer();
        chat.forget(p);
        CoreConfig.JoinQuit jq = configs.get().joinQuit;
        if (jq.enabled && event.getLoginStatus() == DisconnectEvent.LoginStatus.SUCCESSFUL_LOGIN) {
            proxy.getAllPlayers().stream()
                    .filter(to -> !to.equals(p))
                    .forEach(to -> to.sendMessage(Text.MM.deserialize(jq.quit, chat.playerTags(p, to))));
        }
    }

    // ------------------------------------------------------------------ anuncios

    public void startAnnouncements() {
        if (announcer != null) {
            announcer.cancel();
            announcer = null;
        }
        CoreConfig.Announcements a = configs.get().announcements;
        if (!a.enabled || a.messages.isEmpty() || a.intervalSeconds <= 0) {
            return;
        }
        announcer = proxy.getScheduler().buildTask(plugin, () -> {
            CoreConfig.Announcements cfg = configs.get().announcements;
            if (cfg.messages.isEmpty() || proxy.getPlayerCount() == 0) {
                return;
            }
            String msg = cfg.messages.get(Math.floorMod(announcementIndex.getAndIncrement(), cfg.messages.size()));
            var component = Text.MM.deserialize(cfg.prefix + msg, chat.networkTags());
            proxy.getAllPlayers().forEach(p -> p.sendMessage(component));
        }).delay(a.intervalSeconds, TimeUnit.SECONDS).repeat(a.intervalSeconds, TimeUnit.SECONDS).schedule();
    }
}
