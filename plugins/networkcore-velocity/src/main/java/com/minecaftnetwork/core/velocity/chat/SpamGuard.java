package com.minecaftnetwork.core.velocity.chat;

import com.minecaftnetwork.core.velocity.config.CoreConfig;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Antispam para chat y mensajes privados: espera entre mensajes, flood, mensajes repetidos,
 * mayúsculas excesivas, letras repetidas, enlaces y palabras bloqueadas.
 */
public final class SpamGuard {

    public static final String BYPASS = "networkcore.chat.bypass";

    private static final Pattern LINK = Pattern.compile(
            "(?i)\\b((?:https?://)?(?:[a-z0-9-]+\\.)+(?:com|net|org|gg|io|me|tv|co|xyz|es|mx|ar|cl|pe|uk|de|ru|fr|br|info|biz|us|club|online|site|store|link|ly|be)(?:/\\S*)?)"
                    + "|\\b(\\d{1,3}(?:[.,]\\d{1,3}){3})(?::\\d+)?\\b");

    public record Result(boolean allowed, String message, String denyKey) {
        static Result deny(String key) {
            return new Result(false, null, key);
        }
    }

    private static final class State {
        long lastAt;
        String lastNormalized = "";
        long lastNormalizedAt;
        final Deque<Long> recent = new ArrayDeque<>();
    }

    private final Supplier<CoreConfig> config;
    private final Map<UUID, State> states = new ConcurrentHashMap<>();

    public SpamGuard(Supplier<CoreConfig> config) {
        this.config = config;
    }

    public void forget(UUID uuid) {
        states.remove(uuid);
    }

    public Result check(UUID uuid, boolean bypass, String raw) {
        String message = raw.strip();
        if (message.isEmpty()) {
            return Result.deny(null);
        }
        if (bypass) {
            return new Result(true, message, null);
        }
        CoreConfig.AntiSpam cfg = config.get().antiSpam;
        long now = System.currentTimeMillis();
        State st = states.computeIfAbsent(uuid, u -> new State());
        synchronized (st) {
            if (now - st.lastAt < cfg.cooldownMillis) {
                return Result.deny("spam-cooldown");
            }
            while (!st.recent.isEmpty() && now - st.recent.peekFirst() > cfg.floodWindowMillis) {
                st.recent.pollFirst();
            }
            if (st.recent.size() >= cfg.floodMaxMessages) {
                return Result.deny("spam-flood");
            }
            String normalized = normalize(message);
            if (!normalized.isEmpty() && normalized.equals(st.lastNormalized)
                    && now - st.lastNormalizedAt < cfg.repeatWindowMillis) {
                return Result.deny("spam-repeat");
            }
            if (cfg.blockLinks && containsBlockedLink(message, cfg)) {
                return Result.deny("spam-link");
            }
            String lower = message.toLowerCase(Locale.ROOT);
            for (String word : cfg.blockedWords) {
                if (!word.isBlank() && lower.contains(word.toLowerCase(Locale.ROOT))) {
                    return Result.deny("spam-word");
                }
            }
            message = collapseRepeats(message, cfg.maxRepeatedChars);
            message = fixCaps(message, cfg);

            st.lastAt = now;
            st.recent.addLast(now);
            st.lastNormalized = normalized;
            st.lastNormalizedAt = now;
        }
        return new Result(true, message, null);
    }

    private static String normalize(String s) {
        String n = s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
        return n.replaceAll("(.)\\1+", "$1");
    }

    private static boolean containsBlockedLink(String message, CoreConfig.AntiSpam cfg) {
        Matcher m = LINK.matcher(message);
        while (m.find()) {
            String found = m.group().toLowerCase(Locale.ROOT);
            boolean allowed = cfg.allowedDomains.stream()
                    .map(d -> d.toLowerCase(Locale.ROOT))
                    .anyMatch(found::contains);
            if (!allowed) {
                return true;
            }
        }
        return false;
    }

    private static String collapseRepeats(String s, int max) {
        if (max <= 0) {
            return s;
        }
        return s.replaceAll("(.)\\1{" + max + ",}", "$1".repeat(max));
    }

    private static String fixCaps(String s, CoreConfig.AntiSpam cfg) {
        int letters = 0;
        int upper = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isLetter(c)) {
                letters++;
                if (Character.isUpperCase(c)) {
                    upper++;
                }
            }
        }
        if (letters >= cfg.capsMinLetters && (double) upper / letters > cfg.capsMaxRatio) {
            String lower = s.toLowerCase(Locale.ROOT);
            return Character.toUpperCase(lower.charAt(0)) + lower.substring(1);
        }
        return s;
    }
}
