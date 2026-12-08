package com.minecaftnetwork.core.velocity.social;

import com.minecaftnetwork.core.velocity.chat.ChatService;
import com.minecaftnetwork.core.velocity.config.ConfigManager;
import com.minecaftnetwork.core.velocity.config.CoreConfig;
import com.minecaftnetwork.core.velocity.util.Text;
import com.velocitypowered.api.command.CommandManager;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.player.ServerConnectedEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import net.kyori.adventure.text.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * /party: grupos de jugadores en toda la network. Cuando el líder entra a un modo (que no sea un lobby),
 * la party lo sigue. Solo en memoria: se disuelve si el servidor se reinicia.
 */
public final class Parties implements SimpleCommand {

    static final class Party {
        volatile UUID leader;
        final Set<UUID> members = java.util.Collections.synchronizedSet(new LinkedHashSet<>());
        final Map<UUID, Long> invites = new ConcurrentHashMap<>();

        Party(UUID leader) {
            this.leader = leader;
            members.add(leader);
        }

        List<UUID> snapshot() {
            synchronized (members) {
                return new ArrayList<>(members);
            }
        }
    }

    private final ProxyServer proxy;
    private final ConfigManager configs;
    private final ChatService chat;
    private final BedrockUi bedrock;
    private final Friends friends;
    private final Map<UUID, Party> byMember = new ConcurrentHashMap<>();

    public Parties(ProxyServer proxy, ConfigManager configs, ChatService chat, BedrockUi bedrock, Friends friends) {
        this.proxy = proxy;
        this.configs = configs;
        this.chat = chat;
        this.bedrock = bedrock;
        this.friends = friends;
    }

    public void register(CommandManager cm, Object plugin) {
        cm.register(cm.metaBuilder("party").aliases("grupo").plugin(plugin).build(), this);
        cm.register(cm.metaBuilder("pc").aliases("partychat").plugin(plugin).build(), (SimpleCommand) inv -> {
            if (!(inv.source() instanceof Player p)) {
                chat.send(inv.source(), "player-only");
                return;
            }
            if (inv.arguments().length == 0) {
                chat.send(p, "party-chat-usage");
                return;
            }
            partyChat(p, String.join(" ", inv.arguments()));
        });
    }

    private CoreConfig.Social cfg() {
        return configs.get().social;
    }

    private String name(UUID id) {
        return proxy.getPlayer(id).map(Player::getUsername).orElse("?");
    }

    private void broadcast(Party party, String key, String... pairs) {
        for (UUID id : party.snapshot()) {
            proxy.getPlayer(id).ifPresent(o -> chat.send(o, key, pairs));
        }
    }

    // ------------------------------------------------------------------ comando

    @Override
    public void execute(Invocation inv) {
        if (!(inv.source() instanceof Player p)) {
            chat.send(inv.source(), "player-only");
            return;
        }
        String[] a = inv.arguments();
        String sub = a.length == 0 ? "lista" : a[0].toLowerCase(Locale.ROOT);
        String arg = a.length > 1 ? a[1] : null;
        switch (sub) {
            case "lista", "list", "info" -> open(p);
            case "invitar", "invite" -> {
                if (arg == null) {
                    chat.send(p, "party-help");
                } else {
                    invite(p, arg);
                }
            }
            case "aceptar", "accept", "unirse", "join" -> {
                if (arg != null) {
                    accept(p, arg);
                }
            }
            case "rechazar", "deny" -> {
                if (arg != null) {
                    deny(p, arg);
                }
            }
            case "salir", "leave" -> leave(p, true);
            case "expulsar", "kick" -> {
                if (arg != null) {
                    kick(p, arg);
                }
            }
            case "lider", "líder", "promote", "promover" -> {
                if (arg != null) {
                    promote(p, arg);
                }
            }
            case "disolver", "disband" -> disband(p);
            case "traer", "warp" -> warp(p);
            case "chat" -> {
                if (a.length > 1) {
                    partyChat(p, String.join(" ", Arrays.copyOfRange(a, 1, a.length)));
                } else {
                    chat.send(p, "party-chat-usage");
                }
            }
            case "ayuda", "help" -> chat.send(p, "party-help");
            default -> {
                // "/party Pepe" = invitar a Pepe
                if (a.length == 1 && proxy.getPlayer(a[0]).isPresent()) {
                    invite(p, a[0]);
                } else {
                    chat.send(p, "party-help");
                }
            }
        }
    }

