package com.minecaftnetwork.core.velocity.config;

import java.util.LinkedHashMap;
import java.util.Map;

/** Textos por defecto. Se pueden cambiar en config.json → "messages". */
public final class Messages {

    public static final Map<String, String> DEFAULTS = new LinkedHashMap<>();

    static {
        put("prefix", "<dark_gray>[<color:#4A8B5C>❀</color> <color:#7EB8D4>Botánica</color>]</dark_gray> ");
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
        put("punish-no-ip", "<red>Tu rango no puede aplicar sanciones por IP.");
        put("punish-too-long", "<red>La duración máxima que puedes aplicar es <white><max></white>.");
        put("punish-not-allowed", "<red>Tu rango no puede usar <white>/<command></white>.");
        put("punish-higher-rank", "<red>No puedes sancionar a alguien de rango igual o superior al tuyo.");
        put("conn-too-fast", "<red>Demasiados intentos de conexión.<newline><gray>Espera unos segundos e intenta de nuevo.");
        put("conn-too-many-accounts", "<red>Hay demasiadas cuentas conectadas desde tu red.");
        put("mod-disabled", "<red>La moderación no está disponible: no hay conexión con la base de datos.");
        put("mod-usage", "<gray>Uso: <yellow>/<command> <jugador> [-s] [duración] [motivo]</yellow> <gray>(duración: 30m, 12h, 7d, perm)");
        put("mod-usage-simple", "<gray>Uso: <yellow>/<command> <jugador> [-s] [motivo]");
        put("mod-usage-player", "<gray>Uso: <yellow>/<command> <jugador>");
        put("mod-usage-id", "<gray>Uso: <yellow>/<command> <id>");
        put("mod-unknown-player", "<red><target> nunca ha entrado a la network.");
        put("mod-db-error", "<red>Error de base de datos. Revisa la consola del proxy.");
        put("mod-self", "<red>No puedes sancionarte a ti mismo.");
        put("mod-already-banned", "<red><target> ya tiene un ban activo (#<id>).");
        put("mod-already-muted", "<red><target> ya tiene un mute activo (#<id>).");
        put("mod-not-banned", "<red><target> no tiene bans activos.");
        put("mod-not-muted", "<red><target> no tiene mutes activos.");
        put("mod-not-found-id", "<red>No hay una sanción activa con ese número.");
        put("mod-no-ip", "<red>No se conoce la IP de <target>.");
        put("silent-tag", "<gray>[silencioso] ");
        put("ban-announce", "<red><target></red> <gray>fue baneado por <white><operator></white> <gray>(<white><duration></white>): <white><reason></white> <dark_gray>#<id>");
        put("ipban-announce", "<red><target></red> <gray>fue baneado por IP por <white><operator></white> <gray>(<white><duration></white>): <white><reason></white> <dark_gray>#<id>");
        put("mute-announce", "<gold><target></gold> <gray>fue silenciado por <white><operator></white> <gray>(<white><duration></white>): <white><reason></white> <dark_gray>#<id>");
        put("ipmute-announce", "<gold><target></gold> <gray>fue silenciado por IP por <white><operator></white> <gray>(<white><duration></white>): <white><reason></white> <dark_gray>#<id>");
        put("warn-announce", "<yellow><target></yellow> <gray>recibió una advertencia de <white><operator></white>: <white><reason></white> <dark_gray>#<id>");
        put("kick-announce", "<yellow><target></yellow> <gray>fue expulsado por <white><operator></white>: <white><reason></white>");
        put("unban-announce", "<green><target></green> <gray>fue desbaneado por <white><operator></white>.");
        put("unmute-announce", "<green><target></green> <gray>ya no está silenciado (<white><operator></white>).");
        put("unwarn-announce", "<green>Advertencia #<id></green> <gray>retirada por <white><operator></white>.");
        put("warn-received", "<red><bold>ADVERTENCIA</bold></red> <gray>de <white><operator></white>: <white><reason></white><newline><gray>Tienes <white><count></white> advertencias activas.");
        put("kick-screen", "<red><bold>Fuiste expulsado</bold></red><newline><newline><gray>Motivo: <white><reason></white><newline><gray>Por: <white><operator></white>");
        put("ban-screen-permanent", "<red><bold>Estás baneado permanentemente</bold></red><newline><newline><gray>Motivo: <white><reason></white><newline><gray>Por: <white><operator></white> <dark_gray>#<id></dark_gray><newline><newline><gray>Apelaciones: <aqua><discord>");
        put("ban-screen-temporary", "<red><bold>Estás baneado</bold></red><newline><newline><gray>Motivo: <white><reason></white><newline><gray>Termina en: <white><remaining></white><newline><gray>Por: <white><operator></white> <dark_gray>#<id></dark_gray><newline><newline><gray>Apelaciones: <aqua><discord>");
        put("muted-permanent", "<red>Estás silenciado permanentemente. Motivo: <white><reason>");
        put("muted-temporary", "<red>Estás silenciado por <white><remaining></white>. Motivo: <white><reason>");
        put("history-header", "<gold>Historial de <white><target></white> <gray>(<count>)");
        put("history-line", "<dark_gray>#<id></dark_gray> <type> <gray><date></gray> <white><reason></white> <gray>por <operator> <dark_gray>(<status>)");
        put("history-empty", "<gray><target> no tiene sanciones.");
        put("check-line", "<gold><target></gold><gray>: ban <white><ban></white> <dark_gray>|</dark_gray> <gray>mute <white><mute></white> <dark_gray>|</dark_gray> <gray>advertencias activas <white><warns></white> <dark_gray>|</dark_gray> <gray>plataforma <white><platform>");
        put("list-header", "<gold><title> activos <gray>(<count>)");
        put("list-line", "<dark_gray>#<id></dark_gray> <white><target></white> <gray><remaining> · <reason>");
        put("alts-header", "<gold>Cuentas que comparten IP con <white><target></white><gray>:");
        put("alts-line", "<gray>- <white><name></white> <gray>(<platform>, visto <date>) <status>");
        put("alts-empty", "<gray>No se encontraron otras cuentas de <target>.");
        put("hub-connecting", "<gray>Volviendo al lobby...");
        put("hub-failed", "<red>No se pudo conectar al lobby. Inténtalo de nuevo en unos segundos.");
        put("hub-missing", "<red>El servidor <white><server></white> no existe en velocity.toml.");
        put("online-header", "<gray>Hay <color:#4A8B5C><count></color> jugadores en la network:");
        put("online-line", "<dark_gray> ▍</dark_gray><white><server></white> <dark_gray>(<color:#4A8B5C><count></color>)</dark_gray><gray>: <players>");
        put("online-line-offline", "<dark_gray> ▍</dark_gray><white><server></white> <red>apagado");
        put("ping-self", "<gray>Tu ping: ");
        put("ping-other", "<gray>Ping de <white><target></white>: ");
        put("maintenance-kick", "<gradient:#7EB8D4:#4A8B5C><bold>BOTÁNICA NETWORK</bold></gradient><newline><newline><red>Estamos en mantenimiento.</red><newline><gray>Volvemos pronto. Novedades en <color:#7B5EA7><discord>");
        put("maintenance-on", "<red>Mantenimiento ACTIVADO.</red> <gray>Expulsados: <white><count></white>. Solo entra quien tenga networkcore.maintenance.bypass.");
        put("maintenance-off", "<green>Mantenimiento DESACTIVADO. La network está abierta.");
        put("maintenance-already-on", "<yellow>El mantenimiento ya estaba activado.");
        put("maintenance-already-off", "<yellow>El mantenimiento ya estaba desactivado.");
        put("maintenance-status-on", "<red>La network está en mantenimiento</red> <gray>(activado por <white><by></white>). <yellow>/mantenimiento off</yellow> <gray>para abrirla.");
        put("maintenance-status-off", "<green>La network está abierta.</green> <yellow>/mantenimiento on</yellow> <gray>para cerrarla.");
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
