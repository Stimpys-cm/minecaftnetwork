package com.minecaftnetwork.core.velocity.moderation;

import com.minecaftnetwork.core.velocity.chat.ChatService;
import com.minecaftnetwork.core.velocity.config.ConfigManager;
import com.minecaftnetwork.core.velocity.config.CoreConfig;
import com.minecaftnetwork.core.velocity.social.BedrockUi;
import com.minecaftnetwork.core.velocity.util.Text;
import com.velocitypowered.api.command.CommandManager;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PostLoginEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * /reportar (report): cualquier jugador reporta a otro conectado, con un motivo de la lista o escrito.
 * /reportes: el staff (networkcore.staff) ve los reportes abiertos, va al servidor del jugador o los cierra.
 * Los textos del jugador nunca se interpretan como formato ni como comandos: se muestran tal cual.
 */
public final class Reports {

    public static final String PERM_STAFF = "networkcore.staff";

    private final Object plugin;
    private final ProxyServer proxy;
    private final ConfigManager configs;
    private final ChatService chat;
    private final ReportStore store;
    private final BedrockUi bedrock;
    private final Logger logger;
    private final Map<UUID, Long> cooldowns = new ConcurrentHashMap<>();

    public Reports(Object plugin, ProxyServer proxy, ConfigManager configs, ChatService chat, ReportStore store,
                   BedrockUi bedrock, Logger logger) {
        this.plugin = plugin;
        this.proxy = proxy;
        this.configs = configs;
        this.chat = chat;
        this.store = store;
        this.bedrock = bedrock;
        this.logger = logger;
    }

    private CoreConfig.Reports cfg() {
        CoreConfig.Reports r = configs.get().reports;
        return r == null ? new CoreConfig.Reports() : r;
    }

    private List<String> reasons() {
        List<String> r = cfg().reasons;
        return r == null || r.isEmpty() ? new CoreConfig.Reports().reasons : r;
    }

    public void register(CommandManager cm) {
        cm.register(cm.metaBuilder("reportar").aliases("report").plugin(plugin).build(), new ReportCommand());
        cm.register(cm.metaBuilder("reportes").aliases("reports").plugin(plugin).build(), new StaffCommand());
    }

    // ------------------------------------------------------------------ /reportar

    private final class ReportCommand implements SimpleCommand {
        @Override
        public void execute(Invocation inv) {
            if (!(inv.source() instanceof Player p)) {
                chat.send(inv.source(), "player-only");
                return;
            }
            if (!cfg().enabled) {
                chat.send(p, "report-disabled");
                return;
            }
            String[] a = inv.arguments();
            if (a.length == 0) {
                if (bedrock.isBedrock(p)) {
                    pickTarget(p);
                } else {
                    chat.send(p, "report-usage");
                }
                return;
            }
            if (a.length == 1) {
                chooseReason(p, a[0]);
                return;
            }
            submit(p, a[0], String.join(" ", Arrays.copyOfRange(a, 1, a.length)));
        }

        @Override
        public List<String> suggest(Invocation inv) {
            String[] a = inv.arguments();
            if (a.length <= 1) {
                String pre = a.length == 0 ? "" : a[0].toLowerCase(Locale.ROOT);
                return proxy.getAllPlayers().stream().map(Player::getUsername)
                        .filter(n -> n.toLowerCase(Locale.ROOT).startsWith(pre)).toList();
            }
            if (a.length == 2) {
                String pre = a[1].toLowerCase(Locale.ROOT);
                return reasons().stream().filter(r -> r.toLowerCase(Locale.ROOT).startsWith(pre)).toList();
            }
            return List.of();
        }
    }

    /** Bedrock sin argumentos: lista de jugadores conectados y luego el motivo. */
    private void pickTarget(Player p) {
        List<String> names = new ArrayList<>();
        for (Player other : proxy.getAllPlayers()) {
            if (!other.equals(p)) {
                names.add(other.getUsername());
            }
        }
        if (names.isEmpty()) {
            chat.send(p, "report-nobody");
            return;
        }
        names.sort(String.CASE_INSENSITIVE_ORDER);
        bedrock.dropdown(p, "<red>Reportar jugador", "¿A quién quieres reportar?", names,
                i -> chooseReason(p, names.get(i)));
    }

