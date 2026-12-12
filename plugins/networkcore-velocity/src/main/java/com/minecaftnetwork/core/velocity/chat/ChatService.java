package com.minecaftnetwork.core.velocity.chat;

import com.minecaftnetwork.core.velocity.config.ConfigManager;
import com.minecaftnetwork.core.velocity.config.CoreConfig;
import com.minecaftnetwork.core.velocity.data.PlayerDataStore;
import com.minecaftnetwork.core.velocity.data.PlayerSettings;
import com.minecaftnetwork.core.velocity.util.Ranks;
import com.minecaftnetwork.core.velocity.util.Text;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import net.kyori.adventure.key.InvalidKeyException;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextReplacementConfig;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.slf4j.Logger;

import java.util.Collection;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/** Entrega de chat global, local y de staff, mensajes privados y menciones. */
public final class ChatService {

    public static final String PERM_COLOR = "networkcore.chat.color";
    public static final String PERM_STAFF = "networkcore.staffchat";
    public static final String PERM_SOCIALSPY = "networkcore.socialspy";
    public static final String PERM_MSG_BYPASS = "networkcore.msg.bypass";
    public static final String PERM_IGNORE_EXEMPT = "networkcore.ignore.exempt";

    private final ProxyServer proxy;
    private final Logger logger;
    private final ConfigManager configs;
    private final PlayerDataStore store;
    private final SpamGuard spam;
    private final Ranks ranks;
    private final Map<UUID, UUID> replyTo = new ConcurrentHashMap<>();
    private final Set<UUID> staffChatToggled = ConcurrentHashMap.newKeySet();
    /** Título elegido en el servidor (llega con cada mensaje de chat), y de qué servidor vino. */
    private record ChatTitle(String server, Component title) {}
    private final Map<UUID, ChatTitle> titles = new ConcurrentHashMap<>();
    /** Solo colores y estilos: el título viene de un servidor, pero sin clics ni hovers por si acaso. */
    private static final net.kyori.adventure.text.minimessage.MiniMessage TITLE_MM = net.kyori.adventure.text.minimessage.MiniMessage.builder()
            .tags(TagResolver.resolver(
                    net.kyori.adventure.text.minimessage.tag.standard.StandardTags.color(),
                    net.kyori.adventure.text.minimessage.tag.standard.StandardTags.decorations(),
                    net.kyori.adventure.text.minimessage.tag.standard.StandardTags.gradient(),
                    net.kyori.adventure.text.minimessage.tag.standard.StandardTags.rainbow(),
                    net.kyori.adventure.text.minimessage.tag.standard.StandardTags.reset()))
            .build();
    private java.util.function.Predicate<Player> muteCheck = p -> false;
    private java.util.function.Predicate<Player> packCheck = p -> false;

    public ChatService(ProxyServer proxy, Logger logger, ConfigManager configs, PlayerDataStore store,
                       SpamGuard spam, Ranks ranks) {
        this.proxy = proxy;
        this.logger = logger;
        this.configs = configs;
        this.store = store;
        this.spam = spam;
        this.ranks = ranks;
    }

    /** La moderación indica aquí si un jugador está silenciado (devuelve true y ya avisó al jugador). */
    public void setMuteCheck(java.util.function.Predicate<Player> check) {
        this.muteCheck = check == null ? p -> false : check;
    }

    /** El paquete de recursos indica aquí quién lo tiene cargado (para mostrarle las insignias). */
    public void setPackCheck(java.util.function.Predicate<Player> check) {
        this.packCheck = check == null ? p -> false : check;
    }

    /** true si está silenciado (y ya se le avisó). Lo usa el chat de party. */
    public boolean muted(Player p) {
        return muteCheck.test(p);
    }

    private CoreConfig cfg() {
        return configs.get();
    }

    // ------------------------------------------------------------------ mensajes de sistema

    public Component msg(String key, String... pairs) {
        String template = cfg().messages.getOrDefault(key, key);
        return Text.MM.deserialize(cfg().messages.getOrDefault("prefix", "") + template, Text.unparsed(pairs));
    }

    /** Texto de un mensaje sin el prefijo ni placeholders. */
    public String rawMessage(String key) {
        return cfg().messages.getOrDefault(key, key);
    }

    public void send(CommandSource to, String key, String... pairs) {
        to.sendMessage(msg(key, pairs));
    }

    public String serverName(Player p) {
        return p.getCurrentServer().map(s -> s.getServerInfo().getName()).orElse("?");
    }

