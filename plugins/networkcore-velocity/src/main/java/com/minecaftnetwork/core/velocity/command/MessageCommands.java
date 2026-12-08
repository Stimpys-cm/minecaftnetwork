package com.minecaftnetwork.core.velocity.command;

import com.minecaftnetwork.core.velocity.chat.ChatService;
import com.minecaftnetwork.core.velocity.data.PlayerDataStore;
import com.minecaftnetwork.core.velocity.data.PlayerSettings;
import com.velocitypowered.api.command.CommandManager;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/** /msg, /reply, /ignore, /socialspy, /togglemsg, /global, /local y /staffchat. */
public final class MessageCommands {

    private final ProxyServer proxy;
    private final ChatService chat;
    private final PlayerDataStore store;

    public MessageCommands(ProxyServer proxy, ChatService chat, PlayerDataStore store) {
        this.proxy = proxy;
        this.chat = chat;
        this.store = store;
    }

    public void register(CommandManager manager, Object plugin) {
        manager.register(manager.metaBuilder("msg").aliases("tell", "w", "whisper").plugin(plugin).build(), new Msg());
        manager.register(manager.metaBuilder("reply").aliases("r").plugin(plugin).build(), new Reply());
        manager.register(manager.metaBuilder("ignore").plugin(plugin).build(), new Ignore());
        manager.register(manager.metaBuilder("socialspy").aliases("spy").plugin(plugin).build(), new SocialSpy());
        manager.register(manager.metaBuilder("togglemsg").aliases("msgtoggle").plugin(plugin).build(), new ToggleMsg());
        manager.register(manager.metaBuilder("global").aliases("g").plugin(plugin).build(), new ChannelCmd(true));
        manager.register(manager.metaBuilder("local").aliases("l").plugin(plugin).build(), new ChannelCmd(false));
        manager.register(manager.metaBuilder("staffchat").aliases("sc").plugin(plugin).build(), new StaffChat());
    }

    private static String join(String[] args, int from) {
        return String.join(" ", Arrays.copyOfRange(args, from, args.length));
    }

    private final class Msg extends BaseCommand {
        Msg() { super(MessageCommands.this.proxy); }

        @Override
        public void execute(Invocation inv) {
            if (!(inv.source() instanceof Player from)) {
                chat.send(inv.source(), "player-only");
                return;
            }
            String[] a = inv.arguments();
            if (a.length < 2) {
                chat.send(from, "msg-usage");
                return;
            }
            Optional<Player> to = proxy.getPlayer(a[0]);
            if (to.isEmpty()) {
                chat.send(from, "player-not-found", "target", a[0]);
                return;
            }
            chat.privateMessage(from, to.get(), join(a, 1));
        }
    }

    private final class Reply extends BaseCommand {
        Reply() { super(MessageCommands.this.proxy); }

        @Override
        public void execute(Invocation inv) {
            if (!(inv.source() instanceof Player from)) {
                chat.send(inv.source(), "player-only");
                return;
            }
            if (inv.arguments().length == 0) {
                chat.send(from, "reply-usage");
                return;
            }
            Player to = chat.replyTarget(from);
            if (to == null) {
                chat.send(from, "reply-nobody");
                return;
            }
            chat.privateMessage(from, to, join(inv.arguments(), 0));
        }

        @Override
        public List<String> suggest(Invocation invocation) {
            return List.of();
        }
    }

    private final class Ignore extends BaseCommand {
        Ignore() { super(MessageCommands.this.proxy); }

