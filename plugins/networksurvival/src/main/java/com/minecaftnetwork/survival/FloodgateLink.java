package com.minecaftnetwork.survival;

import java.util.UUID;
import org.geysermc.floodgate.api.FloodgateApi;
import org.geysermc.floodgate.api.player.FloodgatePlayer;

/** Cuenta Java vinculada a un jugador de Bedrock (Floodgate). Solo se carga si Floodgate está instalado. */
final class FloodgateLink {

    private FloodgateLink() {}

    /** UUID de Java vinculado, o null si no está vinculado. */
    static UUID javaUuid(UUID bedrock) {
        FloodgatePlayer fp = FloodgateApi.getInstance().getPlayer(bedrock);
        if (fp == null || !fp.isLinked() || fp.getLinkedPlayer() == null) {
            return null;
        }
        return fp.getLinkedPlayer().getJavaUniqueId();
    }
}
