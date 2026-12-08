package com.minecaftnetwork.core.velocity.moderation;

import com.minecaftnetwork.core.velocity.chat.ChatService;
import com.minecaftnetwork.core.velocity.config.ConfigManager;
import com.minecaftnetwork.core.velocity.config.CoreConfig;
import com.minecaftnetwork.core.velocity.util.Durations;
import com.minecaftnetwork.core.velocity.util.Ranks;
import com.minecaftnetwork.core.velocity.util.Text;
import com.velocitypowered.api.command.CommandManager;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Comandos de moderación: ban, ipban, mute, ipmute, warn, kick, unban, unmute, unwarn,
 * history, warns, check, banlist, mutelist y alts.
 * Protecciones: límite de duración por rango, nadie sanciona a un rango igual o superior, todo queda registrado.
 */
public final class ModerationCommands {

    public static final String P = "networkcore.mod.";
    public static final String PERM_UNLIMITED = "networkcore.punish.unlimited";
    public static final String PERM_IGNORE_HIERARCHY = "networkcore.punish.ignorehierarchy";

    private record Target(UUID uuid, String name, String ip, Player online) {}

    private record Parsed(String target, boolean silent, boolean hasDuration, Long seconds, String reason) {}

    private final ProxyServer proxy;
    private final ConfigManager configs;
    private final ChatService chat;
    private final ModerationService mod;
    private final PunishmentStore store;
    private final Ranks ranks;
    private final Logger logger;

    public ModerationCommands(ProxyServer proxy, ConfigManager configs, ChatService chat, ModerationService mod,
                              Ranks ranks, Logger logger) {
        this.proxy = proxy;
        this.configs = configs;
        this.chat = chat;
        this.mod = mod;
        this.store = mod.store();
        this.ranks = ranks;
        this.logger = logger;
    }

    public void register(CommandManager cm, Object plugin) {
        reg(cm, plugin, "ban", new Punish(Punishment.Type.BAN, false, "ban"), "tempban");
        reg(cm, plugin, "ipban", new Punish(Punishment.Type.BAN, true, "ban"), "banip");
        reg(cm, plugin, "mute", new Punish(Punishment.Type.MUTE, false, "mute"), "tempmute");
        reg(cm, plugin, "ipmute", new Punish(Punishment.Type.MUTE, true, "mute"), "muteip");
        reg(cm, plugin, "warn", new Punish(Punishment.Type.WARN, false, "warn"));
        reg(cm, plugin, "kick", new Punish(Punishment.Type.KICK, false, "kick"));
        reg(cm, plugin, "unban", new Revoke(Punishment.Type.BAN, "unban"), "pardon");
        reg(cm, plugin, "unmute", new Revoke(Punishment.Type.MUTE, "unmute"));
        reg(cm, plugin, "unwarn", new Unwarn());
        reg(cm, plugin, "history", new History(null), "hist");
        reg(cm, plugin, "warns", new History(Punishment.Type.WARN));
        reg(cm, plugin, "check", new Check());
        reg(cm, plugin, "banlist", new ActiveList(Punishment.Type.BAN, "Bans"));
        reg(cm, plugin, "mutelist", new ActiveList(Punishment.Type.MUTE, "Mutes"));
        reg(cm, plugin, "alts", new Alts());
    }

    private static void reg(CommandManager cm, Object plugin, String name, SimpleCommand cmd, String... aliases) {
        cm.register(cm.metaBuilder(name).aliases(aliases).plugin(plugin).build(), cmd);
    }

    // ------------------------------------------------------------------ utilidades

    private static String name(CommandSource s) {
        return s instanceof Player p ? p.getUsername() : "Consola";
    }

    private static UUID uuid(CommandSource s) {
        return s instanceof Player p ? p.getUniqueId() : null;
    }

    private static String server(CommandSource s) {
        return s instanceof Player p ? p.getCurrentServer().map(c -> c.getServerInfo().getName()).orElse(null) : null;
    }

    private List<String> names(String prefix) {
        String p = prefix.toLowerCase(Locale.ROOT);
        return proxy.getAllPlayers().stream().map(Player::getUsername)
                .filter(n -> n.toLowerCase(Locale.ROOT).startsWith(p)).sorted().toList();
    }

