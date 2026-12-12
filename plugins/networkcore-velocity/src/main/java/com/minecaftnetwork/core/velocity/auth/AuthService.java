package com.minecaftnetwork.core.velocity.auth;

import com.minecaftnetwork.core.velocity.config.ConfigManager;
import com.minecaftnetwork.core.velocity.config.CoreConfig;
import com.minecaftnetwork.core.velocity.social.BedrockUi;
import com.minecaftnetwork.core.velocity.util.Text;
import com.velocitypowered.api.event.EventTask;
import com.velocitypowered.api.event.ResultedEvent;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.LoginEvent;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.connection.PostLoginEvent;
import com.velocitypowered.api.event.connection.PreLoginEvent;
import com.velocitypowered.api.event.player.GameProfileRequestEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.event.player.ServerPreConnectEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.scheduler.ScheduledTask;
import com.velocitypowered.api.util.GameProfile;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.slf4j.Logger;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Cuentas de la network en el proxy (online-mode = false en velocity.toml).
 *
 * <ul>
 *   <li>Java no premium: /register la primera vez y /login las siguientes. Mientras no inicia sesión solo puede
 *       estar en el lobby, quieto y a ciegas (NetworkCore-Paper lo bloquea), sin chat ni comandos.</li>
 *   <li>/premium: la cuenta pasa a verificarse con Mojang (sin contraseña). Conserva su UUID, así que no pierde
 *       rango, Survival ni amigos.</li>
 *   <li>Quien ya jugaba cuando la network era solo premium se reconoce por su UUID original (mcn_players o
 *       LuckPerms) y entra verificado por Mojang con el mismo UUID de siempre, sin registrarse.</li>
 *   <li>Bedrock por Floodgate: nunca pide contraseña.</li>
 *   <li>Si MariaDB no responde, todo Java se verifica con Mojang (como antes): los premium entran y los no premium
 *       esperan a que vuelva la base de datos. Nunca deja entrar a alguien sin verificar.</li>
 * </ul>
 */
public final class AuthService {

    public static final MinecraftChannelIdentifier LOCK_CHANNEL = MinecraftChannelIdentifier.create("mcn", "auth");

    /** Cómo se decidió verificar a quien está entrando (entre PreLogin y PostLogin). */
    enum Mode {
        /** Cuenta premium: Mojang la verifica. */
        PREMIUM,
        /** Pidió /premium: se intenta con Mojang; si funciona queda premium. */
        PENDING,
        /** Jugaba cuando la network era solo premium: se crea su cuenta premium con su UUID original. */
        MIGRATE,
        /** Cuenta premium que cambió de nombre en Mojang. */
        RENAME,
        /** Sin base de datos: todos los Java se verifican con Mojang. */
        FALLBACK,
        /** Cuenta con contraseña: /login. */
        REGISTERED,
        /** Nombre nuevo: /register. */
        NEW
    }

    static final class Plan {
        final long created = System.currentTimeMillis();
        Mode mode;
        AuthStore.Account account;
        boolean authenticated;
        String deny;
        String denyName;
        boolean premiumActivated;
        boolean premiumCancelled;
    }

    static final class Session {
        final UUID uuid;
        final String name;
        final String ip;
        final boolean bedrock;
        volatile AuthStore.Account account;
        volatile boolean loggedIn;
        final AtomicBoolean busy = new AtomicBoolean();
        volatile int failures;
        volatile ScheduledTask reminder;
        volatile ScheduledTask timeout;

        Session(Player p, String ip, boolean bedrock, AuthStore.Account account, boolean loggedIn) {
            this.uuid = p.getUniqueId();
            this.name = p.getUsername();
            this.ip = ip;
            this.bedrock = bedrock;
            this.account = account;
            this.loggedIn = loggedIn;
        }

        void cancelTasks() {
            ScheduledTask r = reminder;
            ScheduledTask t = timeout;
            if (r != null) {
                r.cancel();
            }
            if (t != null) {
                t.cancel();
            }
            reminder = null;
            timeout = null;
        }
    }

