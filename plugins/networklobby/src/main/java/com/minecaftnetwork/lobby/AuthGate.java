package com.minecaftnetwork.lobby;

import org.bukkit.entity.Player;

/**
 * Quien todavía no inició sesión en la network (/login en el proxy) lo marca NetworkCore-Paper con este metadato.
 * NetworkCore-Paper ya cancela sus acciones, pero varios listeners del lobby no miran si el evento se canceló:
 * por eso también lo revisan aquí y no hacen nada.
 */
final class AuthGate {

    static final String METADATA = "mcn-auth-locked";

    private AuthGate() {}

    static boolean locked(Player p) {
        return p != null && p.hasMetadata(METADATA);
    }
}