    public String prettyServer(String server) {
        return cfg().network.serverNames.getOrDefault(server, server);
    }

    /** Placeholders comunes: <prefix>, <name>, <server>, <rank>, y los de la network. */
    public TagResolver playerTags(Player p) {
        return playerTags(p, null);
    }

    /**
     * Igual que playerTags(p), pero si quien lee (viewer) tiene el paquete de recursos,
     * <prefix> es la insignia del rango en vez del prefijo de texto.
     */
    public TagResolver playerTags(Player p, Player viewer) {
        Ranks.Info info = ranks.info(p.getUniqueId());
        Component badge = badge(info, viewer);
        Component prefix = badge != null ? badge : Text.legacyOrMini(info.prefix());
        String server = prettyServer(serverName(p));
        Component name = Text.legacyOrMini(info.nameColor() + p.getUsername());
        Component hover = Text.MM.deserialize(cfg().chat.nameHover, TagResolver.resolver(
                Placeholder.component("rank", Text.legacyOrMini(info.prefix()).append(Component.text(info.rankName()))),
                Placeholder.unparsed("server", server)));
        name = name.hoverEvent(HoverEvent.showText(hover))
                .clickEvent(ClickEvent.suggestCommand("/msg " + p.getUsername() + " "));
        return TagResolver.resolver(
                Placeholder.component("prefix", prefix),
                Placeholder.component("suffix", Text.legacyOrMini(info.suffix())),
                Placeholder.component("name", name),
                Placeholder.unparsed("rank", info.rankName()),
                Placeholder.unparsed("server", server),
                networkTags());
    }

    /** Insignia del rango (un carácter de la fuente del paquete) o null si no toca mostrarla. */
    private Component badge(Ranks.Info info, Player viewer) {
        if (viewer == null || !packCheck.test(viewer)) {
            return null;
        }
        CoreConfig.Badges b = cfg().badges;
        if (b == null || !b.enabled || b.glyphs == null) {
            return null;
        }
        String glyph = b.glyphs.get(info.group().toLowerCase(Locale.ROOT));
        if (glyph == null || glyph.isEmpty()) {
            return null;
        }
        Key font;
        try {
            font = Key.key(b.font);
        } catch (InvalidKeyException e) {
            return null;
        }
        // Blanco y sin sombra: el color tiñe la imagen y la sombra la ensucia.
        Component icon = Component.text(glyph)
                .font(font)
                .color(NamedTextColor.WHITE)
                .shadowColor(ShadowColor.none())
                .hoverEvent(HoverEvent.showText(Text.legacyOrMini(info.prefix()).append(Component.text(info.rankName()))));
        // El espacio va aparte para que use la fuente normal.
        return Component.textOfChildren(icon, Component.space());
    }

    public TagResolver networkTags() {
        CoreConfig.Network net = cfg().network;
        return TagResolver.resolver(
                Placeholder.unparsed("network", net.name),
                Placeholder.unparsed("ip", net.ip),
                Placeholder.unparsed("discord", net.discord),
                Placeholder.unparsed("website", net.website),
                Placeholder.unparsed("store", net.store));
    }

    /**
     * Sustituye <network>, <ip>, <discord>, <website> y <store> como texto antes de leer MiniMessage,
     * para que también funcionen dentro de argumentos como click:open_url.
     */
    public String fillNetwork(String template) {
        CoreConfig.Network net = cfg().network;
        return template.replace("<network>", net.name).replace("<ip>", net.ip).replace("<discord>", net.discord)
                .replace("<website>", net.website).replace("<store>", net.store);
    }

    // ------------------------------------------------------------------ canales

    public Channel channelOf(Player p) {
        if (staffChatToggled.contains(p.getUniqueId()) && p.hasPermission(PERM_STAFF)) {
            return Channel.STAFF;
        }
        if (isLocalOnly(serverName(p))) {
            return Channel.LOCAL;
        }
        String ch = store.get(p.getUniqueId()).channel;
        if (ch == null) {
            ch = cfg().chat.defaultChannel;
        }
        return "local".equalsIgnoreCase(ch) ? Channel.LOCAL : Channel.GLOBAL;
    }

    public boolean isLocalOnly(String server) {
        return cfg().chat.localOnlyServers.stream().anyMatch(s -> s.equalsIgnoreCase(server));
    }

