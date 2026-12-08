package com.minecaftnetwork.core.velocity;

import com.google.inject.Inject;
import com.minecaftnetwork.core.velocity.chat.ChatService;
import com.minecaftnetwork.core.velocity.chat.NetworkListener;
import com.minecaftnetwork.core.velocity.chat.SpamGuard;
import com.minecaftnetwork.core.velocity.command.CoreCommand;
import com.minecaftnetwork.core.velocity.command.HubCommand;
import com.minecaftnetwork.core.velocity.command.InfoCommands;
import com.minecaftnetwork.core.velocity.command.MessageCommands;
import com.minecaftnetwork.core.velocity.config.ConfigManager;
import com.minecaftnetwork.core.velocity.data.PlayerDataStore;
import com.minecaftnetwork.core.velocity.db.Database;
import com.minecaftnetwork.core.velocity.moderation.ModerationCommands;
import com.minecaftnetwork.core.velocity.moderation.ModerationService;
import com.minecaftnetwork.core.velocity.moderation.PunishmentStore;
import com.minecaftnetwork.core.velocity.moderation.StaffLogger;
import com.minecaftnetwork.core.velocity.network.Maintenance;
import com.minecaftnetwork.core.velocity.network.ServerListListener;
import com.minecaftnetwork.core.velocity.network.ServerStatus;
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
        description = "Chat, moderación, antispam, anuncios, MOTD, mantenimiento y comandos de la network para Botanica Network",
        authors = {"Botanica Network"},
        dependencies = {
                @Dependency(id = "luckperms")
        })
public final class NetworkCoreVelocity {

    private final ProxyServer proxy;
    private final Logger logger;
    private final Path dataDir;

    private ConfigManager configs;
    private PlayerDataStore store;
    private StaffLogger staffLogger;
    private NetworkListener network;
    private Database database;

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
        setupModeration(chat, ranks);
        events.register(this, staffLogger);
        events.register(this, connections);

        new MessageCommands(proxy, chat, store).register(proxy.getCommandManager(), this);
        var cm = proxy.getCommandManager();
        cm.register(cm.metaBuilder("networkcore").aliases("ncore").plugin(this).build(),
                new CoreCommand(proxy, chat, dataDir, this::reload));

        // Lista de servidores, mantenimiento, estado de las modalidades y comandos de la network.
        Maintenance maintenance = new Maintenance(proxy, chat, dataDir, logger);
        ServerStatus status = new ServerStatus(this, proxy, maintenance::enabled);
        status.start();
        events.register(this, maintenance);
        events.register(this, status);
        events.register(this, new ServerListListener(proxy, configs, chat, maintenance, status));
        cm.register(cm.metaBuilder("mantenimiento").aliases("maintenance").plugin(this).build(), maintenance);
        cm.register(cm.metaBuilder("hub").aliases("lobby").plugin(this).build(), new HubCommand(proxy, configs, chat));
        new InfoCommands(proxy, configs, chat, status).register(cm, this);

        network.startAnnouncements();
        proxy.getScheduler().buildTask(this, connections::cleanup).repeat(5, TimeUnit.MINUTES).schedule();
        logger.info("NetworkCore activo.");
    }

    private void setupModeration(ChatService chat, Ranks ranks) {
        var cm = proxy.getCommandManager();
        database = new Database(logger);
        try {
            if (!database.load(dataDir)) {
                registerDisabledModeration(chat);
                return;
            }
            database.createTables().join();
        } catch (Exception e) {
            logger.error("No se pudo conectar a MariaDB. ¿Está abierta la ventana MCN-mariadb? La moderación queda desactivada.", e);
            registerDisabledModeration(chat);
            return;
        }
        ModerationService moderation = new ModerationService(proxy, configs, chat, new PunishmentStore(database), logger);
        proxy.getEventManager().register(this, moderation);
        chat.setMuteCheck(moderation::blockIfMuted);
        new ModerationCommands(proxy, configs, chat, moderation, ranks, logger).register(cm, this);
        logger.info("Moderación conectada a MariaDB.");
    }

    /** Sin base de datos los comandos existen igualmente, pero solo avisan al staff. */
    private void registerDisabledModeration(ChatService chat) {
        var cm = proxy.getCommandManager();
        com.velocitypowered.api.command.SimpleCommand off = inv -> chat.send(inv.source(), "mod-disabled");
        for (String name : new String[]{"ban", "ipban", "mute", "ipmute", "warn", "kick", "unban", "unmute",
                "unwarn", "history", "warns", "check", "banlist", "mutelist", "alts"}) {
            cm.register(cm.metaBuilder(name).plugin(this).build(), new com.velocitypowered.api.command.SimpleCommand() {
                @Override
                public void execute(Invocation inv) {
                    off.execute(inv);
                }

                @Override
                public boolean hasPermission(Invocation inv) {
                    return inv.source().hasPermission("networkcore.mod." + name) || inv.source().hasPermission("networkcore.mod.history");
                }
            });
        }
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
        if (database != null) {
            database.shutdown();
        }
    }
}