    private final Object plugin;
    private final ProxyServer proxy;
    private final ConfigManager configs;
    private final AuthStore store;
    private final BedrockUi bedrock;
    private final Logger logger;
    private final MojangLookup mojang = new MojangLookup();
    private final ExecutorService hashing = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "NetworkCore-Auth");
        t.setDaemon(true);
        return t;
    });

    private final Map<String, Plan> plans = new ConcurrentHashMap<>();
    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();
    private final Map<String, Integer> pendingTries = new ConcurrentHashMap<>();
    private final Map<String, Deque<Long>> ipFailures = new ConcurrentHashMap<>();

    /** store == null: sin MariaDB (modo de respaldo, todo Java por Mojang). */
    public AuthService(Object plugin, ProxyServer proxy, ConfigManager configs, AuthStore store, BedrockUi bedrock,
                       Logger logger) {
        this.plugin = plugin;
        this.proxy = proxy;
        this.configs = configs;
        this.store = store;
        this.bedrock = bedrock;
        this.logger = logger;
    }

    CoreConfig.Auth cfg() {
        return configs.get().auth;
    }

    public boolean enabled() {
        return cfg().enabled;
    }

    boolean hasStore() {
        return store != null;
    }

    AuthStore store() {
        return store;
    }

    // ------------------------------------------------------------------ entrada

    /** Después de Floodgate y de ConnectionGuard: decide si Mojang verifica o si se pedirá contraseña. */
    @Subscribe(priority = -1000)
    public EventTask onPreLogin(PreLoginEvent event) {
        if (!enabled() || !event.getResult().isAllowed() || event.getResult().isForceOfflineMode()) {
            return null; // Floodgate marca a los de Bedrock como offline: no se tocan.
        }
        String name = event.getUsername();
        if (!AuthRules.validJavaName(name)) {
            return null; // Se decide en PostLogin (Bedrock pasa, Java con nombre inválido no).
        }
        String ip = event.getConnection().getRemoteAddress().getAddress().getHostAddress();
        if (ipBlocked(ip)) {
            event.setResult(PreLoginEvent.PreLoginComponentResult.denied(plain("auth-ip-blocked")));
            return null;
        }
        String key = AuthRules.key(name);
        if (store == null) {
            Plan plan = new Plan();
            plan.mode = Mode.FALLBACK;
            plans.put(key, plan);
            event.setResult(PreLoginEvent.PreLoginComponentResult.forceOnlineMode());
            return null;
        }
        return EventTask.async(() -> {
            Plan plan = new Plan();
            try {
                decide(plan, name, key);
            } catch (RuntimeException e) {
                logger.error("No se pudo revisar la cuenta de {}; se verifica con Mojang: {}", name, e.toString());
                plan = new Plan();
                plan.mode = Mode.FALLBACK;
            }
            plans.put(key, plan);
            event.setResult(switch (plan.mode) {
                case REGISTERED, NEW -> PreLoginEvent.PreLoginComponentResult.forceOfflineMode();
                default -> PreLoginEvent.PreLoginComponentResult.forceOnlineMode();
            });
        });
    }

    private void decide(Plan plan, String name, String key) {
        AuthStore.Account acc = store.find(key).join();
        if (acc != null) {
            plan.account = acc;
            if (acc.premium) {
                plan.mode = Mode.PREMIUM;
            } else if (acc.premiumPending) {
                int tries = pendingTries.merge(key, 1, Integer::sum);
                if (tries > 2) {
                    // Dos intentos con Mojang sin éxito: no es original (o se equivocó). Vuelve a contraseña.
                    store.setPending(key, false).join();
                    acc.premiumPending = false;
                    pendingTries.remove(key);
                    plan.mode = Mode.REGISTERED;
                    plan.premiumCancelled = true;
                } else {
                    plan.mode = Mode.PENDING;
                }
            } else {
                plan.mode = Mode.REGISTERED;
            }
            return;
        }
        if (store.knownPremiumUuid(key).join() != null) {
            plan.mode = Mode.MIGRATE;
            return;
        }
        if (cfg().detectPremiumRenames) {
            MojangLookup.Result r = mojang.lookup(name).join();
            if (r.found()) {
                AuthStore.Account renamed = store.findByPremiumUuid(r.uuid()).join();
                if (renamed != null && renamed.premium) {
                    plan.mode = Mode.RENAME;
                    plan.account = renamed;
                    return;
                }
            }
        }
        plan.mode = Mode.NEW;
    }

    /** Pone el UUID guardado en la cuenta (así nunca cambia, sea premium o no). Después de Floodgate. */
    @Subscribe(priority = -1000)
    public void onGameProfile(GameProfileRequestEvent event) {
        Plan plan = plans.get(AuthRules.key(event.getUsername()));
        if (plan == null || plan.mode == null) {
            return;
        }
        AuthStore.Account acc = plan.account;
        GameProfile profile = event.getGameProfile();
        switch (plan.mode) {
            case PREMIUM, PENDING, RENAME -> {
                if (!event.isOnlineMode()) {
                    plan.deny = "auth-error";
                    return;
                }
                UUID mojangId = event.getOriginalProfile().getId();
                if (acc.premiumUuid != null && !acc.premiumUuid.equals(mojangId)) {
                    plan.deny = "auth-premium-owner-changed";
                    return;
                }
                if (plan.mode == Mode.RENAME) {
                    String oldKey = acc.key();
                    acc.name = event.getOriginalProfile().getName();
                    store.rename(oldKey, acc.name).exceptionally(this::logDb);
                    logger.info("Cuenta premium {} cambió de nombre a {}.", oldKey, acc.name);
                } else if (plan.mode == Mode.PENDING || acc.premiumUuid == null) {
                    plan.premiumActivated = plan.mode == Mode.PENDING;
                    acc.premium = true;
                    acc.premiumPending = false;
                    acc.premiumUuid = mojangId;
                    pendingTries.remove(acc.key());
                    store.setPremium(acc.key(), true, mojangId).exceptionally(this::logDb);
                }
                event.setGameProfile(profile.withId(acc.uuid));
                plan.authenticated = true;
            }
            case MIGRATE -> {
                if (!event.isOnlineMode()) {
                    plan.deny = "auth-error";
                    return;
                }
                GameProfile original = event.getOriginalProfile();
                AuthStore.Account a = new AuthStore.Account();
                a.name = original.getName();
                a.uuid = original.getId();
                a.premium = true;
                a.premiumUuid = original.getId();
                a.created = System.currentTimeMillis();
                plan.account = a;
                plan.authenticated = true;
                store.insert(a).exceptionally(e -> {
                    logDb(e);
                    return false;
                });
            }
            case FALLBACK -> plan.authenticated = event.isOnlineMode();
            case REGISTERED -> {
                if (!acc.name.equals(event.getUsername())) {
                    plan.deny = "auth-name-case";
                    plan.denyName = acc.name;
                    return;
                }
                event.setGameProfile(profile.withId(acc.uuid));
            }
            case NEW -> {
                // UUID offline normal de Velocity.
            }
        }
    }

    @Subscribe(priority = Short.MAX_VALUE)
    public void onLogin(LoginEvent event) {
        Plan plan = plans.get(AuthRules.key(event.getPlayer().getUsername()));
        if (plan != null && plan.deny != null) {
            event.setResult(ResultedEvent.ComponentResult.denied(
                    plain(plan.deny, "name", plan.denyName == null ? "" : plan.denyName,
                            "discord", configs.get().network.discord)));
        }
    }

    @Subscribe
    public void onPostLogin(PostLoginEvent event) {
        Player p = event.getPlayer();
        String key = AuthRules.key(p.getUsername());
        Plan plan = plans.remove(key);
        if (!enabled()) {
            return;
        }
        String ip = ip(p);
        // Bedrock (Floodgate): su UUID empieza con ceros, o es una cuenta vinculada que Floodgate reconoce.
        if (bedrock.isBedrock(p) || (plan == null && p.getUniqueId().getMostSignificantBits() == 0)) {
            sessions.put(p.getUniqueId(), new Session(p, ip, true, null, true));
            return;
        }
        if (plan == null || plan.mode == null) {
            // Java sin pasar por PreLogin (nombre inválido): no se deja entrar sin cuenta.
            p.disconnect(plain("auth-invalid-name"));
            return;
        }
        Session s = new Session(p, ip, false, plan.account, plan.authenticated);
        sessions.put(p.getUniqueId(), s);
        if (s.loggedIn) {
            if (plan.premiumActivated) {
                p.sendMessage(msg("auth-premium-activated"));
            } else if (plan.mode != Mode.FALLBACK) {
                p.sendMessage(msg("auth-premium-welcome"));
            }
            touch(s);
            return;
        }
        if (plan.premiumCancelled) {
            p.sendMessage(msg("auth-premium-cancelled"));
        }
        AuthStore.Account acc = s.account;
        int sessionMinutes = cfg().sessionMinutes;
        if (acc != null && acc.password != null && sessionMinutes > 0 && ip.equals(acc.lastIp)
                && System.currentTimeMillis() - acc.lastLogin < TimeUnit.MINUTES.toMillis(sessionMinutes)) {
            s.loggedIn = true;
            p.sendMessage(msg("auth-session-resumed"));
            touch(s);
            return;
        }
        startPrompt(p, s);
    }

    private void startPrompt(Player p, Session s) {
        boolean register = s.account == null || s.account.password == null;
        Title.Times times = Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(8), Duration.ofMillis(600));
        Runnable remind = () -> {
            if (s.loggedIn) {
                return;
            }
            p.showTitle(Title.title(
                    plain(register ? "auth-register-title" : "auth-login-title"),
                    plain(register ? "auth-register-subtitle" : "auth-login-subtitle"),
                    times));
            p.sendMessage(register
                    ? msg("auth-register-reminder", "min", Integer.toString(cfg().minPasswordLength))
                    : msg("auth-login-reminder"));
            sendLock(p, true); // por si el primer aviso al servidor se perdió
        };
        s.reminder = proxy.getScheduler().buildTask(plugin, remind)
                .delay(1, TimeUnit.SECONDS).repeat(10, TimeUnit.SECONDS).schedule();
        s.timeout = proxy.getScheduler().buildTask(plugin, () -> {
            if (!s.loggedIn) {
                p.disconnect(plain("auth-timeout"));
            }
        }).delay(Math.max(15, cfg().loginTimeoutSeconds), TimeUnit.SECONDS).schedule();
    }

    @Subscribe
    public void onDisconnect(DisconnectEvent event) {
        Session s = sessions.remove(event.getPlayer().getUniqueId());
        if (s != null) {
            s.cancelTasks();
        }
    }

    // ------------------------------------------------------------------ mientras no inicia sesión

    /** Sin sesión solo puede ir a los servidores de authServers (el lobby). */
    @Subscribe(priority = Short.MAX_VALUE)
    public void onServerPreConnect(ServerPreConnectEvent event) {
        Session s = sessions.get(event.getPlayer().getUniqueId());
        if (s == null || s.loggedIn) {
            return;
        }
        Optional<RegisteredServer> target = event.getResult().getServer();
        if (target.isEmpty() || isAuthServer(target.get().getServerInfo().getName())) {
            return;
        }
        Optional<RegisteredServer> lobby = cfg().authServers.stream()
                .map(proxy::getServer).flatMap(Optional::stream).findFirst();
        if (event.getPreviousServer() == null && lobby.isPresent()) {
            event.setResult(ServerPreConnectEvent.ServerResult.allowed(lobby.get()));
        } else {
            event.setResult(ServerPreConnectEvent.ServerResult.denied());
            event.getPlayer().sendMessage(msg("auth-need-login"));
        }
    }

    @Subscribe
    public void onServerPostConnect(ServerPostConnectEvent event) {
        Session s = sessions.get(event.getPlayer().getUniqueId());
        if (s != null && !s.loggedIn) {
            sendLock(event.getPlayer(), true);
        }
    }

    /** Sin sesión solo /login y /register. Va antes que el resto (moderación, etc.). */
    @Subscribe(priority = Short.MAX_VALUE)
    public void onCommand(CommandExecuteEvent event) {
        if (!(event.getCommandSource() instanceof Player p)) {
            return;
        }
        Session s = sessions.get(p.getUniqueId());
        if (s == null || s.loggedIn) {
            return;
        }
        String cmd = event.getCommand().trim();
        int space = cmd.indexOf(' ');
        String label = (space < 0 ? cmd : cmd.substring(0, space)).toLowerCase(Locale.ROOT);
        if (label.startsWith("/")) {
            label = label.substring(1);
        }
        if (cfg().allowedCommands.contains(label)) {
            return;
        }
        event.setResult(CommandExecuteEvent.CommandResult.denied());
        p.sendMessage(msg("auth-need-login"));
    }

    /** El canal de bloqueo solo lo usa el proxy hacia los servidores: nunca se acepta desde un cliente. */
    @Subscribe(priority = Short.MAX_VALUE)
    public void onPluginMessage(PluginMessageEvent event) {
        if (event.getIdentifier().equals(LOCK_CHANNEL)) {
            event.setResult(PluginMessageEvent.ForwardResult.handled());
        }
    }

    /** Para el chat (lo llama ChatService): true si no puede hablar todavía (y ya se le avisó). */
    public boolean blockChat(Player p) {
        Session s = sessions.get(p.getUniqueId());
        if (s == null || s.loggedIn) {
            return false;
        }
        p.sendMessage(msg("auth-need-login"));
        return true;
    }

    public boolean isLoggedIn(Player p) {
        Session s = sessions.get(p.getUniqueId());
        return s == null || s.loggedIn;
    }

    // ------------------------------------------------------------------ acciones de los comandos

    Session session(Player p) {
        return sessions.get(p.getUniqueId());
    }

    boolean isBedrock(Player p) {
        Session s = sessions.get(p.getUniqueId());
        return (s != null && s.bedrock) || bedrock.isBedrock(p);
    }

    void login(Player p, String password) {
        Session s = sessions.get(p.getUniqueId());
        if (s == null || s.loggedIn) {
            p.sendMessage(msg("auth-already-logged"));
            return;
        }
        AuthStore.Account acc = s.account;
        if (acc == null) {
            p.sendMessage(msg("auth-not-registered"));
            return;
        }
        if (acc.password == null) {
            p.sendMessage(msg("auth-no-password"));
            return;
        }
        if (ipBlocked(s.ip)) {
            p.disconnect(plain("auth-ip-blocked"));
            return;
        }
        if (!s.busy.compareAndSet(false, true)) {
            p.sendMessage(msg("auth-wait"));
            return;
        }
        String stored = acc.password;
        int iterations = cfg().hashIterations;
        CompletableFuture.supplyAsync(() -> PasswordHasher.verify(password, stored), hashing)
                .whenComplete((ok, err) -> {
                    s.busy.set(false);
                    if (err != null) {
                        logger.error("Error al revisar la contraseña de {}", s.name, err);
                        p.sendMessage(msg("auth-error"));
                        return;
                    }
                    if (!ok) {
                        failed(p, s);
                        return;
                    }
                    if (PasswordHasher.needsRehash(stored, iterations)) {
                        CompletableFuture.supplyAsync(() -> PasswordHasher.hash(password, iterations), hashing)
                                .thenCompose(h -> {
                                    acc.password = h;
                                    return store.setPassword(acc.key(), h);
                                })
                                .exceptionally(this::logDb);
                    }
                    completeLogin(p, s, "auth-logged-in");
                });
    }

    private void failed(Player p, Session s) {
        recordIpFailure(s.ip);
        s.failures++;
        int left = cfg().maxAttempts - s.failures;
        if (left <= 0 || ipBlocked(s.ip)) {
            logger.info("{} superó los intentos de contraseña desde {}.", s.name, s.ip);
            p.disconnect(plain("auth-too-many-attempts", "discord", configs.get().network.discord));
        } else {
            p.sendMessage(msg("auth-wrong-password", "left", Integer.toString(left)));
        }
    }

    void register(Player p, String password, String repeat) {
        Session s = sessions.get(p.getUniqueId());
        if (s == null || s.loggedIn) {
            p.sendMessage(msg("auth-already-logged"));
            return;
        }
        AuthStore.Account existing = s.account;
        if (existing != null && existing.password != null) {
            p.sendMessage(msg("auth-already-registered"));
            return;
        }
        if (!password.equals(repeat)) {
            p.sendMessage(msg("auth-pass-mismatch"));
            return;
        }
        if (!checkPassword(p, password, p.getUsername())) {
            return;
        }
        if (!s.busy.compareAndSet(false, true)) {
            p.sendMessage(msg("auth-wait"));
            return;
        }
        int iterations = cfg().hashIterations;
        int maxPerIp = cfg().maxAccountsPerIp;
        boolean checkIp = existing == null && maxPerIp > 0 && !(cfg().exemptLocalAddresses && isLocal(s.ip));
        CompletableFuture<Integer> count = checkIp ? store.countByRegIp(s.ip) : CompletableFuture.completedFuture(0);
        count.thenCompose(n -> {
                    if (n >= maxPerIp && checkIp) {
                        p.sendMessage(msg("auth-too-many-accounts"));
                        return CompletableFuture.completedFuture(Boolean.FALSE);
                    }
                    return CompletableFuture.supplyAsync(() -> PasswordHasher.hash(password, iterations), hashing)
                            .thenCompose(hash -> {
                                if (existing != null) {
                                    // Cuenta sin contraseña (un admin le quitó el premium): solo se le pone.
                                    existing.password = hash;
                                    return store.setPassword(existing.key(), hash).thenApply(v -> Boolean.TRUE);
                                }
                                AuthStore.Account a = new AuthStore.Account();
                                a.name = p.getUsername();
                                a.uuid = p.getUniqueId();
                                a.password = hash;
                                a.regIp = s.ip;
                                a.lastIp = s.ip;
                                a.created = System.currentTimeMillis();
                                return store.insert(a).thenApply(ok -> {
                                    if (ok) {
                                        s.account = a;
                                    } else {
                                        p.sendMessage(msg("auth-already-registered"));
                                    }
                                    return ok;
                                });
                            });
                })
                .whenComplete((ok, err) -> {
                    s.busy.set(false);
                    if (err != null) {
                        logger.error("No se pudo registrar a {}", s.name, err);
                        p.sendMessage(msg("auth-error"));
                    } else if (Boolean.TRUE.equals(ok)) {
                        logger.info("{} creó su cuenta.", s.name);
                        completeLogin(p, s, "auth-registered");
                    }
                });
    }

    boolean checkPassword(Player p, String password, String name) {
        String problem = AuthRules.passwordProblem(password, name, cfg().minPasswordLength, cfg().maxPasswordLength);
        if (problem != null) {
            p.sendMessage(msg(problem, "min", Integer.toString(cfg().minPasswordLength),
                    "max", Integer.toString(cfg().maxPasswordLength)));
            return false;
        }
        return true;
    }

    private void completeLogin(Player p, Session s, String messageKey) {
        s.loggedIn = true;
        s.failures = 0;
        s.cancelTasks();
        p.clearTitle();
        sendLock(p, false);
        p.sendMessage(msg(messageKey));
        touch(s);
    }

    /** Cambiar contraseña. Si la cuenta no tiene (premium), current es null. */
    void changePassword(Player p, String current, String fresh) {
        Session s = sessions.get(p.getUniqueId());
        AuthStore.Account acc = s == null ? null : s.account;
        if (acc == null || !s.loggedIn) {
            p.sendMessage(msg("auth-need-login"));
            return;
        }
        if (!checkPassword(p, fresh, acc.name)) {
            return;
        }
        if (!s.busy.compareAndSet(false, true)) {
            p.sendMessage(msg("auth-wait"));
            return;
        }
        String stored = acc.password;
        int iterations = cfg().hashIterations;
        CompletableFuture.supplyAsync(() -> stored == null || PasswordHasher.verify(current, stored), hashing)
                .thenCompose(ok -> {
                    if (!ok) {
                        recordIpFailure(s.ip);
                        p.sendMessage(msg("changepass-wrong"));
                        return CompletableFuture.completedFuture(Boolean.FALSE);
                    }
                    return CompletableFuture.supplyAsync(() -> PasswordHasher.hash(fresh, iterations), hashing)
                            .thenCompose(h -> {
                                acc.password = h;
                                return store.setPassword(acc.key(), h).thenApply(v -> Boolean.TRUE);
                            });
                })
                .whenComplete((ok, err) -> {
                    s.busy.set(false);
                    if (err != null) {
                        logger.error("No se pudo cambiar la contraseña de {}", s.name, err);
                        p.sendMessage(msg("auth-error"));
                    } else if (Boolean.TRUE.equals(ok)) {
                        p.sendMessage(msg("changepass-done"));
                    }
                });
    }

    /** /premium confirmar: revisa que el nombre sea de una cuenta original y deja la cuenta pendiente. */
    void requestPremium(Player p) {
        Session s = sessions.get(p.getUniqueId());
        AuthStore.Account acc = s == null ? null : s.account;
        if (acc == null || !s.loggedIn) {
            p.sendMessage(msg("auth-need-login"));
            return;
        }
        if (acc.premium) {
            p.sendMessage(msg("premium-already"));
            return;
        }
        if (!s.busy.compareAndSet(false, true)) {
            p.sendMessage(msg("auth-wait"));
            return;
        }
        mojang.lookup(acc.name)
                .thenCompose(r -> {
                    if (r.status() == MojangLookup.Status.NOT_FOUND) {
                        p.sendMessage(msg("premium-not-found", "name", acc.name));
                        return CompletableFuture.completedFuture(Boolean.FALSE);
                    }
                    CompletableFuture<AuthStore.Account> other = r.found()
                            ? store.findByPremiumUuid(r.uuid()) : CompletableFuture.completedFuture(null);
                    return other.thenCompose(o -> {
                        if (o != null && !o.key().equals(acc.key())) {
                            p.sendMessage(msg("premium-linked-other"));
                            return CompletableFuture.completedFuture(Boolean.FALSE);
                        }
                        return store.setPending(acc.key(), true).thenApply(v -> Boolean.TRUE);
                    });
                })
                .whenComplete((ok, err) -> {
                    s.busy.set(false);
                    if (err != null) {
                        logger.error("Error en /premium de {}", s.name, err);
                        p.sendMessage(msg("auth-error"));
                    } else if (Boolean.TRUE.equals(ok)) {
                        acc.premiumPending = true;
                        pendingTries.remove(acc.key());
                        logger.info("{} pidió /premium.", acc.name);
                        p.disconnect(plain("premium-reconnect"));
                    }
                });
    }

    /** /nopremium confirmar: vuelve a contraseña (conserva el UUID). */
    void removePremium(Player p) {
        Session s = sessions.get(p.getUniqueId());
        AuthStore.Account acc = s == null ? null : s.account;
        if (acc == null || !s.loggedIn) {
            p.sendMessage(msg("auth-need-login"));
            return;
        }
        if (!acc.premium) {
            p.sendMessage(msg("nopremium-not-premium"));
            return;
        }
        if (acc.password == null) {
            p.sendMessage(msg("nopremium-need-password"));
            return;
        }
        store.setPremium(acc.key(), false, null).whenComplete((v, err) -> {
            if (err != null) {
                logger.error("Error en /nopremium de {}", s.name, err);
                p.sendMessage(msg("auth-error"));
                return;
            }
            acc.premium = false;
            acc.premiumUuid = null;
            p.disconnect(plain("nopremium-done"));
        });
    }

    /** Un admin cambió la cuenta: si está conectado, se le saca para que vuelva a entrar con lo nuevo. */
    void kickIfOnline(String name) {
        proxy.getPlayer(name).ifPresent(p -> {
            if (!isBedrock(p)) {
                p.disconnect(plain("authadmin-kicked"));
            }
        });
    }

    // ------------------------------------------------------------------ utilidades

    private void touch(Session s) {
        AuthStore.Account acc = s.account;
        if (acc == null || store == null) {
            return;
        }
        long now = System.currentTimeMillis();
        acc.lastIp = s.ip;
        acc.lastLogin = now;
        store.touch(acc.key(), acc.name, s.ip, now).exceptionally(this::logDb);
    }

    private void sendLock(Player p, boolean locked) {
        byte[] data;
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
             DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeUTF(locked ? "lock" : "unlock");
            out.flush();
            data = bytes.toByteArray();
        } catch (IOException e) {
            return;
        }
        p.getCurrentServer().ifPresent(sc -> sc.sendPluginMessage(LOCK_CHANNEL, data));
    }

    private boolean isAuthServer(String name) {
        return cfg().authServers.stream().anyMatch(n -> n.equalsIgnoreCase(name));
    }

    private boolean ipBlocked(String ip) {
        Deque<Long> list = ipFailures.get(ip);
        if (list == null) {
            return false;
        }
        long window = TimeUnit.MINUTES.toMillis(Math.max(1, cfg().ipBlockMinutes));
        long now = System.currentTimeMillis();
        synchronized (list) {
            while (!list.isEmpty() && now - list.peekFirst() > window) {
                list.pollFirst();
            }
            return list.size() >= Math.max(1, cfg().ipMaxFailures);
        }
    }

    private void recordIpFailure(String ip) {
        Deque<Long> list = ipFailures.computeIfAbsent(ip, k -> new ArrayDeque<>());
        synchronized (list) {
            list.addLast(System.currentTimeMillis());
        }
    }

    /** Limpieza periódica (cada pocos minutos). */
    public void cleanup() {
        long now = System.currentTimeMillis();
        plans.values().removeIf(p -> now - p.created > TimeUnit.MINUTES.toMillis(2));
        long window = TimeUnit.MINUTES.toMillis(Math.max(1, cfg().ipBlockMinutes));
        ipFailures.entrySet().removeIf(e -> {
            synchronized (e.getValue()) {
                return e.getValue().isEmpty() || now - e.getValue().peekLast() > window;
            }
        });
    }

    public void shutdown() {
        hashing.shutdownNow();
    }

    private static boolean isLocal(String ip) {
        try {
            InetAddress a = InetAddress.getByName(ip);
            return a.isLoopbackAddress() || a.isSiteLocalAddress();
        } catch (IOException e) {
            return false;
        }
    }

    static String ip(Player p) {
        return p.getRemoteAddress().getAddress().getHostAddress();
    }

    private <T> T logDb(Throwable e) {
        logger.error("Error de base de datos en las cuentas: {}", e.toString());
        return null;
    }

    Component msg(String key, String... pairs) {
        Map<String, String> m = configs.get().messages;
        return Text.MM.deserialize(m.getOrDefault("prefix", "") + m.getOrDefault(key, key), Text.unparsed(pairs));
    }

    /** Sin prefijo (títulos y pantallas de expulsión). */
    Component plain(String key, String... pairs) {
        return Text.MM.deserialize(configs.get().messages.getOrDefault(key, key), Text.unparsed(pairs));
    }
}
