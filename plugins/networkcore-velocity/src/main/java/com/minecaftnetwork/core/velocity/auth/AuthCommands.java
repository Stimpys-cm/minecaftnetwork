package com.minecaftnetwork.core.velocity.auth;

import com.velocitypowered.api.command.CommandManager;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;

/** /login, /register, /premium, /nopremium, /cambiarclave y /cuentas (staff). */
public final class AuthCommands {

    public static final String PERM_ADMIN = "networkcore.auth.admin";
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());

    private final ProxyServer proxy;
    private final AuthService auth;

    public AuthCommands(ProxyServer proxy, AuthService auth) {
        this.proxy = proxy;
        this.auth = auth;
    }

    public void register(CommandManager cm, Object plugin) {
        cm.register(cm.metaBuilder("login").aliases("log", "iniciar").plugin(plugin).build(), player((p, a) -> {
            if (a.length != 1) {
                p.sendMessage(auth.msg("auth-login-usage"));
                return;
            }
            auth.login(p, a[0]);
        }));
        cm.register(cm.metaBuilder("register").aliases("reg", "registrar", "registrarse").plugin(plugin).build(),
                player((p, a) -> {
                    if (a.length != 2) {
                        p.sendMessage(auth.msg("auth-register-usage"));
                        return;
                    }
                    auth.register(p, a[0], a[1]);
                }));
        cm.register(cm.metaBuilder("premium").plugin(plugin).build(), player((p, a) -> {
            if (auth.isBedrock(p)) {
                p.sendMessage(auth.msg("premium-bedrock"));
                return;
            }
            AuthService.Session s = auth.session(p);
            AuthStore.Account acc = s == null ? null : s.account;
            if (acc == null || !s.loggedIn) {
                p.sendMessage(auth.msg("auth-need-login"));
            } else if (acc.premium) {
                p.sendMessage(auth.msg("premium-already"));
            } else if (acc.premiumPending) {
                p.sendMessage(auth.msg("premium-pending"));
            } else if (a.length == 1 && isConfirm(a[0])) {
                auth.requestPremium(p);
            } else {
                p.sendMessage(auth.msg("premium-info"));
            }
        }));
        cm.register(cm.metaBuilder("nopremium").aliases("cracked").plugin(plugin).build(), player((p, a) -> {
            if (auth.isBedrock(p)) {
                p.sendMessage(auth.msg("premium-bedrock"));
                return;
            }
            AuthService.Session s = auth.session(p);
            AuthStore.Account acc = s == null ? null : s.account;
            if (acc == null || !s.loggedIn) {
                p.sendMessage(auth.msg("auth-need-login"));
            } else if (!acc.premium) {
                p.sendMessage(auth.msg("nopremium-not-premium"));
            } else if (a.length == 1 && isConfirm(a[0])) {
                auth.removePremium(p);
            } else {
                p.sendMessage(auth.msg("nopremium-info"));
            }
        }));
        cm.register(cm.metaBuilder("cambiarclave").aliases("changepassword", "changepass", "cambiarcontrasena")
                .plugin(plugin).build(), player((p, a) -> {
            if (auth.isBedrock(p)) {
                p.sendMessage(auth.msg("premium-bedrock"));
                return;
            }
            AuthService.Session s = auth.session(p);
            AuthStore.Account acc = s == null ? null : s.account;
            if (acc == null || !s.loggedIn) {
                p.sendMessage(auth.msg("auth-need-login"));
                return;
            }
            boolean noPassword = acc.password == null;
            if (a.length != 2) {
                p.sendMessage(auth.msg(noPassword ? "changepass-usage-new" : "changepass-usage"));
                return;
            }
            if (noPassword) {
                if (!a[0].equals(a[1])) {
                    p.sendMessage(auth.msg("auth-pass-mismatch"));
                    return;
                }
                auth.changePassword(p, null, a[0]);
            } else {
                auth.changePassword(p, a[0], a[1]);
            }
        }));
        cm.register(cm.metaBuilder("cuentas").aliases("authadmin").plugin(plugin).build(), new Admin());
    }

    private static boolean isConfirm(String s) {
        String l = s.toLowerCase(Locale.ROOT);
        return l.equals("confirmar") || l.equals("confirm") || l.equals("si") || l.equals("sí");
    }

    /** Comando solo para jugadores, sin autocompletar (no queremos sugerir contraseñas ni nombres). */
    private SimpleCommand player(BiConsumer<Player, String[]> action) {
        return new SimpleCommand() {
            @Override
            public void execute(Invocation inv) {
                if (!(inv.source() instanceof Player p)) {
                    inv.source().sendMessage(auth.msg("player-only"));
                    return;
                }
                if (!auth.enabled() || !auth.hasStore()) {
                    p.sendMessage(auth.msg("auth-unavailable"));
                    return;
                }
                action.accept(p, inv.arguments());
            }

            @Override
            public List<String> suggest(Invocation inv) {
                return List.of();
            }
        };
    }

    /** /cuentas info|clave|premium|borrar para el staff con networkcore.auth.admin (también la consola). */
    private final class Admin implements SimpleCommand {

        @Override
        public boolean hasPermission(Invocation inv) {
            return inv.source().hasPermission(PERM_ADMIN);
        }

        @Override
        public List<String> suggest(Invocation inv) {
            String[] a = inv.arguments();
            if (a.length <= 1) {
                String pre = a.length == 0 ? "" : a[0].toLowerCase(Locale.ROOT);
                return List.of("info", "clave", "premium", "borrar").stream().filter(s -> s.startsWith(pre)).toList();
            }
            if (a.length == 2) {
                String pre = a[1].toLowerCase(Locale.ROOT);
                return proxy.getAllPlayers().stream().map(Player::getUsername)
                        .filter(n -> n.toLowerCase(Locale.ROOT).startsWith(pre)).sorted().toList();
            }
            if (a.length == 3 && a[0].equalsIgnoreCase("premium")) {
                return List.of("si", "no");
            }
            return List.of();
        }

        @Override
        public void execute(Invocation inv) {
            CommandSource src = inv.source();
            String[] a = inv.arguments();
            if (!auth.hasStore()) {
                src.sendMessage(auth.msg("auth-unavailable"));
                return;
            }
            if (a.length < 2) {
                src.sendMessage(auth.msg("authadmin-usage"));
                return;
            }
            String sub = a[0].toLowerCase(Locale.ROOT);
            String name = a[1];
            String key = AuthRules.key(name);
            AuthStore store = auth.store();
            store.find(key).whenComplete((acc, err) -> {
                if (err != null) {
                    src.sendMessage(auth.msg("auth-error"));
                    return;
                }
                if (acc == null) {
                    src.sendMessage(auth.msg("authadmin-not-found", "name", name));
                    return;
                }
                switch (sub) {
                    case "info" -> src.sendMessage(auth.msg("authadmin-info",
                            "name", acc.name,
                            "uuid", acc.uuid.toString(),
                            "type", type(acc),
                            "created", date(acc.created),
                            "last", date(acc.lastLogin),
                            "regip", acc.regIp == null ? "-" : acc.regIp,
                            "lastip", acc.lastIp == null ? "-" : acc.lastIp));
                    case "borrar", "delete" -> store.delete(key).whenComplete((ok, e) -> {
                        if (e != null) {
                            src.sendMessage(auth.msg("auth-error"));
                            return;
                        }
                        auth.kickIfOnline(acc.name);
                        src.sendMessage(auth.msg("authadmin-deleted", "name", acc.name));
                    });
                    case "clave", "password" -> {
                        if (a.length != 3) {
                            src.sendMessage(auth.msg("authadmin-usage"));
                            return;
                        }
                        String problem = AuthRules.passwordProblem(a[2], acc.name, auth.cfg().minPasswordLength,
                                auth.cfg().maxPasswordLength);
                        if (problem != null) {
                            src.sendMessage(auth.msg(problem, "min", Integer.toString(auth.cfg().minPasswordLength),
                                    "max", Integer.toString(auth.cfg().maxPasswordLength)));
                            return;
                        }
                        int iterations = auth.cfg().hashIterations;
                        java.util.concurrent.CompletableFuture
                                .supplyAsync(() -> PasswordHasher.hash(a[2], iterations))
                                .thenCompose(h -> store.setPassword(key, h))
                                .whenComplete((v, e) -> src.sendMessage(e != null
                                        ? auth.msg("auth-error")
                                        : auth.msg("authadmin-password-set", "name", acc.name)));
                    }
                    case "premium" -> {
                        if (a.length != 3) {
                            src.sendMessage(auth.msg("authadmin-usage"));
                            return;
                        }
                        boolean on = isConfirm(a[2]);
                        if (!on && acc.password == null) {
                            src.sendMessage(auth.msg("authadmin-premium-need-password", "name", acc.name));
                            return;
                        }
                        // Al activar, el UUID de Mojang se fija la próxima vez que entre verificado.
                        store.setPremium(key, on, on ? acc.premiumUuid : null).whenComplete((v, e) -> {
                            if (e != null) {
                                src.sendMessage(auth.msg("auth-error"));
                                return;
                            }
                            auth.kickIfOnline(acc.name);
                            src.sendMessage(auth.msg("authadmin-premium-set", "name", acc.name,
                                    "type", on ? "premium" : "con contraseña"));
                        });
                    }
                    default -> src.sendMessage(auth.msg("authadmin-usage"));
                }
            });
        }

        private String type(AuthStore.Account acc) {
            if (acc.premium) {
                return acc.password == null ? "premium (sin contraseña)" : "premium (con contraseña de respaldo)";
            }
            return acc.premiumPending ? "con contraseña (premium pendiente)" : "con contraseña";
        }

        private String date(long millis) {
            return millis <= 0 ? "-" : DATE.format(Instant.ofEpochMilli(millis));
        }
    }
}
