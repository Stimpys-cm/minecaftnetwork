package com.minecaftnetwork.core.velocity.config;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Configuración de NetworkCore (plugins/networkcore/config.json).
 * Los textos usan MiniMessage. Los campos con valor por defecto se usan si faltan en el archivo.
 */
public final class CoreConfig {

    public Network network = new Network();
    public Chat chat = new Chat();
    public AntiSpam antiSpam = new AntiSpam();
    public PrivateMessages privateMessages = new PrivateMessages();
    public JoinQuit joinQuit = new JoinQuit();
    public Announcements announcements = new Announcements();
    public Moderation moderation = new Moderation();
    public ConnectionGuard connectionGuard = new ConnectionGuard();
    public Map<String, String> messages = new LinkedHashMap<>();

    public static final class Network {
        public String name = "BOTÁNICA NETWORK";
        public String ip = "play.botanicanetwork.com";
        public String discord = "discord.gg/botanica";
        public String website = "botanicanetwork.com";
        /** Nombre bonito de cada servidor de Velocity. */
        public Map<String, String> serverNames = new LinkedHashMap<>(Map.of(
                "lobby", "Lobby", "survival", "Survival", "skywars", "SkyWars"));
    }

    public static final class Chat {
        /** Canal por defecto al entrar: "global" o "local". */
        public String defaultChannel = "global";
        /** Servidores donde el chat siempre es local (por ejemplo, partidas). */
        public List<String> localOnlyServers = new ArrayList<>();
        public String globalFormat = "<dark_gray>[<gray><server></gray>]</dark_gray> <prefix><name> <dark_gray>»</dark_gray> <message>";
        public String localFormat = "<prefix><name> <dark_gray>»</dark_gray> <message>";
        public String staffFormat = "<dark_aqua>[STAFF]</dark_aqua> <dark_gray>[<gray><server></gray>]</dark_gray> <prefix><name> <dark_gray>»</dark_gray> <aqua><message>";
        public String messageColor = "<white>";
        public String nameHover = "<gray>Rango: <rank></gray><newline><gray>Servidor: <white><server></white></gray><newline><newline><yellow>Clic para enviarle un mensaje privado";
        public boolean mentionsEnabled = true;
        public String mentionActionBar = "<yellow><sender> <white>te mencionó en el chat";
    }

    public static final class AntiSpam {
        public long cooldownMillis = 1500;
        public int floodMaxMessages = 5;
        public long floodWindowMillis = 8000;
        public long repeatWindowMillis = 30000;
        public int capsMinLetters = 8;
        public double capsMaxRatio = 0.7;
        public int maxRepeatedChars = 4;
        public boolean blockLinks = true;
        public List<String> allowedDomains = new ArrayList<>(List.of("botanicanetwork.com", "discord.gg", "youtube.com", "youtu.be"));
        public List<String> blockedWords = new ArrayList<>();
    }

    public static final class PrivateMessages {
        public String toSender = "<dark_gray>[<light_purple>Tú</light_purple> <dark_gray>→</dark_gray> <prefix><name><dark_gray>]</dark_gray> <white><message>";
        public String toReceiver = "<dark_gray>[<prefix><name> <dark_gray>→</dark_gray> <light_purple>Tú</light_purple><dark_gray>]</dark_gray> <white><message>";
        public String socialSpy = "<dark_gray>[<red>SPY</red>]</dark_gray> <gray><sender> → <receiver>: <white><message>";
    }

    public static final class JoinQuit {
        public boolean enabled = true;
        public String join = "<dark_gray>[<color:#4A8B5C>❀</color>]</dark_gray> <prefix><name> <gray>llegó al jardín";
        public String quit = "<dark_gray>[<color:#7B5EA7>❀</color>]</dark_gray> <prefix><name> <gray>se fue de vez en cuando";
        public List<String> welcome = new ArrayList<>(List.of(
                "",
                "<bold><color:#7EB8D4>  BOTÁNICA</color></bold> <color:#F5F0E6>NETWORK</color>",
                "<color:#F5F0E6>  Bienvenido al jardín, <color:#F4C430><name></color>.",
                "<gray><italic>  Botánica Network — donde la infancia nunca se fue del todo.</italic>",
                "<gray>  Discord: <color:#7B5EA7><discord></color>  <dark_gray>|</dark_gray>  Web: <color:#7EB8D4><website></color>",
                ""));
    }

    public static final class Announcements {
        public boolean enabled = true;
        public int intervalSeconds = 300;
        public String prefix = "<dark_gray>[<color:#F4C430>☀</color>]</dark_gray> ";
        public List<String> messages = new ArrayList<>(List.of(
                "<color:#F5F0E6><italic>Crece, cae, vuelve a subir.</italic> <gray>Prueba el parkour del lobby.",
                "<gray>De vez en cuando aparece alguien que se queda. Únete al Discord: <color:#7B5EA7><discord></color>",
                "<gray>Visita nuestra web: <color:#7EB8D4><website></color>",
                "<gray>Usa <yellow>/local</yellow> para hablar solo en tu servidor y <yellow>/global</yellow> para toda la network.",
                "<gray>¿Problemas con un jugador? Avisa al staff en el chat o en Discord."));
    }

    public static final class Moderation {
        /**
         * Límites de duración por permiso, del más alto al más bajo. El primero que tenga el staff se aplica.
         * Quien tiene networkcore.punish.unlimited no tiene límite. "0" = no puede aplicar ese tipo.
         */
        public List<Limit> limits = new ArrayList<>(List.of(
                new Limit("networkcore.punish.limit.moderator", "30d", "30d"),
                new Limit("networkcore.punish.limit.helper", "0", "1d")));
        /** Anunciar a todos los jugadores las sanciones no silenciosas (-s). El staff siempre se entera. */
        public boolean broadcastPunishments = true;
        /** Comandos bloqueados a jugadores silenciados (sin barra). */
        public List<String> mutedBlockedCommands = new ArrayList<>(List.of(
                "msg", "tell", "w", "whisper", "reply", "r", "global", "g", "local", "l", "me", "say",
                "mail", "m", "t", "pm", "emsg", "etell", "ewhisper", "er", "ereply", "nick", "broadcast"));
        /** Registrar en logs/staff-actions.log los comandos que ejecuta el staff. */
        public boolean logStaffCommands = true;
    }

    public static final class Limit {
        public String permission;
        /** Duración máxima de ban (ej. 7d). "0" significa que no puede banear. */
        public String maxBan;
        public String maxMute;

        public Limit() {}

        public Limit(String permission, String maxBan, String maxMute) {
            this.permission = permission;
            this.maxBan = maxBan;
            this.maxMute = maxMute;
        }
    }

    public static final class ConnectionGuard {
        public boolean enabled = true;
        public int maxLoginsPerIp = 4;
        public long loginWindowMillis = 30000;
        public int maxAccountsPerIp = 3;
        public boolean exemptLocalAddresses = true;
    }
}