    private CompletableFuture<Optional<Target>> resolve(String name) {
        Optional<Player> online = proxy.getPlayer(name);
        if (online.isPresent()) {
            Player p = online.get();
            return CompletableFuture.completedFuture(Optional.of(
                    new Target(p.getUniqueId(), p.getUsername(), ModerationService.ip(p), p)));
        }
        return store.findPlayer(name).thenApply(o -> o.map(k -> new Target(k.uuid(), k.name(), k.lastIp(), null)));
    }

    private void dbError(CommandSource src, Throwable t) {
        logger.error("Error de base de datos en moderación", t);
        chat.send(src, "mod-db-error");
    }

    private static Parsed parse(String[] args, boolean allowDuration) {
        String target = args[0];
        boolean silent = false;
        boolean hasDuration = false;
        Long seconds = null;
        int i = 1;
        if (i < args.length && args[i].equalsIgnoreCase("-s")) {
            silent = true;
            i++;
        }
        if (allowDuration && i < args.length) {
            if (Durations.isPermanentKeyword(args[i])) {
                hasDuration = true;
                i++;
            } else {
                OptionalLong s = Durations.parseSeconds(args[i]);
                if (s.isPresent() && s.getAsLong() > 0) {
                    hasDuration = true;
                    seconds = s.getAsLong();
                    i++;
                }
            }
        }
        if (i < args.length && args[i].equalsIgnoreCase("-s")) {
            silent = true;
            i++;
        }
        String reason = i < args.length ? String.join(" ", Arrays.copyOfRange(args, i, args.length)) : "Sin motivo";
        return new Parsed(target, silent, hasDuration, seconds, reason);
    }

    /** Devuelve la clave de mensaje si el límite de rango lo impide, o null si está permitido. */
    private String checkLimit(CommandSource src, Punishment.Type type, Parsed p, String[] maxOut) {
        if (!(src instanceof Player staff) || staff.hasPermission(PERM_UNLIMITED)) {
            return null;
        }
        if (type != Punishment.Type.BAN && type != Punishment.Type.MUTE) {
            return null;
        }
        CoreConfig.Limit limit = null;
        for (CoreConfig.Limit l : configs.get().moderation.limits) {
            if (l.permission != null && staff.hasPermission(l.permission)) {
                limit = l;
                break;
            }
        }
        String maxText = limit == null ? "0" : (type == Punishment.Type.BAN ? limit.maxBan : limit.maxMute);
        maxOut[0] = maxText;
        long max = Durations.parseSeconds(maxText).orElse(0L);
        if (max <= 0) {
            return "punish-not-allowed";
        }
        if (p.seconds() == null) {
            return "punish-need-duration";
        }
        if (p.seconds() > max) {
            return "punish-too-long";
        }
        return null;
    }

    private CompletableFuture<Boolean> outranks(CommandSource src, String targetName) {
        if (!(src instanceof Player staff) || staff.hasPermission(PERM_IGNORE_HIERARCHY)) {
            return CompletableFuture.completedFuture(true);
        }
        int mine = ranks.info(staff.getUniqueId()).weight();
        return ranks.weightOf(targetName).thenApply(theirs -> theirs < mine);
    }

    // ------------------------------------------------------------------ sancionar

    private final class Punish implements SimpleCommand {
        private final Punishment.Type type;
        private final boolean ipBased;
        private final String perm;

        Punish(Punishment.Type type, boolean ipBased, String perm) {
            this.type = type;
            this.ipBased = ipBased;
            this.perm = perm;
        }

        @Override
        public boolean hasPermission(Invocation inv) {
            return inv.source().hasPermission(P + perm) && (!ipBased || inv.source().hasPermission(P + "ip"));
        }

        @Override
        public List<String> suggest(Invocation inv) {
            return inv.arguments().length <= 1 ? names(inv.arguments().length == 0 ? "" : inv.arguments()[0]) : List.of();
        }

