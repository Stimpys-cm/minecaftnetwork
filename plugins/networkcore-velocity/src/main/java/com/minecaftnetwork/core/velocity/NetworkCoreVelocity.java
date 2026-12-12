package com.minecaftnetwork.core.velocity;

import com.google.inject.Inject;
import com.minecaftnetwork.core.velocity.auth.AuthCommands;
import com.minecaftnetwork.core.velocity.auth.AuthService;
import com.minecaftnetwork.core.velocity.auth.AuthStore;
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
import com.minecaftnetwork.core.velocity.moderation.ReportStore;
import com.minecaftnetwork.core.velocity.moderation.Reports;
import com.minecaftnetwork.core.velocity.moderation.StaffLogger;
import com.minecaftnetwork.core.velocity.network.Maintenance;
import com.minecaftnetwork.core.velocity.network.ServerListListener;
import com.minecaftnetwork.core.velocity.network.ServerStatus;
import com.minecaftnetwork.core.velocity.security.ConnectionGuard;
import com.minecaftnetwork.core.velocity.pack.ResourcePackService;
import com.minecaftnetwork.core.velocity.social.BedrockUi;
import com.minecaftnetwork.core.velocity.social.FriendStore;
import com.minecaftnetwork.core.velocity.social.Friends;
import com.minecaftnetwork.core.velocity.social.Parties;
import com.minecaftnetwork.core.velocity.social.SocialChannel;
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
        description = "Chat, moderación, antispam, anuncios, MOTD, mantenimiento y comandos de la network para Botanic Network",
        authors = {"Botanic Network"},
        dependencies = {
                @Dependency(id = "luckperms"),
                @Dependency(id = "floodgate", optional = true)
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
    private boolean databaseReady;
    private ResourcePackService resourcePack;
    private ModerationService moderation;
    private AuthService auth;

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
        var hub = new HubCommand(proxy, configs, chat).command();
        cm.register(cm.metaBuilder(hub).aliases("lobby").plugin(this).build(), hub);
        new InfoCommands(proxy, configs, chat, status).register(cm, this);
        BedrockUi bedrock = createBedrockUi();
        setupAuth(chat, bedrock);
        setupSocial(chat, bedrock);
        setupReports(chat, bedrock);

        // Paquete de recursos con las insignias de rango (solo Java; Bedrock sigue con el prefijo de texto).
        resourcePack = new ResourcePackService(proxy, logger, configs, bedrock);
        chat.setPackCheck(resourcePack::hasPack);
        events.register(this, resourcePack);
        resourcePack.load();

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
            databaseReady = true;
        } catch (Exception e) {
            logger.error("No se pudo conectar a MariaDB. ¿Está abierta la ventana MCN-mariadb? La moderación queda desactivada.", e);
            registerDisabledModeration(chat);
            return;
        }
        moderation = new ModerationService(proxy, configs, chat, new PunishmentStore(database), logger);
        proxy.getEventManager().register(this, moderation);
        chat.setMuteCheck(moderation::blockIfMuted);
        new ModerationCommands(proxy, configs, chat, moderation, ranks, logger).register(cm, this);
        logger.info("Moderación conectada a MariaDB.");
    }

    /**
     * Cuentas: /register, /login, /premium. Va antes que todo lo demás en el chat y los comandos.
     * Sin MariaDB queda en modo de respaldo: Java solo entra con cuenta original (verificada por Mojang).
     */
    private void setupAuth(ChatService chat, BedrockUi bedrock) {
        AuthStore authStore = null;
        if (databaseReady) {
            try {
                authStore = new AuthStore(database);
                authStore.createTables().join();
            } catch (Exception e) {
                logger.error("No se pudo crear la tabla de cuentas; solo podrán entrar cuentas originales.", e);
                authStore = null;
            }
        }
        auth = new AuthService(this, proxy, configs, authStore, bedrock, logger);
        proxy.getChannelRegistrar().register(AuthService.LOCK_CHANNEL);
        proxy.getEventManager().register(this, auth);
        new AuthCommands(proxy, auth).register(proxy.getCommandManager(), this);
        // Sin sesión no se habla en el chat (ni por canales); después, lo de siempre (silencios de la moderación).
        AuthService a = auth;
        ModerationService m = moderation;
        chat.setMuteCheck(p -> a.blockChat(p) || (m != null && m.blockIfMuted(p)));
        proxy.getScheduler().buildTask(this, auth::cleanup).repeat(2, TimeUnit.MINUTES).schedule();
        if (!configs.get().auth.enabled) {
            logger.warn("Cuentas desactivadas (auth.enabled = false). Si el proxy está en online-mode = false, cualquiera puede entrar con cualquier nombre.");
        } else {
            logger.info("Cuentas activas ({}).", authStore != null ? "MariaDB" : "sin base de datos: solo cuentas originales");
        }
    }

    /** Formularios y detección de Bedrock con Floodgate (si está en el proxy). */
    private BedrockUi createBedrockUi() {
        if (proxy.getPluginManager().isLoaded("floodgate")) {
            try {
                return new com.minecaftnetwork.core.velocity.social.FloodgateUi();
            } catch (LinkageError e) {
                logger.warn("Floodgate está, pero no se pudo usar su API para los formularios: {}", e.toString());
            }
        }
        return BedrockUi.NONE;
    }

    /** Amigos (MariaDB) y party (memoria), con formularios de Bedrock si Floodgate está en el proxy. */
    private void setupSocial(ChatService chat, BedrockUi bedrock) {
        FriendStore friendStore = null;
        if (databaseReady) {
            try {
                friendStore = new FriendStore(database);
                friendStore.createTables().join();
            } catch (Exception e) {
                logger.error("No se pudo crear la tabla de amigos; /amigos queda desactivado.", e);
                friendStore = null;
            }
        }
        var cm = proxy.getCommandManager();
        Friends friends = new Friends(proxy, configs, chat, store, friendStore, bedrock, logger);
        Parties parties = new Parties(proxy, configs, chat, bedrock, friends);
        cm.register(cm.metaBuilder("amigos").aliases("amigo", "friend", "friends").plugin(this).build(), friends);
        parties.register(cm, this);
        proxy.getChannelRegistrar().register(SocialChannel.CHANNEL);
        var events = proxy.getEventManager();
        events.register(this, friends);
        events.register(this, parties);
        events.register(this, new SocialChannel(friends, parties));
        logger.info("Amigos {} y party activos.", friendStore == null ? "(sin base de datos: desactivados)" : "(MariaDB)");
    }

    /** /reportar y /reportes: en MariaDB si está conectada; si no, en memoria hasta reiniciar el proxy. */
    private void setupReports(ChatService chat, BedrockUi bedrock) {
        ReportStore reportStore = new ReportStore(databaseReady ? database : null);
        if (databaseReady) {
            try {
                reportStore.createTables().join();
            } catch (Exception e) {
                logger.error("No se pudo crear la tabla de reportes; se guardan en memoria.", e);
                reportStore = new ReportStore(null);
            }
        }
        Reports reports = new Reports(this, proxy, configs, chat, reportStore, bedrock, logger);
        reports.register(proxy.getCommandManager());
        proxy.getEventManager().register(this, reports);
        logger.info("Reportes activos ({}).", reportStore.persistent() ? "MariaDB" : "en memoria");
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
        if (resourcePack != null) {
            resourcePack.load();
        }
    }

    @Subscribe
    public void onShutdown(ProxyShutdownEvent event) {
        if (store != null) {
            store.shutdown();
        }
        if (staffLogger != null) {
            staffLogger.shutdown();
        }
        if (auth != null) {
            auth.shutdown();
        }
        if (database != null) {
            database.shutdown();
        }
    }
}
