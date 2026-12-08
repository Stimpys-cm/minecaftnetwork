package com.minecaftnetwork.core.velocity.social;

import com.minecaftnetwork.core.velocity.chat.ChatService;
import com.minecaftnetwork.core.velocity.config.ConfigManager;
import com.minecaftnetwork.core.velocity.config.CoreConfig;
import com.minecaftnetwork.core.velocity.data.PlayerDataStore;
import com.minecaftnetwork.core.velocity.data.PlayerSettings;
import com.minecaftnetwork.core.velocity.util.Text;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PostLoginEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * /amigos (friend): solicitudes, lista con el servidor de cada amigo, quitar y avisos al entrar o salir.
 * Las amistades se guardan en MariaDB; las solicitudes solo en memoria (caducan).
 */
public final class Friends implements SimpleCommand {

    private static final int PAGE = 10;

    private final ProxyServer proxy;
    private final ConfigManager configs;
    private final ChatService chat;
    private final PlayerDataStore store;
    private final FriendStore db;
    private final BedrockUi bedrock;
    private final Logger logger;
    /** destino -> (quien la envió -> caduca en) */
    private final Map<UUID, Map<UUID, Long>> requests = new ConcurrentHashMap<>();
    /** jugador conectado -> sus amigos */
    private final Map<UUID, Set<UUID>> cache = new ConcurrentHashMap<>();

    public Friends(ProxyServer proxy, ConfigManager configs, ChatService chat, PlayerDataStore store,
                   FriendStore db, BedrockUi bedrock, Logger logger) {
        this.proxy = proxy;
        this.configs = configs;
        this.chat = chat;
        this.store = store;
        this.db = db;
        this.bedrock = bedrock;
        this.logger = logger;
    }

    private CoreConfig.Social cfg() {
        return configs.get().social;
    }

    // ------------------------------------------------------------------ comando

    @Override
    public void execute(Invocation inv) {
        if (!(inv.source() instanceof Player p)) {
            chat.send(inv.source(), "player-only");
            return;
        }
        if (db == null) {
            chat.send(p, "friends-disabled");
            return;
        }
        String[] a = inv.arguments();
        String sub = a.length == 0 ? "lista" : a[0].toLowerCase(Locale.ROOT);
        String arg = a.length > 1 ? a[1] : null;
        switch (sub) {
            case "lista", "list" -> open(p, arg == null ? 1 : parsePage(arg));
            case "agregar", "add", "añadir", "anadir" -> {
                if (arg == null) {
                    chat.send(p, "friends-help");
                } else {
                    add(p, arg);
                }
            }
            case "aceptar", "accept" -> {
                if (arg != null) {
                    accept(p, arg);
                }
            }
            case "rechazar", "deny", "denegar" -> {
                if (arg != null) {
                    deny(p, arg);
                }
            }
            case "quitar", "remove", "eliminar", "borrar" -> {
                if (arg != null) {
                    remove(p, arg);
                }
            }
            case "solicitudes", "requests" -> showRequests(p);
            case "toggle" -> toggle(p);
            case "ayuda", "help" -> chat.send(p, "friends-help");
            default -> {
                // "/amigos Pepe" = agregar a Pepe
                if (a.length == 1 && proxy.getPlayer(a[0]).isPresent()) {
                    add(p, a[0]);
                } else {
                    chat.send(p, "friends-help");
                }
            }
        }
    }

