package com.minecaftnetwork.core.velocity.moderation;

import com.minecaftnetwork.core.velocity.chat.ChatService;
import com.minecaftnetwork.core.velocity.config.ConfigManager;
import com.minecaftnetwork.core.velocity.util.Durations;
import com.minecaftnetwork.core.velocity.util.Text;
import com.velocitypowered.api.event.EventTask;
import com.velocitypowered.api.event.ResultedEvent;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.LoginEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import net.kyori.adventure.text.Component;
import org.slf4j.Logger;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Aplica las sanciones: bans al entrar (por cuenta o por IP), mutes en chat, privados y comandos.
 * Los mutes de jugadores conectados se guardan en memoria para no consultar la base de datos en cada mensaje.
 */
public final class ModerationService {

    public static final String PERM_NOTIFY = "networkcore.mod.notify";
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
            .withZone(ZoneId.systemDefault());

    private final ProxyServer proxy;
    private final ConfigManager configs;
    private final ChatService chat;
    private final PunishmentStore store;
    private final Logger logger;
    private final Map<UUID, Punishment> mutes = new ConcurrentHashMap<>();

    public ModerationService(ProxyServer proxy, ConfigManager configs, ChatService chat, PunishmentStore store, Logger logger) {
        this.proxy = proxy;
        this.configs = configs;
        this.chat = chat;
        this.store = store;
        this.logger = logger;
    }

    public PunishmentStore store() {
        return store;
    }

    public static String ip(Player p) {
        return p.getRemoteAddress().getAddress().getHostAddress();
    }

    // ------------------------------------------------------------------ entrada

    @Subscribe(priority = Short.MAX_VALUE)
    public EventTask onLogin(LoginEvent event) {
        Player p = event.getPlayer();
        String ip = ip(p);
        return EventTask.async(() -> {
            try {
                Optional<Punishment> ban = store.active(Punishment.Type.BAN, p.getUniqueId(), ip).join();
                if (ban.isPresent()) {
                    event.setResult(ResultedEvent.ComponentResult.denied(banScreen(ban.get())));
                    return;
                }
                store.recordLogin(p.getUniqueId(), p.getUsername(), ip).join();
                store.active(Punishment.Type.MUTE, p.getUniqueId(), ip).join()
                        .ifPresent(m -> mutes.put(p.getUniqueId(), m));
            } catch (RuntimeException e) {
                // Si la base de datos falla no bloqueamos a todos: se registra y se deja entrar.
                logger.error("No se pudieron revisar las sanciones de {}: {}", p.getUsername(), e.getMessage());
            }
        });
    }

    @Subscribe
    public void onDisconnect(DisconnectEvent event) {
        mutes.remove(event.getPlayer().getUniqueId());
    }

    public Component banScreen(Punishment ban) {
        String key = ban.isPermanent() ? "ban-screen-permanent" : "ban-screen-temporary";
        return Text.MM.deserialize(configs.get().messages.getOrDefault(key, key), Text.unparsed(
                "reason", ban.reason(),
                "operator", ban.operatorName(),
                "remaining", Durations.format(ban.remainingSeconds(System.currentTimeMillis())),
                "id", String.valueOf(ban.id()),
                "discord", configs.get().network.discord));
    }

    // ------------------------------------------------------------------ mutes

    /** Mute vigente del jugador conectado, o vacío. */
    public Optional<Punishment> mute(Player p) {
        Punishment m = mutes.get(p.getUniqueId());
        if (m == null) {
            return Optional.empty();
        }
        if (!m.inEffect(System.currentTimeMillis())) {
            mutes.remove(p.getUniqueId());
            return Optional.empty();
        }
        return Optional.of(m);
    }

    /** true si el jugador está silenciado (y ya se le avisó). */
    public boolean blockIfMuted(Player p) {
        Optional<Punishment> m = mute(p);
        if (m.isEmpty()) {
            return false;
        }
        Punishment mute = m.get();
        chat.send(p, mute.isPermanent() ? "muted-permanent" : "muted-temporary",
                "reason", mute.reason(),
                "remaining", Durations.format(mute.remainingSeconds(System.currentTimeMillis())));
        return true;
    }

    public void setMute(UUID uuid, Punishment mute) {
        if (mute == null) {
            mutes.remove(uuid);
        } else {
            mutes.put(uuid, mute);
        }
    }

    /** Comandos de chat bloqueados mientras está silenciado (también los de los servidores Paper). */
    @Subscribe(priority = Short.MAX_VALUE - 1)
    public void onCommand(CommandExecuteEvent event) {
        if (!(event.getCommandSource() instanceof Player p) || !event.getResult().isAllowed()) {
            return;
        }
        String label = event.getCommand().trim().split("\\s+", 2)[0].toLowerCase(Locale.ROOT);
        int colon = label.indexOf(':');
        if (colon >= 0) {
            label = label.substring(colon + 1);
        }
        if (configs.get().moderation.mutedBlockedCommands.contains(label) && blockIfMuted(p)) {
            event.setResult(CommandExecuteEvent.CommandResult.denied());
        }
    }

    // ------------------------------------------------------------------ avisos

    /** Aviso al staff (y a todos si no es silenciosa y la configuración lo pide). */
    public void announce(String key, boolean silent, String... pairs) {
        Component staffMsg = chat.msg(key, pairs);
        boolean publicBroadcast = !silent && configs.get().moderation.broadcastPunishments;
        for (Player p : proxy.getAllPlayers()) {
            if (p.hasPermission(PERM_NOTIFY)) {
                p.sendMessage(silent ? chat.msg("silent-tag").append(staffMsg) : staffMsg);
            } else if (publicBroadcast) {
                p.sendMessage(staffMsg);
            }
        }
        logger.info("[Moderación] {}", Text.MM.stripTags(configs.get().messages.getOrDefault(key, key))
                + " " + String.join(" ", pairs));
    }

    public static String date(long millis) {
        return DATE.format(Instant.ofEpochMilli(millis));
    }
}
