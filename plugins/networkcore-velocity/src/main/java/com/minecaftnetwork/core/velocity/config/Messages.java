package com.minecaftnetwork.core.velocity.config;

import java.util.LinkedHashMap;
import java.util.Map;

/** Textos por defecto. Se pueden cambiar en config.json → "messages". */
public final class Messages {

    public static final Map<String, String> DEFAULTS = new LinkedHashMap<>();

    static {
        put("prefix", "<dark_gray>[<gradient:#3fa9f5:#7ee081>MCN</gradient>]</dark_gray> ");
        put("no-permission", "<red>No tienes permiso para hacer eso.");
        put("player-only", "<red>Este comando solo lo pueden usar jugadores.");
        put("player-not-found", "<red>El jugador <white><target></white> no está conectado.");
        put("msg-usage", "<gray>Uso: <yellow>/msg <jugador> <mensaje>");
        put("reply-usage", "<gray>Uso: <yellow>/r <mensaje>");
        put("reply-nobody", "<red>No tienes a nadie a quien responder.");
        put("msg-self", "<red>No puedes enviarte mensajes a ti mismo.");
        put("msg-target-disabled", "<red><target> tiene los mensajes privados desactivados.");
        put("msg-target-ignores", "<red>No puedes enviarle mensajes a <target>.");
        put("msg-you-ignore", "<red>Tienes ignorado a <target>. Usa <yellow>/ignore <target></yellow> para dejar de ignorarlo.");
        put("msg-disabled-self", "<red>Tienes los mensajes privados desactivados. Usa <yellow>/togglemsg</yellow>.");
        put("msgtoggle-on", "<green>Mensajes privados activados.");
        put("msgtoggle-off", "<yellow>Mensajes privados desactivados.");
        put("ignore-usage", "<gray>Uso: <yellow>/ignore <jugador></yellow> <gray>o <yellow>/ignore list");
        put("ignore-added", "<yellow>Ahora ignoras a <white><target></white>.");
        put("ignore-removed", "<green>Ya no ignoras a <white><target></white>.");
        put("ignore-self", "<red>No puedes ignorarte a ti mismo.");
        put("ignore-exempt", "<red>No puedes ignorar a un miembro del staff.");
        put("ignore-list", "<gray>Ignorados: <white><list>");
        put("ignore-list-empty", "<gray>No ignoras a nadie.");
        put("socialspy-on", "<green>SocialSpy activado.");
        put("socialspy-off", "<yellow>SocialSpy desactivado.");
        put("channel-global", "<green>Ahora hablas en el chat <white>GLOBAL</white> (toda la network).");
        put("channel-local", "<green>Ahora hablas en el chat <white>LOCAL</white> (solo <server>).");
        put("channel-local-only", "<yellow>En <server> el chat siempre es local.");
        put("staffchat-on", "<aqua>Chat de staff activado. Todo lo que escribas irá al staff.");
        put("staffchat-off", "<yellow>Chat de staff desactivado.");
        put("spam-cooldown", "<red>Espera un momento antes de enviar otro mensaje.");
        put("spam-flood", "<red>Estás enviando mensajes demasiado rápido. Espera unos segundos.");
        put("spam-repeat", "<red>No repitas el mismo mensaje.");
        put("spam-link", "<red>No se permiten enlaces en el chat.");
        put("spam-word", "<red>Tu mensaje contiene palabras no permitidas.");
        put("punish-need-duration", "<red>Debes indicar una duración. Tu máximo es <white><max></white>. Ejemplo: <yellow>/<command> <target> 1d motivo");
        put("punish-too-long", "<red>La duración máxima que puedes aplicar es <white><max></white>.");
        put("punish-not-allowed", "<red>Tu rango no puede usar <white>/<command></white>.");
        put("punish-higher-rank", "<red>No puedes sancionar a alguien de rango igual o superior al tuyo.");
        put("conn-too-fast", "<red>Demasiados intentos de conexión.<newline><gray>Espera unos segundos e intenta de nuevo.");
        put("conn-too-many-accounts", "<red>Hay demasiadas cuentas conectadas desde tu red.");
        put("reload-ok", "<green>NetworkCore recargado.");
        put("ranks-start", "<yellow>Aplicando rangos desde ranks.txt...");
        put("ranks-done", "<green>Rangos aplicados: <white><count></white> comandos ejecutados.");
        put("ranks-missing", "<red>No existe plugins/networkcore/ranks.txt");
    }

    private static void put(String key, String value) {
        DEFAULTS.put(key, value);
    }

    private Messages() {}
}