    private void chooseReason(Player p, String targetName) {
        Optional<Player> target = proxy.getPlayer(targetName);
        if (target.isEmpty()) {
            chat.send(p, "player-not-found", "target", targetName);
            return;
        }
        if (target.get().equals(p)) {
            chat.send(p, "report-self");
            return;
        }
        String name = target.get().getUsername();
        List<String> reasons = reasons();
        if (bedrock.isBedrock(p)) {
            List<String> buttons = new ArrayList<>();
            for (String r : reasons) {
                buttons.add("<yellow>" + Text.MM.escapeTags(r));
            }
            bedrock.menu(p, "<red>Reportar a " + name, "<gray>¿Por qué lo reportas?", buttons, i -> {
                if (i >= 0 && i < reasons.size()) {
                    submit(p, name, reasons.get(i));
                }
            });
            return;
        }
        Component line = chat.msg("report-choose-reason", "target", name);
        p.sendMessage(line);
        Component buttons = Component.empty();
        for (String r : reasons) {
            buttons = buttons.append(Component.space()).append(
                    Text.MM.deserialize(chat.rawMessage("report-reason-button"), Text.unparsed("reason", r))
                            .clickEvent(ClickEvent.runCommand("/reportar " + name + " " + r))
                            .hoverEvent(HoverEvent.showText(Text.MM.deserialize(chat.rawMessage("report-reason-hover")))));
        }
        p.sendMessage(buttons);
    }

    private void submit(Player p, String targetName, String rawReason) {
        Optional<Player> found = proxy.getPlayer(targetName);
        if (found.isEmpty()) {
            chat.send(p, "player-not-found", "target", targetName);
            return;
        }
        Player target = found.get();
        if (target.equals(p)) {
            chat.send(p, "report-self");
            return;
        }
        String reason = rawReason.replaceAll("\\s+", " ").trim();
        int max = Math.max(20, cfg().maxReasonLength);
        if (reason.length() > max) {
            reason = reason.substring(0, max);
        }
        if (reason.isEmpty()) {
            chooseReason(p, targetName);
            return;
        }
        long now = System.currentTimeMillis();
        Long until = cooldowns.get(p.getUniqueId());
        if (until != null && until > now && !p.hasPermission(PERM_STAFF)) {
            chat.send(p, "report-cooldown", "seconds", String.valueOf((until - now + 999) / 1000));
            return;
        }
        String server = target.getCurrentServer().map(s -> s.getServerInfo().getName()).orElse("?");
        String finalReason = reason;
        store.hasOpen(p.getUniqueId(), target.getUniqueId()).thenCompose(dup -> {
            if (dup) {
                chat.send(p, "report-duplicate", "target", target.getUsername());
                return java.util.concurrent.CompletableFuture.completedFuture(null);
            }
            cooldowns.put(p.getUniqueId(), now + Math.max(0, cfg().cooldownSeconds) * 1000L);
            return store.add(p.getUniqueId(), p.getUsername(), target.getUniqueId(), target.getUsername(), finalReason, server)
                    .thenAccept(this::announce);
        }).exceptionally(e -> {
            logger.error("No se pudo guardar un reporte", e);
            cooldowns.remove(p.getUniqueId());
            chat.send(p, "report-error");
            return null;
        });
    }

    private void announce(ReportStore.Report r) {
        logger.info("[Reporte #{}] {} reportó a {} en {}: {}", r.id(), r.reporterName(), r.targetName(), r.server(), r.reason());
        int staff = 0;
        for (Player s : proxy.getAllPlayers()) {
            if (s.hasPermission(PERM_STAFF)) {
                notifyStaff(s, r);
                staff++;
            }
        }
        String key = staff > 0 ? "report-sent" : "report-sent-nostaff";
        proxy.getPlayer(r.reporter()).ifPresent(p -> chat.send(p, key, "target", r.targetName()));
    }