    @Override
    public List<String> suggest(Invocation inv) {
        String[] a = inv.arguments();
        if (a.length <= 1) {
            String pre = a.length == 0 ? "" : a[0].toLowerCase(Locale.ROOT);
            return List.of("invitar", "aceptar", "rechazar", "salir", "expulsar", "lider", "traer", "disolver", "chat", "lista", "ayuda")
                    .stream().filter(s -> s.startsWith(pre)).toList();
        }
        if (a.length == 2) {
            String pre = a[1].toLowerCase(Locale.ROOT);
            return proxy.getAllPlayers().stream().map(Player::getUsername)
                    .filter(n -> n.toLowerCase(Locale.ROOT).startsWith(pre)).sorted().toList();
        }
        return List.of();
    }

    // ------------------------------------------------------------------ acciones

    public void invite(Player p, String targetName) {
        Optional<Player> found = proxy.getPlayer(targetName);
        if (found.isEmpty()) {
            chat.send(p, "player-not-found", "target", targetName);
            return;
        }
        Player target = found.get();
        if (target.equals(p)) {
            chat.send(p, "party-self");
            return;
        }
        Party existing = byMember.get(p.getUniqueId());
        if (existing != null && !existing.leader.equals(p.getUniqueId())) {
            chat.send(p, "party-not-leader");
            return;
        }
        if (existing != null && existing.members.contains(target.getUniqueId())) {
            chat.send(p, "party-already-member", "name", target.getUsername());
            return;
        }
        if (inGroup(target.getUniqueId())) {
            chat.send(p, "party-target-in-party", "name", target.getUsername());
            return;
        }
        if (existing != null && existing.members.size() >= cfg().partyMaxSize) {
            chat.send(p, "party-full", "max", String.valueOf(cfg().partyMaxSize));
            return;
        }
        Party party = existing != null ? existing : byMember.computeIfAbsent(p.getUniqueId(), k -> new Party(p.getUniqueId()));
        party.invites.put(target.getUniqueId(), System.currentTimeMillis() + cfg().partyInviteSeconds * 1000L);
        chat.send(p, "party-invite-sent", "name", target.getUsername());
        String from = p.getUsername();
        target.sendMessage(chat.msg("party-invite-received", "name", from)
                .append(Component.space())
                .append(friends.button("button-accept", "/party aceptar " + from))
                .append(Component.space())
                .append(friends.button("button-deny", "/party rechazar " + from)));
        if (bedrock.isBedrock(target)) {
            chat.send(target, "party-invite-hint", "name", from);
            bedrock.confirm(target, "<color:#FF6B8B>Invitación a party", "<white>" + from + "</white> <gray>te invitó a su party.",
                    "<green>Unirme", "<red>Rechazar", () -> accept(target, from), () -> deny(target, from));
        }
    }

    private Party invitingParty(Player p, String leaderName) {
        Optional<Player> leader = proxy.getPlayer(leaderName);
        if (leader.isEmpty()) {
            return null;
        }
        Party party = byMember.get(leader.get().getUniqueId());
        if (party == null) {
            return null;
        }
        Long until = party.invites.get(p.getUniqueId());
        if (until == null) {
            return null;
        }
        if (until < System.currentTimeMillis()) {
            party.invites.remove(p.getUniqueId());
            chat.send(p, "party-invite-expired", "name", leaderName);
            return null;
        }
        return party;
    }

    /** En una party con al menos otra persona (una party de uno solo es solo invitaciones pendientes). */
    private boolean inGroup(UUID id) {
        Party pa = byMember.get(id);
        return pa != null && pa.members.size() > 1;
    }

    public void accept(Player p, String leaderName) {
        if (inGroup(p.getUniqueId())) {
            chat.send(p, "party-already-in");
            return;
        }
        Party party = invitingParty(p, leaderName);
        if (party == null) {
            chat.send(p, "party-no-invite", "name", leaderName);
            return;
        }
        if (party.members.size() >= cfg().partyMaxSize) {
            chat.send(p, "party-full", "max", String.valueOf(cfg().partyMaxSize));
            return;
        }
        party.invites.remove(p.getUniqueId());
        byMember.remove(p.getUniqueId());
        party.members.add(p.getUniqueId());
        byMember.put(p.getUniqueId(), party);
        broadcast(party, "party-joined", "name", p.getUsername());
    }

