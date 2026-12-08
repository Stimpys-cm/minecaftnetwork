package com.minecaftnetwork.core.velocity;

import com.google.inject.Inject;
import com.minecaftnetwork.core.velocity.chat.ChatService;
import com.minecaftnetwork.core.velocity.chat.NetworkListener;
import com.minecaftnetwork.core.velocity.chat.SpamGuard;
import com.minecaftnetwork.core.velocity.command.CoreCommand;
import com.minecaftnetwork.core.velocity.command.MessageCommands;
import com.minecaftnetwork.core.velocity.config.ConfigManager;
import com.minecaftnetwork.core.velocity.data.PlayerDataStore;
import com.minecaftnetwork.core.velocity.moderation.PunishmentGuard;
import com.minecaftnetwork.core.velocity.moderation.StaffLogger;
import com.minecaftnetwork.core.velocity.security.ConnectionGuard;
import com.minecaftnetwork.core.velocity.util.Ranks;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.plugin.Dependency;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.ProxyServer;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

@Plugin(
        id = "networkcore",
        name = "NetworkCore",
        version = "1.0.0",
        description = "Chat global, mensajes privados, antispam, anuncios y protección de staff para Minecaft Network",
        authors = {"Minecaft Network"},
        dependencies = {
                @Dependency(id = "luckperms"),
                @Dependency(id = "libertybans", optional = true)
        })
public final class NetworkCoreVelocity {

    private final ProxyServer proxy;
    private final Logger logger;
    private final Path dataDir;

    private ConfigManager configs;
    private PlayerDataStore store;
    private StaffLogger staffLogger;
    private NetworkListener network;

    @Inject
    public NetworkCoreVelocity(ProxyServer proxy, Logger logger, @DataDirectory Path dataDir) {
        this.proxy = proxy;
        this.logger = logger;
        this.dataDir = dataDir;
    }

    @Subscribe
    public void onInit(ProxyInitializeEvent event) {
        configs = new ConfigManager(dataDir, logger);
        store = new PlayerDataStore(dataDir, logger);
        try {
            configs.load();
            store.load();
        } catch (IOException | RuntimeException e) {
            logger.error("No se pudo cargar la configuración de NetworkCore. Revisa config.json.", e);
        }

        Ranks ranks = new Ranks();
        SpamGuard spam = new SpamGuard(configs::get);
        ChatService chat = new ChatService(proxy, logger, configs, store, spam, ranks);
        staffLogger = new StaffLogger(configs, logger);
        network = new NetworkListener(this, proxy, configs, chat, store);
        ConnectionGuard connections = new ConnectionGuard(proxy, configs);

        proxy.getChannelRegistrar().register(NetworkListener.CHAT_CHANNEL);
        var events = proxy.getEventManager();
        events.register(this, network);
        events.register(this, new PunishmentGuard(configs, chat, ranks, logger));
        events.register(this, staffLogger);
        events.register(this, connections);

        new MessageCommands(proxy, chat, store).register(proxy.getCommandManager(), this);
        var cm = proxy.getCommandManager();
        cm.register(cm.metaBuilder("networkcore").aliases("ncore").plugin(this).build(),
                new CoreCommand(proxy, chat, dataDir, this::reload));

        network.startAnnouncements();
        proxy.getScheduler().buildTask(this, connections::cleanup).repeat(5, TimeUnit.MINUTES).schedule();
        logger.info("NetworkCore activo.");
    }

    private void reload() {
        try {
            configs.load();
        } catch (IOException | RuntimeException e) {
            logger.error("Error al recargar config.json", e);
        }
        network.startAnnouncements();
    }

    @Subscribe
    public void onShutdown(ProxyShutdownEvent event) {
        if (store != null) {
            store.shutdown();
        }
        if (staffLogger != null) {
            staffLogger.shutdown();
        }
    }
}
