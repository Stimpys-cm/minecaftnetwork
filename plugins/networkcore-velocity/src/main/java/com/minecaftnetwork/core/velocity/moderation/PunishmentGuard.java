package com.minecaftnetwork.core.velocity.moderation;

import com.minecaftnetwork.core.velocity.chat.ChatService;
import com.minecaftnetwork.core.velocity.config.ConfigManager;
import com.minecaftnetwork.core.velocity.config.CoreConfig;
import com.minecaftnetwork.core.velocity.util.Durations;
import com.minecaftnetwork.core.velocity.util.Ranks;
import com.velocitypowered.api.event.EventTask;
import com.velocitypowered.api.event.PostOrder;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.proxy.Player;
import org.slf4j.Logger;

import java.util.List;
import java.util.Locale;
import java.util.OptionalLong;

/**
 * Protección contra abuso de sanciones, por encima de los permisos de LibertyBans:
 * - El staff sin networkcore.punish.unlimited debe indicar duración y no pasar su límite.
 * - Nadie puede sancionar a alguien de rango igual o superior (salvo la consola).
 */
public final class PunishmentGuard {

    public static final String PERM_UNLIMITED = "networkcore.punish.unlimited";
    public static final String PERM_IGNORE_HIERARCHY = "networkcore.punish.ignorehierarchy";

    private enum Kind { BAN, MUTE, OTHER }

    private final ConfigManager configs;
    private final ChatService chat;
    private final Ranks ranks;
    private final Logger logger;

    public PunishmentGuard(ConfigManager configs, ChatService chat, Ranks ranks, Logger logger) {
        this.configs = configs;
        this.chat = chat;
        this.ranks = ranks;
        this.logger = logger;
    }

    @Subscribe(order = PostOrder.FIRST)
    public EventTask onCommand(CommandExecuteEvent event) {
        if (!(event.getCommandSource() instanceof Player staff)) {
            return null;
        }
        if (!event.getResult().isAllowed()) {
            return null;
        }
        String[] parts = event.getCommand().trim().split("\\s+");
        if (parts.length == 0) {
            return null;
        }
        String label = parts[0].toLowerCase(Locale.ROOT);
        int colon = label.indexOf(':');
        if (colon >= 0) {
            label = label.substring(colon + 1);
        }
        CoreConfig.Moderation mod = configs.get().moderation;
        Kind kind = mod.banCommands.contains(label) ? Kind.BAN
                : mod.muteCommands.contains(label) ? Kind.MUTE
                : mod.otherTargetCommands.contains(label) ? Kind.OTHER
                : null;
        if (kind == null || parts.length < 2) {
            return null;
        }
        final String command = label;
        final String target = parts[1];

        // 1) Límite de duración.
        if (kind != Kind.OTHER && !staff.hasPermission(PERM_UNLIMITED)) {
            CoreConfig.Limit limit = limitFor(staff, mod.limits);
            String maxText = limit == null ? "0" : (kind == Kind.BAN ? limit.maxBan : limit.maxMute);
            long max = Durations.parseSeconds(maxText).orElse(0L);
            if (max <= 0) {
                deny(event, staff, "punish-not-allowed", command, target, maxText);
                return null;
            }
            String durationArg = parts.length >= 3 ? parts[2] : null;
            OptionalLong seconds = Durations.parseSeconds(durationArg);
            if (seconds.isEmpty() || Durations.isPermanentKeyword(durationArg)) {
                deny(event, staff, "punish-need-duration", command, target, maxText);
                return null;
            }
            if (seconds.getAsLong() > max) {
                deny(event, staff, "punish-too-long", command, target, maxText);
                return null;
            }
        }

        // 2) Jerarquía de rangos.
        if (staff.hasPermission(PERM_IGNORE_HIERARCHY)) {
            return null;
        }
        int staffWeight = ranks.info(staff.getUniqueId()).weight();
        return EventTask.async(() -> {
            try {
                int targetWeight = ranks.weightOf(target).join();
                if (targetWeight >= staffWeight) {
                    deny(event, staff, "punish-higher-rank", command, target, "");
                }
            } catch (RuntimeException e) {
                logger.warn("No se pudo comprobar el rango de {}: {}", target, e.getMessage());
            }
        });
    }

    private static CoreConfig.Limit limitFor(Player staff, List<CoreConfig.Limit> limits) {
        for (CoreConfig.Limit l : limits) {
            if (l.permission != null && staff.hasPermission(l.permission)) {
                return l;
            }
        }
        return null;
    }

    private void deny(CommandExecuteEvent event, Player staff, String key, String command, String target, String max) {
        event.setResult(CommandExecuteEvent.CommandResult.denied());
        chat.send(staff, key, "command", command, "target", target, "max", max);
        logger.info("[Guardián] {} intentó /{} {} — bloqueado ({})", staff.getUsername(), command, target, key);
    }
}
