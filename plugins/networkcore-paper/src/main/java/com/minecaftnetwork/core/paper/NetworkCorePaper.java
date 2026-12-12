package com.minecaftnetwork.core.paper;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;

/**
 * Lado Paper de NetworkCore:
 * - Envía cada mensaje de chat al proxy (canal mcn:chat) y cancela el chat local, así no hay duplicados. Detrás va el
 *   título elegido con /titulo (vacío si no hay); un proxy viejo lo ignora.
 * - Quita los mensajes de entrada/salida del servidor.
 * - Oculta a los jugadores los comandos que enseñan mucha información (/?, /help, /plugins, /version...).
 * - Registra placeholders %mcn_...% para la scoreboard (si PlaceholderAPI está instalado).
 */
public final class NetworkCorePaper extends JavaPlugin implements Listener {

    public static final String CHAT_CHANNEL = "mcn:chat";
    /** Lo escribe NetworkSurvival (/titulo); se manda al proxy con cada mensaje. */
    private static final NamespacedKey TITLE_KEY = new NamespacedKey("networksurvival", "chat-title");

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getServer().getMessenger().registerOutgoingPluginChannel(this, CHAT_CHANNEL);
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getPluginManager().registerEvents(new CommandShield(this), this);
        // Bloqueo de quien no inició sesión en la network (lo manda el proxy por mcn:auth).
        AuthLock authLock = new AuthLock(this);
        getServer().getMessenger().registerIncomingPluginChannel(this, AuthLock.CHANNEL, authLock);
        getServer().getPluginManager().registerEvents(authLock, this);

        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            new NetworkPlaceholders(this).register();
            getLogger().info("Placeholders %mcn_...% registrados.");
        } else {
            getLogger().warning("PlaceholderAPI no está instalado: la scoreboard no tendrá datos de este servidor.");
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        if (!getConfig().getBoolean("forward-chat", true)) {
            return;
        }
        event.setCancelled(true);
        Player player = event.getPlayer();
        String message = PlainTextComponentSerializer.plainText().serialize(event.originalMessage());
        Bukkit.getScheduler().runTask(this, () -> {
            if (!player.isOnline()) {
                return;
            }
            // Título que el jugador eligió con /titulo en NetworkSurvival (PDC); vacío si no hay.
            String title = player.getPersistentDataContainer().getOrDefault(TITLE_KEY, PersistentDataType.STRING, "");
            byte[] data;
            try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                 DataOutputStream out = new DataOutputStream(bytes)) {
                out.writeUTF(message);
                out.writeUTF(title.length() > 120 ? "" : title);
                out.flush();
                data = bytes.toByteArray();
            } catch (IOException e) {
                return;
            }
            player.sendPluginMessage(this, CHAT_CHANNEL, data);
        });
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onJoin(PlayerJoinEvent event) {
        if (getConfig().getBoolean("hide-join-quit-messages", true)) {
            event.joinMessage(null);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onQuit(PlayerQuitEvent event) {
        if (getConfig().getBoolean("hide-join-quit-messages", true)) {
            event.quitMessage(null);
        }
    }
}