    public void setChannel(Player p, Channel channel) {
        PlayerSettings s = store.get(p.getUniqueId());
        s.channel = channel == Channel.LOCAL ? "local" : "global";
        store.markDirty();
    }

    public boolean toggleStaffChat(Player p) {
        if (!staffChatToggled.add(p.getUniqueId())) {
            staffChatToggled.remove(p.getUniqueId());
            return false;
        }
        return true;
    }

    // ------------------------------------------------------------------ chat

    /** Mensaje escrito en el chat normal (llega desde el servidor Paper). */
    public void handleChat(Player sender, String raw) {
        handleChat(sender, raw, "");
    }

    /**
     * Igual, con el título que el jugador eligió en ese servidor (MiniMessage, vacío = ninguno). Se recuerda para
     * /g, /l y /sc mientras siga en el mismo servidor.
     */
    public void handleChat(Player sender, String raw, String title) {
        String server = serverName(sender);
        String clean = title == null ? "" : title.strip();
        if (clean.isEmpty() || clean.length() > 120) {
            titles.remove(sender.getUniqueId());
        } else {
            Component t = TITLE_MM.deserialize(clean);
            if (net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(t).length() > 32) {
                titles.remove(sender.getUniqueId());
            } else {
                titles.put(sender.getUniqueId(), new ChatTitle(server, t));
            }
        }
        chat(sender, raw, channelOf(sender));
    }

    /** El título para mostrar (con un espacio detrás) o vacío. Solo vale si sigue en el servidor de donde vino. */
    private Component titleOf(Player p) {
        ChatTitle t = titles.get(p.getUniqueId());
        if (t == null || !t.server().equals(serverName(p))) {
            return Component.empty();
        }
        return Component.textOfChildren(t.title(), Component.space());
    }

    /** Si el formato no tiene <title>, el título va justo antes del nombre. */
    static String withTitle(String format) {
        if (format.contains("<title>")) {
            return format;
        }
        int i = format.indexOf("<name>");
        return i < 0 ? format : format.substring(0, i) + "<title>" + format.substring(i);
    }

    public void chat(Player sender, String raw, Channel channel) {
        if (sender.getCurrentServer().isEmpty()) {
            return;
        }
        if (channel == Channel.STAFF && !sender.hasPermission(PERM_STAFF)) {
            channel = Channel.GLOBAL;
        }
        if (channel == Channel.GLOBAL && isLocalOnly(serverName(sender))) {
            channel = Channel.LOCAL;
        }
        if (channel != Channel.STAFF && muteCheck.test(sender)) {
            return;
        }
        SpamGuard.Result check = spam.check(sender.getUniqueId(), sender.hasPermission(SpamGuard.BYPASS), raw);
        if (!check.allowed()) {
            if (check.denyKey() != null) {
                send(sender, check.denyKey());
            }
            return;
        }
        String message = check.message();
        CoreConfig.Chat c = cfg().chat;
        String format = withTitle(switch (channel) {
            case GLOBAL -> c.globalFormat;
            case LOCAL -> c.localFormat;
            case STAFF -> c.staffFormat;
        });
        Component title = titleOf(sender);
        TagResolver senderTags = playerTags(sender);
        TagResolver senderBadgeTags = null;
        Component body = sender.hasPermission(PERM_COLOR)
                ? Text.LEGACY.deserialize(message)
                : Component.text(message);
        Component colored = Text.MM.deserialize(c.messageColor).append(body);
        String server = serverName(sender);

        Collection<Player> recipients = switch (channel) {
            case GLOBAL -> proxy.getAllPlayers();
            case LOCAL -> sender.getCurrentServer().map(ServerConnection::getServer)
                    .map(s -> s.getPlayersConnected()).orElse(java.util.List.of());
            case STAFF -> proxy.getAllPlayers().stream().filter(p -> p.hasPermission(PERM_STAFF)).toList();
        };

        boolean senderBypass = sender.hasPermission(PERM_IGNORE_EXEMPT);
        for (Player to : recipients) {
            if (!senderBypass && channel != Channel.STAFF && !to.equals(sender)
                    && store.get(to.getUniqueId()).ignored.contains(sender.getUniqueId())) {
                continue;
            }
            Component msgComponent = colored;
            if (c.mentionsEnabled && !to.equals(sender) && mentions(message, to.getUsername())) {
                msgComponent = highlight(colored, to.getUsername());
                to.sendActionBar(Text.mm(c.mentionActionBar, "sender", sender.getUsername()));
                try {
                    to.playSound(net.kyori.adventure.sound.Sound.sound(
                            net.kyori.adventure.key.Key.key("minecraft", "entity.experience_orb.pickup"),
                            net.kyori.adventure.sound.Sound.Source.PLAYER, 1f, 1.2f));
                } catch (UnsupportedOperationException ignored) {
                    // Algunas versiones de Velocity no envían sonidos; la barra de acción es suficiente.
                }
            }
            TagResolver tags = senderTags;
            if (packCheck.test(to)) {
                if (senderBadgeTags == null) {
                    senderBadgeTags = playerTags(sender, to);
                }
                tags = senderBadgeTags;
            }
            to.sendMessage(Text.MM.deserialize(format, TagResolver.resolver(tags,
                    Placeholder.component("title", title),
                    Placeholder.component("message", msgComponent))));
        }
        logger.info("[{}][{}] {}: {}", channel.name().charAt(0), server, sender.getUsername(), message);
    }