        @Override
        public void execute(Invocation inv) {
            CommandSource src = inv.source();
            String label = inv.alias();
            boolean timed = type == Punishment.Type.BAN || type == Punishment.Type.MUTE;
            if (inv.arguments().length == 0) {
                chat.send(src, timed ? "mod-usage" : "mod-usage-simple", "command", label);
                return;
            }
            Parsed p = parse(inv.arguments(), timed);
            if (p.silent() && !src.hasPermission(P + "silent")) {
                chat.send(src, "no-permission");
                return;
            }
            String[] max = {""};
            String limitKey = checkLimit(src, type, p, max);
            if (limitKey != null) {
                chat.send(src, limitKey, "command", label, "target", p.target(), "max", max[0]);
                return;
            }
            resolve(p.target()).thenCompose(opt -> {
                if (opt.isEmpty()) {
                    chat.send(src, "mod-unknown-player", "target", p.target());
                    return CompletableFuture.completedFuture(null);
                }
                Target t = opt.get();
                if (t.uuid().equals(uuid(src))) {
                    chat.send(src, "mod-self");
                    return CompletableFuture.completedFuture(null);
                }
                if (ipBased && t.ip() == null) {
                    chat.send(src, "mod-no-ip", "target", t.name());
                    return CompletableFuture.completedFuture(null);
                }
                return outranks(src, t.name()).thenCompose(ok -> {
                    if (!ok) {
                        chat.send(src, "punish-higher-rank");
                        return CompletableFuture.completedFuture(null);
                    }
                    return apply(src, t, p);
                });
            }).exceptionally(e -> {
                dbError(src, e);
                return null;
            });
        }

        private CompletableFuture<Void> apply(CommandSource src, Target t, Parsed p) {
            long now = System.currentTimeMillis();
            Long expires = p.seconds() == null ? null : now + p.seconds() * 1000L;
            CompletableFuture<Optional<Punishment>> existing = (type == Punishment.Type.BAN || type == Punishment.Type.MUTE)
                    ? store.active(type, t.uuid(), null)
                    : CompletableFuture.completedFuture(Optional.empty());
            return existing.thenCompose(ex -> {
                if (ex.isPresent()) {
                    chat.send(src, type == Punishment.Type.BAN ? "mod-already-banned" : "mod-already-muted",
                            "target", t.name(), "id", String.valueOf(ex.get().id()));
                    return CompletableFuture.completedFuture(null);
                }
                boolean active = type != Punishment.Type.KICK;
                return store.insert(type, t.uuid(), t.name(), t.ip(), ipBased, p.reason(), uuid(src), name(src),
                        server(src), (type == Punishment.Type.WARN || type == Punishment.Type.KICK) ? null : expires, active)
                        .thenCompose(id -> enforce(src, t, p, id, expires));
            });
        }

        private CompletableFuture<Void> enforce(CommandSource src, Target t, Parsed p, long id, Long expires) {
            String duration = expires == null ? "permanente" : Durations.format(p.seconds());
            List<Player> affected = new ArrayList<>();
            if (ipBased) {
                for (Player pl : proxy.getAllPlayers()) {
                    if (ModerationService.ip(pl).equals(t.ip())) {
                        affected.add(pl);
                    }
                }
            } else if (t.online() != null) {
                affected.add(t.online());
            }
            Punishment record = new Punishment(id, type, t.uuid(), t.name(), t.ip(), ipBased, p.reason(), name(src),
                    server(src), System.currentTimeMillis(), expires, true, null);
            String[] tags = {"target", t.name(), "operator", name(src), "duration", duration, "reason", p.reason(),
                    "id", String.valueOf(id)};
            switch (type) {
                case BAN -> {
                    affected.forEach(pl -> pl.disconnect(mod.banScreen(record)));
                    mod.announce(ipBased ? "ipban-announce" : "ban-announce", p.silent(), tags);
                }
                case MUTE -> {
                    affected.forEach(pl -> mod.setMute(pl.getUniqueId(), record));
                    affected.forEach(pl -> mod.blockIfMuted(pl));
                    mod.announce(ipBased ? "ipmute-announce" : "mute-announce", p.silent(), tags);
                }
                case KICK -> {
                    affected.forEach(pl -> pl.disconnect(Text.MM.deserialize(
                            configs.get().messages.getOrDefault("kick-screen", "kick-screen"),
                            Text.unparsed("reason", p.reason(), "operator", name(src)))));
                    mod.announce("kick-announce", p.silent(), tags);
                }
                case WARN -> {
                    mod.announce("warn-announce", p.silent(), tags);
                    return store.history(t.uuid(), Punishment.Type.WARN, 100).thenAccept(list -> {
                        long count = list.stream().filter(w -> w.active()).count();
                        affected.forEach(pl -> chat.send(pl, "warn-received", "operator", name(src),
                                "reason", p.reason(), "count", String.valueOf(count)));
                    });
                }
            }
            return CompletableFuture.completedFuture(null);
        }
    }

