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
    /** Estado de los servidores que envía NetworkCore desde el proxy. */
    public static final String STATUS_CHANNEL = "mcn:status";
    /** Abrir amigos o party (los lleva NetworkCore en el proxy). */
    public static final String SOCIAL_CHANNEL = "mcn:social";

    private final NetworkLobby plugin;
    private final Map<String, Integer> counts = new ConcurrentHashMap<>();
    private final Map<String, Boolean> online = new ConcurrentHashMap<>();
    private volatile boolean maintenance;
    private volatile long statusAt;

    public ServerLink(NetworkLobby plugin) {
        this.plugin = plugin;
    }

    public void register() {
        Bukkit.getMessenger().registerOutgoingPluginChannel(plugin, CHANNEL);
        Bukkit.getMessenger().registerIncomingPluginChannel(plugin, CHANNEL, this);
        Bukkit.getMessenger().registerIncomingPluginChannel(plugin, STATUS_CHANNEL, this);
        Bukkit.getMessenger().registerOutgoingPluginChannel(plugin, SOCIAL_CHANNEL);
    }

    /** Pide al proxy que muestre amigos ("friends") o party ("party") a este jugador. */
    public void social(Player p, String action) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(1);
            out.writeUTF(action);
        } catch (IOException ignored) {
            return;
        }
        p.sendPluginMessage(plugin, SOCIAL_CHANNEL, bytes.toByteArray());
    }

    /** true/false según el último aviso del proxy (hace menos de 1 minuto); null si no se sabe. */
    public Boolean online(String server) {
        if (System.currentTimeMillis() - statusAt > 60_000) {
            return null;
        }
        return online.get(server);
    }

    public boolean maintenance() {
        return maintenance && System.currentTimeMillis() - statusAt <= 60_000;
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
        if (STATUS_CHANNEL.equals(channel)) {
            readStatus(message);
            return;
        }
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

    private void readStatus(byte[] message) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(message))) {
            if (in.readByte() != 1) {
                return;
            }
            boolean maint = in.readBoolean();
            int n = in.readInt();
            for (int i = 0; i < n && i < 64; i++) {
                String server = in.readUTF();
                boolean up = in.readBoolean();
                int players = in.readInt();
                online.put(server, up);
                counts.put(server, players);
            }
            maintenance = maint;
            statusAt = System.currentTimeMillis();
        } catch (IOException ignored) {
            // mensaje incompleto
        }
    }
}
