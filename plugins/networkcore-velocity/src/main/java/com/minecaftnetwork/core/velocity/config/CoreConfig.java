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
    public ServerList serverList = new ServerList();
    public Hub hub = new Hub();
    public Social social = new Social();
    public ResourcePack resourcePack = new ResourcePack();
    public Badges badges = new Badges();
    public Reports reports = new Reports();
    public Auth auth = new Auth();
    public List<InfoCommand> infoCommands = InfoCommand.defaults();
    /**
     * Comandos de información que se dejan pasar al servidor donde está el jugador, porque ese servidor tiene su propio
     * comando con el mismo nombre (en el Survival, /tienda y /shop abren el Mercado).
     */
    public Map<String, List<String>> backendCommands = new LinkedHashMap<>(Map.of(
            "survival", new ArrayList<>(List.of("tienda", "shop"))));
    public Map<String, String> messages = new LinkedHashMap<>();

    public static final class Network {
        public String name = "BOTANIC NETWORK";
        public String ip = "play.botanicanetwork.online";
        public String discord = "discord.gg/botanica";
        public String website = "botanicanetwork.online";
        public String store = "botanicanetwork.online/tienda";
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
        public List<String> allowedDomains = new ArrayList<>(List.of("botanicanetwork.online", "discord.gg", "youtube.com", "youtu.be"));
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
                "<bold><color:#7EB8D4>  BOTANIC</color></bold> <color:#F5F0E6>NETWORK</color>",
                "<color:#F5F0E6>  Bienvenido al jardín, <color:#F4C430><name></color>.",
                "<gray><italic>  Botanic Network — donde la infancia nunca se fue del todo.</italic>",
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

    /** Lista de servidores del juego (MOTD, máximo de jugadores y texto al pasar el ratón). */
    public static final class ServerList {
        public boolean enabled = true;
        public String line1 = "<gradient:#7EB8D4:#4A8B5C><bold>BOTANIC NETWORK</bold></gradient> <dark_gray>»</dark_gray> <gray>Java y Bedrock";
        /** Segunda línea: se elige una al azar en cada ping. */
        public List<String> line2 = new ArrayList<>(List.of(
                "<color:#F4C430>☀ Survival</color> <dark_gray>·</dark_gray> <color:#7EB8D4>SkyWars</color> <dark_gray>·</dark_gray> <color:#7B5EA7>Parkour</color>",
                "<color:#F5F0E6><italic>Crece, cae, vuelve a subir.</italic></color>",
                "<color:#7B5EA7>Únete al Discord:</color> <white><discord>"));
        public String maintenanceLine1 = "<gradient:#7EB8D4:#4A8B5C><bold>BOTANIC NETWORK</bold></gradient> <dark_gray>»</dark_gray> <red>En mantenimiento";
        public String maintenanceLine2 = "<gray>Volvemos pronto. Novedades en <color:#7B5EA7><discord>";
        /** Texto rojo que se ve en lugar del número de jugadores durante el mantenimiento. */
        public String maintenanceVersion = "§cMantenimiento";
        /** 0 = deja el valor de velocity.toml. */
        public int maxPlayers = 0;
        /** Líneas al pasar el ratón por el número de jugadores (código §). <servers> = una línea por modalidad. */
        public List<String> hover = new ArrayList<>(List.of(
                "§b§lBOTANIC NETWORK",
                "§7",
                "<servers>",
                "§7",
                "§eplay.botanicanetwork.online"));
        public String hoverServerOnline = "§7<name>: §a<count> §7jugando";
        public String hoverServerOffline = "§7<name>: §capagado";
    }

    /** /hub y /lobby. */
    public static final class Hub {
        public String server = "lobby";
        /** Servidores que cuentan como lobby (ahí /lobby y /hub los atiende el propio lobby). */
        public List<String> lobbyServers = new ArrayList<>(List.of("lobby"));
    }

    /** Comandos de información: /discord, /web, /tienda, /reglas, /ayuda. Se pueden añadir más. */
    public static final class InfoCommand {
        public String name;
        public List<String> aliases = new ArrayList<>();
        public List<String> lines = new ArrayList<>();

        public InfoCommand() {}

        InfoCommand(String name, List<String> aliases, List<String> lines) {
            this.name = name;
            this.aliases = new ArrayList<>(aliases);
            this.lines = new ArrayList<>(lines);
        }

        static List<InfoCommand> defaults() {
            String bar = "<dark_gray><strikethrough>                                        </strikethrough>";
            return new ArrayList<>(List.of(
                    new InfoCommand("discord", List.of("dc"), List.of(bar,
                            "<color:#7B5EA7><bold>DISCORD</bold></color> <gray>de Botanic Network",
                            "<gray>Anuncios, soporte, eventos y apelaciones.",
                            "<click:open_url:'https://<discord>'><hover:show_text:'<gray>Abrir en el navegador'><color:#7B5EA7><underlined><discord></underlined></color></hover></click>",
                            bar)),
                    new InfoCommand("web", List.of("website", "pagina"), List.of(bar,
                            "<color:#7EB8D4><bold>WEB</bold></color> <gray>de Botanic Network",
                            "<click:open_url:'https://<website>'><hover:show_text:'<gray>Abrir en el navegador'><color:#7EB8D4><underlined><website></underlined></color></hover></click>",
                            bar)),
                    new InfoCommand("tienda", List.of("store", "shop"), List.of(bar,
                            "<color:#F4C430><bold>TIENDA</bold></color> <gray>de Botanic Network",
                            "<gray>Rangos y ventajas cosméticas para apoyar al servidor.",
                            "<click:open_url:'https://<store>'><hover:show_text:'<gray>Abrir en el navegador'><color:#F4C430><underlined><store></underlined></color></hover></click>",
                            bar)),
                    new InfoCommand("reglas", List.of("rules", "normas"), List.of(bar,
                            "<color:#4A8B5C><bold>REGLAS</bold></color> <gray>de Botanic Network",
                            "<white>1.</white> <gray>Respeta a todos. Nada de insultos ni acoso.",
                            "<white>2.</white> <gray>Prohibidos los hacks, macros y mods con ventaja.",
                            "<white>3.</white> <gray>No hagas spam ni publicidad de otros servidores.",
                            "<white>4.</white> <gray>No abuses de errores: repórtalos al staff.",
                            "<white>5.</white> <gray>El staff tiene la última palabra. Apelaciones en <color:#7B5EA7><discord>",
                            bar)),
                    new InfoCommand("ayuda", List.of("comandos"), List.of(bar,
                            "<color:#7EB8D4><bold>AYUDA</bold></color> <gray>de Botanic Network",
                            "<yellow>/lobby</yellow> <gray>volver al lobby  <dark_gray>·</dark_gray>  <yellow>/online</yellow> <gray>quién está conectado",
                            "<yellow>/msg</yellow> <gray>mensaje privado  <dark_gray>·</dark_gray>  <yellow>/r</yellow> <gray>responder",
                            "<yellow>/global</yellow> <gray>o</gray> <yellow>/local</yellow> <gray>canal de chat  <dark_gray>·</dark_gray>  <yellow>/ping</yellow> <gray>tu conexión",
                            "<yellow>/discord</yellow> <dark_gray>·</dark_gray> <yellow>/web</yellow> <dark_gray>·</dark_gray> <yellow>/tienda</yellow> <dark_gray>·</dark_gray> <yellow>/reglas",
                            "<yellow>/sb</yellow> <gray>oculta el scoreboard  <dark_gray>·</dark_gray>  <yellow>/barra</yellow> <gray>oculta la barra de arriba",
                            bar))));
        }
    }

    /** Amigos y party. */
    public static final class Social {
        public int maxFriends = 100;
        /** Segundos que dura una solicitud de amistad. */
        public int friendRequestSeconds = 300;
        /** Avisar a los amigos cuando alguien entra o sale de la network. */
        public boolean friendJoinNotify = true;
        public int partyMaxSize = 8;
        public int partyInviteSeconds = 60;
        /** Cuando el líder entra a un modo (que no sea un lobby), la party lo sigue. */
        public boolean partyFollowLeader = true;
    }

    /**
     * Cuentas de la network: /register, /login y /premium. El proxy va en online-mode = false; los premium que
     * usan /premium (y los que ya jugaban cuando la network era solo premium) entran verificados por Mojang sin
     * contraseña. Bedrock (Floodgate) nunca pide contraseña. Si se apaga, hay que volver a poner
     * online-mode = true en velocity.toml.
     */
    public static final class Auth {
        public boolean enabled = true;
        /** Servidores donde puede estar alguien que todavía no inició sesión (queda quieto y a ciegas). */
        public List<String> authServers = new ArrayList<>(List.of("lobby"));
        /** Segundos para iniciar sesión o registrarse antes de que lo saque. */
        public int loginTimeoutSeconds = 90;
        /** Contraseñas incorrectas seguidas antes de sacarlo. */
        public int maxAttempts = 5;
        /** Contraseñas incorrectas desde una misma IP (cualquier cuenta) antes de bloquear esa IP un rato. */
        public int ipMaxFailures = 10;
        public int ipBlockMinutes = 15;
        /** Cuentas que se pueden registrar desde una misma IP (0 = sin límite). Las IP de tu casa no cuentan. */
        public int maxAccountsPerIp = 3;
        public boolean exemptLocalAddresses = true;
        public int minPasswordLength = 8;
        public int maxPasswordLength = 64;
        /** Coste del hash PBKDF2-SHA256. Subirlo re-hashea solo al iniciar sesión. */
        public int hashIterations = 600_000;
        /**
         * Minutos que se recuerda la sesión: si vuelve a entrar desde la misma IP dentro de ese tiempo, no se le
         * pide la contraseña. 0 = siempre la pide (lo más seguro).
         */
        public int sessionMinutes = 0;
        /**
         * Si un nombre nuevo es de una cuenta original que ya tenía cuenta premium aquí con otro nombre (cambió de
         * nombre en Mojang), se reconoce y conserva sus datos. Consulta la API de Mojang al entrar con un nombre nuevo.
         */
        public boolean detectPremiumRenames = true;
        /** Comandos que se pueden usar sin haber iniciado sesión. */
        public List<String> allowedCommands = new ArrayList<>(List.of(
                "login", "log", "iniciar", "register", "reg", "registrar", "registrarse"));
    }

    /** /reportar para jugadores y /reportes para el staff (networkcore.staff). */
    public static final class Reports {
        public boolean enabled = true;
        /** Segundos entre dos reportes del mismo jugador (el staff no tiene espera). */
        public int cooldownSeconds = 60;
        public int maxReasonLength = 100;
        /** Motivos que salen como botones (Java) o en el formulario (Bedrock). También se puede escribir otro. */
        public List<String> reasons = new ArrayList<>(List.of(
                "Hacks", "Lenguaje ofensivo", "Spam", "Molestar a otros", "Nombre o skin inapropiada", "Otro"));
    }

    /** Paquete de recursos opcional (solo Java) con las insignias de rango. Se ofrece al entrar a la network. */
    public static final class ResourcePack {
        public boolean enabled = true;
        /** Enlace directo al zip. El proxy lo descarga al arrancar (y con /networkcore reload) para calcular su SHA-1. */
        public String url = "https://raw.githubusercontent.com/stimpys-cm/minecaftnetwork/claude/project-thread-nhqfjs/resourcepack/botanica-pack.zip";
        /** true: quien lo rechace no puede jugar. Por defecto es opcional. */
        public boolean force = false;
        public String prompt = "<color:#7EB8D4><bold>Botanic Network</bold></color><newline><gray>Insignias de rango y texturas de las herramientas, esencias y accesorios. Es opcional y pesa unos 30 KB.";
    }

    /** Insignias de rango en el chat para quien tiene el paquete cargado. Los demás (y Bedrock) ven el prefijo de texto. */
    public static final class Badges {
        public boolean enabled = true;
        /** Fuente del paquete donde están las insignias. */
        public String font = "mcn:badges";
        /** Grupo principal de LuckPerms y su carácter en la fuente (ver tools/resourcepack/build_pack.py). */
        public Map<String, String> glyphs = defaultGlyphs();

        private static Map<String, String> defaultGlyphs() {
            Map<String, String> m = new LinkedHashMap<>();
            String[] groups = {"owner", "admin", "moderator", "helper", "youtuber", "mvpplus", "mvp", "vip", "default", "bot"};
            for (int i = 0; i < groups.length; i++) {
                m.put(groups[i], String.valueOf((char) (0xE100 + i)));
            }
            return m;
        }
    }
}