    // ------------------------------------------------------------------ revocar

    private final class Revoke implements SimpleCommand {
        private final Punishment.Type type;
        private final String perm;

        Revoke(Punishment.Type type, String perm) {
            this.type = type;
            this.perm = perm;
        }

        @Override
        public boolean hasPermission(Invocation inv) {
            return inv.source().hasPermission(P + perm);
        }

        @Override
        public void execute(Invocation inv) {
            CommandSource src = inv.source();
            if (inv.arguments().length == 0) {
                chat.send(src, "mod-usage-player", "command", inv.alias());
                return;
            }
            String targetName = inv.arguments()[0];
            boolean silent = inv.arguments().length > 1 && inv.arguments()[1].equalsIgnoreCase("-s");
            resolve(targetName).thenCompose(opt -> {
                if (opt.isEmpty()) {
                    chat.send(src, "mod-unknown-player", "target", targetName);
                    return CompletableFuture.completedFuture(null);
                }
                Target t = opt.get();
                return store.revoke(type, t.uuid(), name(src)).thenAccept(count -> {
                    if (count == 0) {
                        chat.send(src, type == Punishment.Type.BAN ? "mod-not-banned" : "mod-not-muted", "target", t.name());
                        return;
                    }
                    if (type == Punishment.Type.MUTE) {
                        mod.setMute(t.uuid(), null);
                    }
                    mod.announce(type == Punishment.Type.BAN ? "unban-announce" : "unmute-announce", silent,
                            "target", t.name(), "operator", name(src));
                });
            }).exceptionally(e -> {
                dbError(src, e);
                return null;
            });
        }
    }

    private final class Unwarn implements SimpleCommand {
        @Override
        public boolean hasPermission(Invocation inv) {
            return inv.source().hasPermission(P + "unwarn");
        }

        @Override
        public void execute(Invocation inv) {
            CommandSource src = inv.source();
            long id;
            try {
                id = Long.parseLong(inv.arguments().length == 0 ? "" : inv.arguments()[0].replace("#", ""));
            } catch (NumberFormatException e) {
                chat.send(src, "mod-usage-id", "command", inv.alias());
                return;
            }
            store.revokeById(id, Punishment.Type.WARN, name(src)).thenAccept(count -> {
                if (count == 0) {
                    chat.send(src, "mod-not-found-id");
                } else {
                    mod.announce("unwarn-announce", true, "id", String.valueOf(id), "operator", name(src));
                }
            }).exceptionally(e -> {
                dbError(src, e);
                return null;
            });
        }
    }

    // ------------------------------------------------------------------ consultas

    private String status(Punishment p, long now) {
        if (p.type() == Punishment.Type.KICK) {
            return "kick";
        }
        if (p.revokedBy() != null) {
            return "retirada por " + p.revokedBy();
        }
        if (!p.inEffect(now)) {
            return "vencida";
        }
        return p.isPermanent() ? "activa, permanente" : "activa, " + Durations.format(p.remainingSeconds(now));
    }

    private static String typeLabel(Punishment.Type t) {
        return switch (t) {
            case BAN -> "<red>BAN</red>";
            case MUTE -> "<gold>MUTE</gold>";
            case WARN -> "<yellow>WARN</yellow>";
            case KICK -> "<gray>KICK</gray>";
        };
    }

    private abstract class PlayerQuery implements SimpleCommand {
        @Override
        public List<String> suggest(Invocation inv) {
            return inv.arguments().length <= 1 ? names(inv.arguments().length == 0 ? "" : inv.arguments()[0]) : List.of();
        }

        @Override
        public void execute(Invocation inv) {
            CommandSource src = inv.source();
            if (inv.arguments().length == 0) {
                chat.send(src, "mod-usage-player", "command", inv.alias());
                return;
            }
            String targetName = inv.arguments()[0];
            resolve(targetName).thenCompose(opt -> {
                if (opt.isEmpty()) {
                    chat.send(src, "mod-unknown-player", "target", targetName);
                    return CompletableFuture.completedFuture(null);
                }
                return run(src, opt.get());
            }).exceptionally(e -> {
                dbError(src, e);
                return null;
            });
        }

        abstract CompletableFuture<Void> run(CommandSource src, Target t);
    }

