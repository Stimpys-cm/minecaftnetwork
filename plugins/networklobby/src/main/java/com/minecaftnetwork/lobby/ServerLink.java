package com.minecaftnetwork.lobby;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.messaging.PluginMessageListener;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Conexión con Velocity por el canal BungeeCord: cambiar de servidor y contar jugadores. */
public final class ServerLink implements PluginMessageListener {

    public static final String CHANNEL = "BungeeCord";

    private final NetworkLobby plugin;
    private final Map<String, Integer> counts = new ConcurrentHashMap<>();

    public ServerLink(NetworkLobby plugin) {
        this.plugin = plugin;
    }

    public void register() {
        Bukkit.getMessenger().registerOutgoingPluginChannel(plugin, CHANNEL);
        Bukkit.getMessenger().registerIncomingPluginChannel(plugin, CHANNEL, this);
    }

    public int count(String server) {
        return counts.getOrDefault(server, 0);
    }

    public int total() {
        return counts.getOrDefault("ALL", Bukkit.getOnlinePlayers().size());
    }

    /** Pide el número de jugadores de cada servidor (necesita al menos un jugador conectado). */
    public void poll(Collection<String> servers) {
        Player any = Bukkit.getOnlinePlayers().stream().findFirst().orElse(null);
        if (any == null) {
            return;
        }
        for (String s : servers) {
            send(any, "PlayerCount", s);
        }
        send(any, "PlayerCount", "ALL");
    }

    public void connect(Player p, String server) {
        send(p, "Connect", server);
    }

    private void send(Player via, String sub, String arg) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeUTF(sub);
            out.writeUTF(arg);
            via.sendPluginMessage(plugin, CHANNEL, bytes.toByteArray());
        } catch (IOException e) {
            plugin.getLogger().warning("No se pudo enviar " + sub + ": " + e.getMessage());
        }
    }

    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        if (!CHANNEL.equals(channel)) {
            return;
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(message))) {
            if ("PlayerCount".equals(in.readUTF())) {
                String server = in.readUTF();
                counts.put(server, in.readInt());
            }
        } catch (IOException ignored) {
            // mensaje de otro subcanal o incompleto
        }
    }
}