    private Component button(String key, String hoverKey, String command) {
        return Text.MM.deserialize(chat.rawMessage(key))
                .clickEvent(ClickEvent.runCommand(command))
                .hoverEvent(HoverEvent.showText(Text.MM.deserialize(chat.rawMessage(hoverKey))));
    }

    private void notifyStaff(Player s, ReportStore.Report r) {
        s.sendMessage(chat.msg("report-staff", "id", String.valueOf(r.id()), "reporter", r.reporterName(),
                        "target", r.targetName(), "server", chat.prettyServer(r.server()), "reason", r.reason())
                .append(Component.space())
                .append(button("report-button-go", "report-hover-go", "/reportes ir " + r.id()))
                .append(Component.space())
                .append(button("report-button-close", "report-hover-close", "/reportes cerrar " + r.id())));
    }

    // ------------------------------------------------------------------ /reportes (staff)

    private final class StaffCommand implements SimpleCommand {
        @Override
        public boolean hasPermission(Invocation inv) {
            return inv.source().hasPermission(PERM_STAFF);
        }

        @Override
        public void execute(Invocation inv) {
            String[] a = inv.arguments();
            if (a.length == 0) {
                if (inv.source() instanceof Player p && bedrock.isBedrock(p)) {
                    bedrockList(p);
                } else {
                    list(inv.source());
                }
                return;
            }
            String sub = a[0].toLowerCase(Locale.ROOT);
            long id = -1;
            if (a.length > 1) {
                try {
                    id = Long.parseLong(a[1].replace("#", ""));
                } catch (NumberFormatException ignored) {
                    // id no válido
                }
            }
            if (id < 0 && (sub.equals("ir") || sub.equals("cerrar") || sub.equals("close") || sub.equals("goto"))) {
                chat.send(inv.source(), "reports-help");
                return;
            }
            switch (sub) {
                case "ir", "goto" -> {
                    if (inv.source() instanceof Player p) {
                        goTo(p, id);
                    } else {
                        chat.send(inv.source(), "player-only");
                    }
                }
                case "cerrar", "close" -> close(inv.source(), id);
                default -> chat.send(inv.source(), "reports-help");
            }
        }

        @Override
        public List<String> suggest(Invocation inv) {
            String[] a = inv.arguments();
            if (a.length <= 1) {
                String pre = a.length == 0 ? "" : a[0].toLowerCase(Locale.ROOT);
                return List.of("ir", "cerrar").stream().filter(s -> s.startsWith(pre)).toList();
            }
            return List.of();
        }
    }

    private static String ago(long created) {
        long min = Math.max(0, (System.currentTimeMillis() - created) / 60000);
        if (min < 1) {
            return "ahora";
        }
        if (min < 60) {
            return "hace " + min + " min";
        }
        long h = min / 60;
        return h < 48 ? "hace " + h + " h" : "hace " + (h / 24) + " días";
    }

    private void list(com.velocitypowered.api.command.CommandSource to) {
        store.open(15).thenAccept(list -> {
            if (list.isEmpty()) {
                chat.send(to, "reports-empty");
                return;
            }
            chat.send(to, "reports-header", "count", String.valueOf(list.size()));
            for (ReportStore.Report r : list) {
                to.sendMessage(Text.MM.deserialize(chat.rawMessage("reports-line"), Text.unparsed(
                                "id", String.valueOf(r.id()), "target", r.targetName(), "reporter", r.reporterName(),
                                "reason", r.reason(), "ago", ago(r.created()), "server", chat.prettyServer(r.server())))
                        .append(Component.space())
                        .append(button("report-button-go", "report-hover-go", "/reportes ir " + r.id()))
                        .append(Component.space())
                        .append(button("report-button-close", "report-hover-close", "/reportes cerrar " + r.id())));
            }
        }).exceptionally(e -> {
            logger.error("No se pudieron leer los reportes", e);
            chat.send(to, "report-error");
            return null;
        });
    }

