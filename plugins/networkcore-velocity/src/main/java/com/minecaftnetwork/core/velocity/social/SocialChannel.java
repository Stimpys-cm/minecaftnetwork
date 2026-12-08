package com.minecaftnetwork.core.velocity.social;

import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;

/**
 * Canal mcn:social: el lobby pide abrir amigos o party desde el perfil (Java y Bedrock).
 * Solo se aceptan mensajes que vienen de un servidor, nunca de un cliente.
 */
public final class SocialChannel {

    public static final MinecraftChannelIdentifier CHANNEL = MinecraftChannelIdentifier.create("mcn", "social");

    private final Friends friends;
    private final Parties parties;

    public SocialChannel(Friends friends, Parties parties) {
        this.friends = friends;
        this.parties = parties;
    }

    @Subscribe
    public void onMessage(PluginMessageEvent e) {
        if (!e.getIdentifier().equals(CHANNEL)) {
            return;
        }
        e.setResult(PluginMessageEvent.ForwardResult.handled());
        if (!(e.getSource() instanceof ServerConnection conn)) {
            return;
        }
        Player p = conn.getPlayer();
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(e.getData()))) {
            if (in.readByte() != 1) {
                return;
            }
            switch (in.readUTF()) {
                case "friends" -> friends.open(p, 1);
                case "party" -> parties.open(p);
                default -> { }
            }
        } catch (IOException ignored) {
            // mensaje mal formado: se ignora
        }
    }
}