        @Override
        public void execute(Invocation inv) {
            if (!(inv.source() instanceof Player p)) {
                chat.send(inv.source(), "player-only");
                return;
            }
            String[] a = inv.arguments();
            PlayerSettings s = store.get(p.getUniqueId());
            if (a.length == 0) {
                chat.send(p, "ignore-usage");
                return;
            }
            if (a[0].equalsIgnoreCase("list")) {
                if (s.ignored.isEmpty()) {
                    chat.send(p, "ignore-list-empty");
                } else {
                    chat.send(p, "ignore-list", "list",
                            s.ignored.stream().map(store::nameOf).sorted().collect(Collectors.joining(", ")));
                }
                return;
            }
            Optional<Player> target = proxy.getPlayer(a[0]);
            if (target.isEmpty()) {
                // Permite dejar de ignorar a alguien desconectado por su nombre.
                var match = s.ignored.stream().filter(id -> store.nameOf(id).equalsIgnoreCase(a[0])).findFirst();
                if (match.isPresent()) {
                    s.ignored.remove(match.get());
                    store.markDirty();
                    chat.send(p, "ignore-removed", "target", a[0]);
                } else {
                    chat.send(p, "player-not-found", "target", a[0]);
                }
                return;
            }
            Player t = target.get();
            if (t.equals(p)) {
                chat.send(p, "ignore-self");
                return;
            }
            if (s.ignored.remove(t.getUniqueId())) {
                chat.send(p, "ignore-removed", "target", t.getUsername());
            } else {
                if (t.hasPermission(ChatService.PERM_IGNORE_EXEMPT)) {
                    chat.send(p, "ignore-exempt");
                    return;
                }
                s.ignored.add(t.getUniqueId());
                chat.send(p, "ignore-added", "target", t.getUsername());
            }
            store.markDirty();
        }
    }

    private final class SocialSpy implements SimpleCommand {
        @Override
        public void execute(Invocation inv) {
            if (!(inv.source() instanceof Player p)) {
                chat.send(inv.source(), "player-only");
                return;
            }
            PlayerSettings s = store.get(p.getUniqueId());
            s.socialSpy = !s.socialSpy;
            store.markDirty();
            chat.send(p, s.socialSpy ? "socialspy-on" : "socialspy-off");
        }

        @Override
        public boolean hasPermission(Invocation inv) {
            return inv.source().hasPermission(ChatService.PERM_SOCIALSPY);
        }
    }

    private final class ToggleMsg implements SimpleCommand {
        @Override
        public void execute(Invocation inv) {
            if (!(inv.source() instanceof Player p)) {
                chat.send(inv.source(), "player-only");
                return;
            }
            PlayerSettings s = store.get(p.getUniqueId());
            s.messagesDisabled = !s.messagesDisabled;
            store.markDirty();
            chat.send(p, s.messagesDisabled ? "msgtoggle-off" : "msgtoggle-on");
        }
    }

    private final class ChannelCmd implements SimpleCommand {
        private final boolean global;

        ChannelCmd(boolean global) {
            this.global = global;
        }

        @Override
        public void execute(Invocation inv) {
            if (!(inv.source() instanceof Player p)) {
                chat.send(inv.source(), "player-only");
                return;
            }
            String server = chat.prettyServer(chat.serverName(p));
            if (global && chat.isLocalOnly(chat.serverName(p))) {
                chat.send(p, "channel-local-only", "server", server);
                return;
            }
            var channel = global ? com.minecaftnetwork.core.velocity.chat.Channel.GLOBAL
                    : com.minecaftnetwork.core.velocity.chat.Channel.LOCAL;
            if (inv.arguments().length > 0) {
                chat.chat(p, join(inv.arguments(), 0), channel);
                return;
            }
            chat.setChannel(p, channel);
            chat.send(p, global ? "channel-global" : "channel-local", "server", server);
        }
    }

    private final class StaffChat implements SimpleCommand {
        @Override
        public void execute(Invocation inv) {
            if (!(inv.source() instanceof Player p)) {
                chat.send(inv.source(), "player-only");
                return;
            }
            if (inv.arguments().length > 0) {
                chat.chat(p, join(inv.arguments(), 0), com.minecaftnetwork.core.velocity.chat.Channel.STAFF);
                return;
            }
            chat.send(p, chat.toggleStaffChat(p) ? "staffchat-on" : "staffchat-off");
        }

        @Override
        public boolean hasPermission(Invocation inv) {
            return inv.source().hasPermission(ChatService.PERM_STAFF);
        }
    }
}