    private void bedrockList(Player p) {
        store.open(15).thenAccept(list -> {
            if (list.isEmpty()) {
                chat.send(p, "reports-empty");
                return;
            }
            List<String> buttons = new ArrayList<>();
            for (ReportStore.Report r : list) {
                buttons.add("<red>#" + r.id() + " <white>" + r.targetName() + "\n<gray>"
                        + Text.MM.escapeTags(r.reason()) + " · " + ago(r.created()));
            }
            bedrock.menu(p, "<red>Reportes abiertos", "<gray>Toca uno para ir o cerrarlo.", buttons, i -> {
                if (i < 0 || i >= list.size()) {
                    return;
                }
                ReportStore.Report r = list.get(i);
                bedrock.menu(p, "<red>Reporte #" + r.id(),
                        "<gray>Jugador: <white>" + r.targetName() + "\n<gray>Lo reportó: <white>" + r.reporterName()
                                + "\n<gray>Servidor: <white>" + chat.prettyServer(r.server())
                                + "\n<gray>Motivo: <yellow>" + Text.MM.escapeTags(r.reason())
                                + "\n<gray>" + ago(r.created()),
                        List.of("<aqua>Ir al servidor", "<green>Cerrar reporte", "<gray>Volver"), k -> {
                            switch (k) {
                                case 0 -> goTo(p, r.id());
                                case 1 -> close(p, r.id());
                                case 2 -> bedrockList(p);
                                default -> { }
                            }
                        });
            });
        }).exceptionally(e -> {
            logger.error("No se pudieron leer los reportes", e);
            chat.send(p, "report-error");
            return null;
        });
    }

    private void goTo(Player staff, long id) {
        store.get(id).thenAccept(opt -> {
            if (opt.isEmpty()) {
                chat.send(staff, "report-not-found", "id", String.valueOf(id));
                return;
            }
            ReportStore.Report r = opt.get();
            Optional<Player> target = proxy.getPlayer(r.target());
            if (target.isEmpty()) {
                chat.send(staff, "report-target-offline", "target", r.targetName());
                return;
            }
            Optional<RegisteredServer> server = target.get().getCurrentServer().map(s -> s.getServer());
            if (server.isEmpty()) {
                chat.send(staff, "report-target-offline", "target", r.targetName());
                return;
            }
            String name = server.get().getServerInfo().getName();
            chat.send(staff, "report-goto", "server", chat.prettyServer(name), "target", r.targetName());
            boolean same = staff.getCurrentServer().map(s -> s.getServerInfo().getName().equals(name)).orElse(false);
            if (!same) {
                staff.createConnectionRequest(server.get()).fireAndForget();
            }
        }).exceptionally(e -> {
            logger.error("No se pudo leer el reporte #" + id, e);
            chat.send(staff, "report-error");
            return null;
        });
    }

    private void close(com.velocitypowered.api.command.CommandSource who, long id) {
        String staffName = who instanceof Player p ? p.getUsername() : "Consola";
        store.close(id, staffName).thenAccept(opt -> {
            if (opt.isEmpty()) {
                chat.send(who, "report-not-found", "id", String.valueOf(id));
                return;
            }
            ReportStore.Report r = opt.get();
            logger.info("[Reporte #{}] cerrado por {}", r.id(), staffName);
            chat.send(who, "report-closed", "id", String.valueOf(r.id()), "target", r.targetName());
            proxy.getPlayer(r.reporter()).ifPresent(rep -> chat.send(rep, "report-closed-reporter", "target", r.targetName()));
        }).exceptionally(e -> {
            logger.error("No se pudo cerrar el reporte #" + id, e);
            chat.send(who, "report-error");
            return null;
        });
    }

    // ------------------------------------------------------------------ avisos al staff

    @Subscribe
    public void onLogin(PostLoginEvent e) {
        Player p = e.getPlayer();
        if (!cfg().enabled || !p.hasPermission(PERM_STAFF)) {
            return;
        }
        proxy.getScheduler().buildTask(plugin, () -> store.countOpen().thenAccept(n -> {
            if (n > 0 && p.isActive()) {
                chat.send(p, "report-pending-join", "count", String.valueOf(n));
            }
        }).exceptionally(ex -> null)).delay(4, TimeUnit.SECONDS).schedule();
    }
}
