package com.minecaftnetwork.core.velocity.data;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Preferencias guardadas de un jugador. */
public final class PlayerSettings {
    public Set<UUID> ignored = new HashSet<>();
    public boolean socialSpy = false;
    public boolean messagesDisabled = false;
    /** "global" o "local". Null = canal por defecto. */
    public String channel = null;
    public String lastName = "";
    /** No recibir solicitudes de amistad (/amigos toggle). */
    public boolean friendRequestsOff = false;
}