    public void deny(Player p, String leaderName) {
        Party party = invitingParty(p, leaderName);
        if (party == null) {
            chat.send(p, "party-no-invite", "name", leaderName);
            return;
        }
        party.invites.remove(p.getUniqueId());
        chat.send(p, "party-denied", "name", leaderName);
        proxy.getPlayer(party.leader).ifPresent(l -> chat.send(l, "party-denied-other", "name", p.getUsername()));
    }

    public void leave(Player p, boolean tell) {
        Party party = byMember.remove(p.getUniqueId());
        if (party == null) {
            if (tell) {
                chat.send(p, "party-none");
            }
            return;
        }
        party.members.remove(p.getUniqueId());
        if (tell) {
            chat.send(p, "party-you-left");
        }
        broadcast(party, "party-left", "name", p.getUsername());
        afterRemoval(party, p.getUniqueId());
    }

    /** Si se fue el líder, pasa al siguiente; si queda uno solo, se disuelve. */
    private void afterRemoval(Party party, UUID removed) {
        List<UUID> left = party.snapshot();
        if (left.size() < 2) {
            for (UUID id : left) {
                byMember.remove(id);
                proxy.getPlayer(id).ifPresent(o -> chat.send(o, "party-disbanded"));
            }
            party.members.clear();
            return;
        }
        if (party.leader.equals(removed)) {
            party.leader = left.get(0);
            broadcast(party, "party-new-leader", "name", name(party.leader));
        }
    }

    public void kick(Player p, String targetName) {
        Party party = byMember.get(p.getUniqueId());
        if (party == null || !party.leader.equals(p.getUniqueId())) {
            chat.send(p, party == null ? "party-none" : "party-not-leader");
            return;
        }
        UUID target = null;
        for (UUID id : party.snapshot()) {
            if (name(id).equalsIgnoreCase(targetName)) {
                target = id;
            }
        }
        if (target == null) {
            chat.send(p, "party-not-member", "name", targetName);
            return;
        }
        if (target.equals(p.getUniqueId())) {
            chat.send(p, "party-self");
            return;
        }
        broadcast(party, "party-kicked", "name", name(target));
        party.members.remove(target);
        byMember.remove(target);
        proxy.getPlayer(target).ifPresent(o -> chat.send(o, "party-you-kicked"));
        afterRemoval(party, target);
    }

    public void promote(Player p, String targetName) {
        Party party = byMember.get(p.getUniqueId());
        if (party == null || !party.leader.equals(p.getUniqueId())) {
            chat.send(p, party == null ? "party-none" : "party-not-leader");
            return;
        }
        for (UUID id : party.snapshot()) {
            if (name(id).equalsIgnoreCase(targetName) && !id.equals(p.getUniqueId())) {
                party.leader = id;
                broadcast(party, "party-new-leader", "name", name(id));
                return;
            }
        }
        chat.send(p, "party-not-member", "name", targetName);
    }

    public void disband(Player p) {
        Party party = byMember.get(p.getUniqueId());
        if (party == null || !party.leader.equals(p.getUniqueId())) {
            chat.send(p, party == null ? "party-none" : "party-not-leader");
            return;
        }
        broadcast(party, "party-disbanded");
        for (UUID id : party.snapshot()) {
            byMember.remove(id);
        }
        party.members.clear();
    }

    /** El líder lleva a todos a su servidor. */
    public void warp(Player p) {
        Party party = byMember.get(p.getUniqueId());
        if (party == null || !party.leader.equals(p.getUniqueId())) {
            chat.send(p, party == null ? "party-none" : "party-not-leader");
            return;
        }
        p.getCurrentServer().ifPresent(conn -> {
            RegisteredServer server = conn.getServer();
            broadcast(party, "party-warped", "server", chat.prettyServer(server.getServerInfo().getName()));
            pull(party, p, server);
        });
    }

    private void pull(Party party, Player leader, RegisteredServer server) {
        for (UUID id : party.snapshot()) {
            if (id.equals(leader.getUniqueId())) {
                continue;
            }
            proxy.getPlayer(id).ifPresent(m -> {
                boolean there = m.getCurrentServer().map(c -> c.getServer().equals(server)).orElse(false);
                if (!there) {
                    m.createConnectionRequest(server).fireAndForget();
                }
            });
        }
    }