    private final class History extends PlayerQuery {
        private final Punishment.Type only;

        History(Punishment.Type only) {
            this.only = only;
        }

        @Override
        public boolean hasPermission(Invocation inv) {
            return inv.source().hasPermission(P + "history");
        }

        @Override
        CompletableFuture<Void> run(CommandSource src, Target t) {
            return store.history(t.uuid(), only, 15).thenAccept(list -> {
                if (list.isEmpty()) {
                    chat.send(src, "history-empty", "target", t.name());
                    return;
                }
                chat.send(src, "history-header", "target", t.name(), "count", String.valueOf(list.size()));
                long now = System.currentTimeMillis();
                String line = configs.get().messages.getOrDefault("history-line", "history-line");
                for (Punishment p : list) {
                    src.sendMessage(Text.MM.deserialize(line.replace("<type>", typeLabel(p.type())), Text.unparsed(
                            "id", String.valueOf(p.id()), "date", ModerationService.date(p.created()),
                            "reason", p.reason(), "operator", p.operatorName(), "status", status(p, now))));
                }
            });
        }
    }

    private final class Check extends PlayerQuery {
        @Override
        public boolean hasPermission(Invocation inv) {
            return inv.source().hasPermission(P + "check");
        }

        @Override
        CompletableFuture<Void> run(CommandSource src, Target t) {
            long now = System.currentTimeMillis();
            var ban = store.active(Punishment.Type.BAN, t.uuid(), t.ip());
            var mute = store.active(Punishment.Type.MUTE, t.uuid(), t.ip());
            var warns = store.history(t.uuid(), Punishment.Type.WARN, 100);
            return CompletableFuture.allOf(ban, mute, warns).thenRun(() -> chat.send(src, "check-line",
                    "target", t.name(),
                    "ban", ban.join().map(b -> "#" + b.id() + " " + status(b, now)).orElse("no"),
                    "mute", mute.join().map(m -> "#" + m.id() + " " + status(m, now)).orElse("no"),
                    "warns", String.valueOf(warns.join().stream().filter(Punishment::active).count()),
                    "platform", PunishmentStore.isBedrockUuid(t.uuid()) ? "Bedrock" : "Java"));
        }
    }

    private final class Alts extends PlayerQuery {
        @Override
        public boolean hasPermission(Invocation inv) {
            return inv.source().hasPermission(P + "alts");
        }

        @Override
        CompletableFuture<Void> run(CommandSource src, Target t) {
            return store.alts(t.uuid()).thenCompose(list -> {
                if (list.isEmpty()) {
                    chat.send(src, "alts-empty", "target", t.name());
                    return CompletableFuture.completedFuture(null);
                }
                chat.send(src, "alts-header", "target", t.name());
                List<CompletableFuture<Void>> lines = new ArrayList<>();
                for (PunishmentStore.KnownPlayer k : list) {
                    lines.add(store.active(Punishment.Type.BAN, k.uuid(), null).thenAccept(ban -> chat.send(src, "alts-line",
                            "name", k.name(),
                            "platform", k.bedrock() ? "Bedrock" : "Java",
                            "date", ModerationService.date(k.lastSeen()),
                            "status", ban.map(b -> "[BANEADO #" + b.id() + "]").orElse(""))));
                }
                return CompletableFuture.allOf(lines.toArray(CompletableFuture[]::new));
            });
        }
    }

    private final class ActiveList implements SimpleCommand {
        private final Punishment.Type type;
        private final String title;

        ActiveList(Punishment.Type type, String title) {
            this.type = type;
            this.title = title;
        }

        @Override
        public boolean hasPermission(Invocation inv) {
            return inv.source().hasPermission(P + "list");
        }

        @Override
        public void execute(Invocation inv) {
            CommandSource src = inv.source();
            store.activeList(type, 20).thenAccept(list -> {
                chat.send(src, "list-header", "title", title, "count", String.valueOf(list.size()));
                long now = System.currentTimeMillis();
                for (Punishment p : list) {
                    chat.send(src, "list-line", "id", String.valueOf(p.id()), "target", p.targetName(),
                            "remaining", p.isPermanent() ? "permanente" : Durations.format(p.remainingSeconds(now)),
                            "reason", p.reason());
                }
            }).exceptionally(e -> {
                dbError(src, e);
                return null;
            });
        }
    }
}
