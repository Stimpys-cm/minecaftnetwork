package com.minecaftnetwork.core.velocity.network;

import com.minecaftnetwork.core.velocity.chat.ChatService;
import com.minecaftnetwork.core.velocity.config.ConfigManager;
import com.minecaftnetwork.core.velocity.config.CoreConfig;
import com.minecaftnetwork.core.velocity.util.Text;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.proxy.ProxyPingEvent;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.ServerPing;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/** MOTD de dos líneas, máximo de jugadores, mantenimiento y estado de cada modalidad al pasar el ratón. */
public final class ServerListListener {

    private static final UUID ZERO = new UUID(0L, 0L);

    private final ProxyServer proxy;
    private final ConfigManager configs;
    private final ChatService chat;
    private final Maintenance maintenance;
    private final ServerStatus status;

    public ServerListListener(ProxyServer proxy, ConfigManager configs, ChatService chat, Maintenance maintenance,
                              ServerStatus status) {
        this.proxy = proxy;
        this.configs = configs;
        this.chat = chat;
        this.maintenance = maintenance;
        this.status = status;
    }

    @Subscribe
    public void onPing(ProxyPingEvent event) {
        CoreConfig cfg = configs.get();
        CoreConfig.ServerList sl = cfg.serverList;
        if (!sl.enabled) {
            return;
        }
        boolean maint = maintenance.enabled();
        String line1 = maint ? sl.maintenanceLine1 : sl.line1;
        String line2 = maint ? sl.maintenanceLine2
                : sl.line2.isEmpty() ? "" : sl.line2.get(ThreadLocalRandom.current().nextInt(sl.line2.size()));
        ServerPing.Builder b = event.getPing().asBuilder();
        b.description(Text.MM.deserialize(chat.fillNetwork(line1 + "<reset><newline>" + line2)));
        if (sl.maxPlayers > 0) {
            b.maximumPlayers(sl.maxPlayers);
        }
        if (maint) {
            // Un protocolo que no existe hace que el cliente muestre el texto en rojo en lugar de los jugadores.
            b.version(new ServerPing.Version(-1, sl.maintenanceVersion));
        }
        List<ServerPing.SamplePlayer> hover = new ArrayList<>();
        for (String line : sl.hover) {
            if (line.equals("<servers>")) {
                for (var server : proxy.getAllServers()) {
                    String name = server.getServerInfo().getName();
                    String pretty = chat.prettyServer(name);
                    String text = status.isOnline(name)
                            ? sl.hoverServerOnline.replace("<count>", String.valueOf(server.getPlayersConnected().size()))
                            : sl.hoverServerOffline;
                    hover.add(new ServerPing.SamplePlayer(text.replace("<name>", pretty), ZERO));
                }
            } else {
                hover.add(new ServerPing.SamplePlayer(chat.fillNetwork(line), ZERO));
            }
        }
        b.clearSamplePlayers();
        b.samplePlayers(hover);
        event.setPing(b.build());
    }
}