    private static int parsePage(String s) {
        try {
            return Math.max(1, Integer.parseInt(s));
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    @Override
    public List<String> suggest(Invocation inv) {
        String[] a = inv.arguments();
        if (a.length <= 1) {
            String pre = a.length == 0 ? "" : a[0].toLowerCase(Locale.ROOT);
            return List.of("lista", "agregar", "aceptar", "rechazar", "quitar", "solicitudes", "toggle", "ayuda").stream()
                    .filter(s -> s.startsWith(pre)).toList();
        }
        if (a.length == 2 && inv.source() instanceof Player p) {
            String pre = a[1].toLowerCase(Locale.ROOT);
            List<String> names = switch (a[0].toLowerCase(Locale.ROOT)) {
                case "aceptar", "accept", "rechazar", "deny" -> pendingFor(p).stream().map(this::nameOf).toList();
                case "quitar", "remove" -> cache.getOrDefault(p.getUniqueId(), Set.of()).stream().map(this::nameOf).toList();
                default -> proxy.getAllPlayers().stream().map(Player::getUsername).toList();
            };
            return names.stream().filter(n -> n.toLowerCase(Locale.ROOT).startsWith(pre)).sorted().toList();
        }
        return List.of();
    }

    // ------------------------------------------------------------------ acciones

    private String nameOf(UUID id) {
        return proxy.getPlayer(id).map(Player::getUsername).orElseGet(() -> {
            String n = store.nameOf(id);
            return n == null || n.isEmpty() ? "?" : n;
        });
    }

    private List<UUID> pendingFor(Player p) {
        Map<UUID, Long> m = requests.get(p.getUniqueId());
        if (m == null) {
            return List.of();
        }
        long now = System.currentTimeMillis();
        m.values().removeIf(t -> t < now);
        return new ArrayList<>(m.keySet());
    }

    public boolean areFriends(UUID a, UUID b) {
        return cache.getOrDefault(a, Set.of()).contains(b);
    }

    public void add(Player p, String name) {
        Optional<Player> found = proxy.getPlayer(name);
        if (found.isEmpty()) {
            chat.send(p, "friend-not-online", "name", name);
            return;
        }
        Player target = found.get();
        if (target.equals(p)) {
            chat.send(p, "friend-self");
            return;
        }
        if (areFriends(p.getUniqueId(), target.getUniqueId())) {
            chat.send(p, "friend-already", "name", target.getUsername());
            return;
        }
        // Si el otro ya me la había enviado, se acepta directamente.
        if (pendingFor(p).contains(target.getUniqueId())) {
            accept(p, target.getUsername());
            return;
        }
        PlayerSettings ts = store.get(target.getUniqueId());
        if (ts.friendRequestsOff || ts.ignored.contains(p.getUniqueId())) {
            chat.send(p, "friend-requests-off", "name", target.getUsername());
            return;
        }
        if (cache.getOrDefault(p.getUniqueId(), Set.of()).size() >= cfg().maxFriends) {
            chat.send(p, "friend-limit", "max", String.valueOf(cfg().maxFriends));
            return;
        }
        Map<UUID, Long> pending = requests.computeIfAbsent(target.getUniqueId(), k -> new ConcurrentHashMap<>());
        Long existing = pending.get(p.getUniqueId());
        if (existing != null && existing > System.currentTimeMillis()) {
            chat.send(p, "friend-already-sent", "name", target.getUsername());
            return;
        }
        pending.put(p.getUniqueId(), System.currentTimeMillis() + cfg().friendRequestSeconds * 1000L);
        chat.send(p, "friend-request-sent", "name", target.getUsername());
        notifyRequest(target, p.getUsername());
    }

    private void notifyRequest(Player target, String from) {
        target.sendMessage(chat.msg("friend-request-received", "name", from)
                .append(Component.space())
                .append(button("button-accept", "/amigos aceptar " + from))
                .append(Component.space())
                .append(button("button-deny", "/amigos rechazar " + from)));
        if (bedrock.isBedrock(target)) {
            chat.send(target, "friend-request-hint", "name", from);
            bedrock.confirm(target, "<color:#4A8B5C>Solicitud de amistad",
                    "<white>" + from + "</white> <gray>quiere ser tu amigo.", "<green>Aceptar", "<red>Rechazar",
                    () -> accept(target, from), () -> deny(target, from));
        }
    }

    Component button(String key, String command) {
        return Text.MM.deserialize(chat.rawMessage(key))
                .clickEvent(ClickEvent.runCommand(command))
                .hoverEvent(HoverEvent.showText(Text.MM.deserialize(chat.rawMessage("button-hover"))));
    }

    private UUID findPending(Player p, String name) {
        for (UUID id : pendingFor(p)) {
            if (nameOf(id).equalsIgnoreCase(name)) {
                return id;
            }
        }
        return null;
    }

    public void accept(Player p, String name) {
        UUID from = findPending(p, name);
        if (from == null) {
            chat.send(p, "friend-no-request", "name", name);
            return;
        }
        Map<UUID, Long> m = requests.get(p.getUniqueId());
        if (m != null) {
            m.remove(from);
        }
        String fromName = nameOf(from);
        db.add(p.getUniqueId(), from).whenComplete((v, err) -> {
            if (err != null) {
                logger.warn("No se pudo guardar la amistad {} - {}: {}", p.getUsername(), fromName, err.getMessage());
                chat.send(p, "social-error");
                return;
            }
            cache.computeIfAbsent(p.getUniqueId(), k -> ConcurrentHashMap.newKeySet()).add(from);
            cache.computeIfAbsent(from, k -> ConcurrentHashMap.newKeySet()).add(p.getUniqueId());
            chat.send(p, "friend-accepted", "name", fromName);
            proxy.getPlayer(from).ifPresent(o -> chat.send(o, "friend-accepted", "name", p.getUsername()));
        });
    }

    public void deny(Player p, String name) {
        UUID from = findPending(p, name);
        if (from == null) {
            chat.send(p, "friend-no-request", "name", name);
            return;
        }
        requests.get(p.getUniqueId()).remove(from);
        chat.send(p, "friend-denied", "name", nameOf(from));
        proxy.getPlayer(from).ifPresent(o -> chat.send(o, "friend-denied-other", "name", p.getUsername()));
    }

    public void remove(Player p, String name) {
        db.list(p.getUniqueId()).thenCompose(list -> {
            Optional<FriendStore.Friend> f = list.stream().filter(x -> x.name().equalsIgnoreCase(name)).findFirst();
            if (f.isEmpty()) {
                chat.send(p, "friend-not-friend", "name", name);
                return java.util.concurrent.CompletableFuture.completedFuture(null);
            }
            UUID other = f.get().uuid();
            return db.remove(p.getUniqueId(), other).thenAccept(n -> {
                cache.getOrDefault(p.getUniqueId(), new HashSet<>()).remove(other);
                cache.getOrDefault(other, new HashSet<>()).remove(p.getUniqueId());
                chat.send(p, "friend-removed", "name", f.get().name());
                proxy.getPlayer(other).ifPresent(o -> chat.send(o, "friend-removed", "name", p.getUsername()));
            });
        }).exceptionally(err -> {
            chat.send(p, "social-error");
            return null;
        });
    }

    private void showRequests(Player p) {
        List<UUID> list = pendingFor(p);
        if (list.isEmpty()) {
            chat.send(p, "friend-requests-none");
            return;
        }
        for (UUID id : list) {
            String n = nameOf(id);
            p.sendMessage(chat.msg("friend-requests-line", "name", n).append(Component.space())
                    .append(button("button-accept", "/amigos aceptar " + n)).append(Component.space())
                    .append(button("button-deny", "/amigos rechazar " + n)));
        }
    }

    private void toggle(Player p) {
        PlayerSettings s = store.get(p.getUniqueId());
        s.friendRequestsOff = !s.friendRequestsOff;
        store.markDirty();
        chat.send(p, s.friendRequestsOff ? "friend-toggle-off" : "friend-toggle-on");
    }

    // ------------------------------------------------------------------ lista

    private static String ago(long time) {
        if (time <= 0) {
            return "?";
        }
        long min = Math.max(1, (System.currentTimeMillis() - time) / 60000);
        if (min < 60) {
            return min + " min";
        }
        long h = min / 60;
        if (h < 48) {
            return h + " h";
        }
        return (h / 24) + " días";
    }

    /** Lista de amigos: en chat (Java) o en un formulario con acciones (Bedrock). */
    public void open(Player p, int page) {
        if (db == null) {
            chat.send(p, "friends-disabled");
            return;
        }
        db.list(p.getUniqueId()).whenComplete((list, err) -> {
            if (err != null) {
                chat.send(p, "social-error");
                return;
            }
            cache.put(p.getUniqueId(), ConcurrentHashMap.newKeySet());
            list.forEach(f -> cache.get(p.getUniqueId()).add(f.uuid()));
            List<FriendStore.Friend> sorted = new ArrayList<>(list);
            sorted.sort(Comparator.comparing((FriendStore.Friend f) -> proxy.getPlayer(f.uuid()).isEmpty())
                    .thenComparing(f -> f.name().toLowerCase(Locale.ROOT)));
            long online = sorted.stream().filter(f -> proxy.getPlayer(f.uuid()).isPresent()).count();
            if (bedrock.isBedrock(p)) {
                bedrockMenu(p, sorted, online);
                return;
            }
            chat.send(p, "friends-header", "online", String.valueOf(online), "total", String.valueOf(sorted.size()));
            if (sorted.isEmpty()) {
                chat.send(p, "friends-empty");
                return;
            }
            int pages = (sorted.size() + PAGE - 1) / PAGE;
            int pg = Math.min(page, pages);
            for (FriendStore.Friend f : sorted.subList((pg - 1) * PAGE, Math.min(sorted.size(), pg * PAGE))) {
                p.sendMessage(Text.MM.deserialize(line(f), Text.unparsed(
                        "name", f.name(), "server", proxy.getPlayer(f.uuid()).map(chat::serverName).map(chat::prettyServer).orElse(""),
                        "ago", ago(f.lastSeen()))));
            }
            if (pages > 1) {
                chat.send(p, "friends-page", "page", String.valueOf(pg), "pages", String.valueOf(pages),
                        "next", String.valueOf(pg % pages + 1));
            }
            int pending = pendingFor(p).size();
            if (pending > 0) {
                showRequests(p);
            }
        });
    }

    private String line(FriendStore.Friend f) {
        return chat.rawMessage(proxy.getPlayer(f.uuid()).isPresent() ? "friends-line-online" : "friends-line-offline");
    }

    private void bedrockMenu(Player p, List<FriendStore.Friend> friends, long online) {
        StringBuilder content = new StringBuilder("<gray>En línea: <green>" + online + "</green>/" + friends.size() + "\n\n");
        for (FriendStore.Friend f : friends.subList(0, Math.min(30, friends.size()))) {
            Optional<Player> o = proxy.getPlayer(f.uuid());
            content.append(o.isPresent()
                    ? "<green>● <white>" + f.name() + " <gray>en " + chat.prettyServer(chat.serverName(o.get()))
                    : "<dark_gray>● <gray>" + f.name() + " <dark_gray>(hace " + ago(f.lastSeen()) + ")").append("\n");
        }
        if (friends.isEmpty()) {
            content.append("<gray>Todavía no tienes amigos.");
        }
        List<UUID> pending = pendingFor(p);
        List<String> buttons = List.of("<color:#4A8B5C>Agregar amigo", "<color:#F4C430>Solicitudes (" + pending.size() + ")",
                "<red>Quitar amigo", (store.get(p.getUniqueId()).friendRequestsOff ? "<green>Recibir solicitudes" : "<gray>No recibir solicitudes"));
        bedrock.menu(p, "<color:#4A8B5C>Amigos", content.toString(), buttons, i -> {
            switch (i) {
                case 0 -> bedrock.dropdown(p, "<color:#4A8B5C>Agregar amigo", "Jugadores conectados",
                        addable(p), pick -> {
                            List<String> names = addable(p);
                            if (pick >= 0 && pick < names.size()) {
                                add(p, names.get(pick));
                            }
                        });
                case 1 -> {
                    List<String> names = pending.stream().map(this::nameOf).toList();
                    if (names.isEmpty()) {
                        chat.send(p, "friend-requests-none");
                        return;
                    }
                    bedrock.menu(p, "<color:#F4C430>Solicitudes", "<gray>Toca una para responder.", names, k -> {
                        if (k >= 0 && k < names.size()) {
                            String n = names.get(k);
                            bedrock.confirm(p, "<color:#4A8B5C>Solicitud de amistad", "<white>" + n + "</white> <gray>quiere ser tu amigo.",
                                    "<green>Aceptar", "<red>Rechazar", () -> accept(p, n), () -> deny(p, n));
                        }
                    });
                }
                case 2 -> {
                    List<String> names = friends.stream().map(FriendStore.Friend::name).toList();
                    bedrock.dropdown(p, "<red>Quitar amigo", "Amigo", names, k -> {
                        if (k >= 0 && k < names.size()) {
                            remove(p, names.get(k));
                        }
                    });
                }
                case 3 -> toggle(p);
                default -> { }
            }
        });
    }

    private List<String> addable(Player p) {
        return proxy.getAllPlayers().stream()
                .filter(o -> !o.equals(p) && !areFriends(p.getUniqueId(), o.getUniqueId()))
                .map(Player::getUsername).sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    // ------------------------------------------------------------------ eventos

    @Subscribe
    public void onLogin(PostLoginEvent e) {
        if (db == null) {
            return;
        }
        Player p = e.getPlayer();
        db.list(p.getUniqueId()).whenComplete((list, err) -> {
            if (err != null || !p.isActive()) {
                return;
            }
            Set<UUID> set = ConcurrentHashMap.newKeySet();
            list.forEach(f -> set.add(f.uuid()));
            cache.put(p.getUniqueId(), set);
            if (cfg().friendJoinNotify) {
                for (UUID id : set) {
                    proxy.getPlayer(id).ifPresent(o -> chat.send(o, "friend-joined", "name", p.getUsername()));
                }
            }
        });
    }

    @Subscribe
    public void onQuit(DisconnectEvent e) {
        Player p = e.getPlayer();
        Set<UUID> set = cache.remove(p.getUniqueId());
        requests.remove(p.getUniqueId());
        requests.values().forEach(m -> m.remove(p.getUniqueId()));
        if (set != null && cfg().friendJoinNotify && e.getLoginStatus() == DisconnectEvent.LoginStatus.SUCCESSFUL_LOGIN) {
            for (UUID id : set) {
                proxy.getPlayer(id).ifPresent(o -> chat.send(o, "friend-left", "name", p.getUsername()));
            }
        }
    }
}