    public void partyChat(Player p, String message) {
        Party party = byMember.get(p.getUniqueId());
        if (party == null) {
            chat.send(p, "party-none");
            return;
        }
        if (chat.muted(p)) {
            return;
        }
        Component line = Text.MM.deserialize(chat.rawMessage("party-chat-format"),
                Text.unparsed("name", p.getUsername(), "message", message));
        for (UUID id : party.snapshot()) {
            proxy.getPlayer(id).ifPresent(o -> o.sendMessage(line));
        }
    }

    /** Info de la party: en chat (Java) o en un formulario con acciones (Bedrock). */
    public void open(Player p) {
        Party party = byMember.get(p.getUniqueId());
        if (bedrock.isBedrock(p)) {
            bedrockMenu(p, party);
            return;
        }
        if (party == null) {
            chat.send(p, "party-none");
            return;
        }
        chat.send(p, "party-header", "size", String.valueOf(party.members.size()), "max", String.valueOf(cfg().partyMaxSize));
        for (UUID id : party.snapshot()) {
            String server = proxy.getPlayer(id).map(chat::serverName).map(chat::prettyServer).orElse("?");
            p.sendMessage(Text.MM.deserialize(chat.rawMessage(id.equals(party.leader) ? "party-line-leader" : "party-line"),
                    Text.unparsed("name", name(id), "server", server)));
        }
    }

    private void bedrockMenu(Player p, Party party) {
        StringBuilder content = new StringBuilder();
        List<String> buttons = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        if (party == null) {
            content.append("<gray>No estás en ninguna party.\nInvita a alguien y cuando entres a un modo te seguirán.");
        } else {
            content.append("<gray>Jugadores: <white>").append(party.members.size()).append("/").append(cfg().partyMaxSize).append("\n\n");
            for (UUID id : party.snapshot()) {
                String server = proxy.getPlayer(id).map(chat::serverName).map(chat::prettyServer).orElse("?");
                content.append(id.equals(party.leader) ? "<yellow>★ " : "<gray>• ").append("<white>").append(name(id))
                        .append(" <gray>en ").append(server).append("\n");
            }
        }
        boolean leader = party == null || party.leader.equals(p.getUniqueId());
        if (leader) {
            buttons.add("<color:#FF6B8B>Invitar jugador");
            actions.add(() -> {
                List<String> names = proxy.getAllPlayers().stream()
                        .filter(o -> !o.equals(p) && !inGroup(o.getUniqueId()))
                        .map(Player::getUsername).sorted(String.CASE_INSENSITIVE_ORDER).toList();
                bedrock.dropdown(p, "<color:#FF6B8B>Invitar a la party", "Jugadores conectados", names, k -> {
                    if (k >= 0 && k < names.size()) {
                        invite(p, names.get(k));
                    }
                });
            });
        }
        if (party != null) {
            if (leader) {
                buttons.add("<color:#7EB8D4>Traer a todos a mi servidor");
                actions.add(() -> warp(p));
                buttons.add("<red>Disolver la party");
                actions.add(() -> disband(p));
            }
            buttons.add("<gray>Salir de la party");
            actions.add(() -> leave(p, true));
        }
        bedrock.menu(p, "<color:#FF6B8B>Party", content.toString(), buttons, i -> {
            if (i >= 0 && i < actions.size()) {
                actions.get(i).run();
            }
        });
    }

    // ------------------------------------------------------------------ eventos

    /** Cuando el líder entra a un modo, la party lo sigue (los lobbies no cuentan). */
    @Subscribe
    public void onServer(ServerConnectedEvent e) {
        Player p = e.getPlayer();
        Party party = byMember.get(p.getUniqueId());
        if (party == null || !party.leader.equals(p.getUniqueId()) || !cfg().partyFollowLeader) {
            return;
        }
        String server = e.getServer().getServerInfo().getName();
        if (configs.get().hub.lobbyServers.contains(server)) {
            return;
        }
        broadcast(party, "party-following", "name", p.getUsername(), "server", chat.prettyServer(server));
        pull(party, p, e.getServer());
    }

    @Subscribe
    public void onQuit(DisconnectEvent e) {
        Player p = e.getPlayer();
        byMember.values().forEach(party -> party.invites.remove(p.getUniqueId()));
        leave(p, false);
    }
}