    private static boolean mentions(String message, String name) {
        return pattern(name).matcher(message).find();
    }

    private static Pattern pattern(String name) {
        return Pattern.compile("(?i)(?<![A-Za-z0-9_])@?" + Pattern.quote(name) + "(?![A-Za-z0-9_])");
    }

    private Component highlight(Component message, String name) {
        return message.replaceText(TextReplacementConfig.builder()
                .match(pattern(name))
                .replacement(b -> b.color(NamedTextColor.YELLOW).decorate(TextDecoration.BOLD))
                .build());
    }

    // ------------------------------------------------------------------ mensajes privados

    public void privateMessage(Player from, Player to, String raw) {
        if (from.equals(to)) {
            send(from, "msg-self");
            return;
        }
        if (muteCheck.test(from)) {
            return;
        }
        PlayerSettings fromS = store.get(from.getUniqueId());
        PlayerSettings toS = store.get(to.getUniqueId());
        boolean bypass = from.hasPermission(PERM_MSG_BYPASS);
        if (fromS.messagesDisabled && !bypass) {
            send(from, "msg-disabled-self");
            return;
        }
        if (fromS.ignored.contains(to.getUniqueId())) {
            send(from, "msg-you-ignore", "target", to.getUsername());
            return;
        }
        if (!bypass && (toS.messagesDisabled || toS.ignored.contains(from.getUniqueId()))) {
            send(from, toS.messagesDisabled ? "msg-target-disabled" : "msg-target-ignores", "target", to.getUsername());
            return;
        }
        SpamGuard.Result check = spam.check(from.getUniqueId(), from.hasPermission(SpamGuard.BYPASS), raw);
        if (!check.allowed()) {
            if (check.denyKey() != null) {
                send(from, check.denyKey());
            }
            return;
        }
        String message = check.message();
        CoreConfig.PrivateMessages pm = cfg().privateMessages;
        Component body = Component.text(message);
        from.sendMessage(Text.MM.deserialize(pm.toSender, TagResolver.resolver(playerTags(to, from), Placeholder.component("message", body))));
        to.sendMessage(Text.MM.deserialize(pm.toReceiver, TagResolver.resolver(playerTags(from, to), Placeholder.component("message", body))));
        to.sendActionBar(Component.text("✉ " + from.getUsername(), NamedTextColor.LIGHT_PURPLE));
        replyTo.put(from.getUniqueId(), to.getUniqueId());
        replyTo.put(to.getUniqueId(), from.getUniqueId());

        Component spy = Text.mm(pm.socialSpy, "sender", from.getUsername(), "receiver", to.getUsername(), "message", message);
        for (Player staff : proxy.getAllPlayers()) {
            if (staff.equals(from) || staff.equals(to)) {
                continue;
            }
            if (staff.hasPermission(PERM_SOCIALSPY) && store.get(staff.getUniqueId()).socialSpy) {
                staff.sendMessage(spy);
            }
        }
        logger.info("[MSG] {} -> {}: {}", from.getUsername(), to.getUsername(), message);
    }

    public Player replyTarget(Player p) {
        UUID id = replyTo.get(p.getUniqueId());
        return id == null ? null : proxy.getPlayer(id).orElse(null);
    }

    public void forget(Player p) {
        replyTo.remove(p.getUniqueId());
        staffChatToggled.remove(p.getUniqueId());
        titles.remove(p.getUniqueId());
        spam.forget(p.getUniqueId());
    }

    public static String lower(String s) {
        return s.toLowerCase(Locale.ROOT);
    }
}
