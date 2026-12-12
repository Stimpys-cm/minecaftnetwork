package com.minecaftnetwork.core.velocity.auth;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/** Reglas sin dependencias del proxy (nombres, contraseñas, UUID offline). Tienen su test. */
public final class AuthRules {

    private static final Pattern JAVA_NAME = Pattern.compile("^[A-Za-z0-9_]{3,16}$");

    /** Las más usadas en filtraciones, en inglés y en español. Se comparan en minúsculas. */
    private static final Set<String> COMMON = Set.of(
            "12345678", "123456789", "1234567890", "123123123", "11111111", "00000000", "87654321",
            "password", "password1", "contraseña", "contrasena", "qwertyui", "qwerty123", "asdfghjk",
            "minecraft", "minecraft1", "minecraft123", "iloveyou", "teamo123", "abcd1234", "abc12345",
            "botanic", "botanica", "botanic123", "botanica123", "11223344", "12341234", "qwerty12");

    private AuthRules() {}

    /** Nombre válido de Java (los de Bedrock por Floodgate llevan un prefijo y no pasan, a propósito). */
    public static boolean validJavaName(String name) {
        return name != null && JAVA_NAME.matcher(name).matches();
    }

    public static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    /**
     * Revisa una contraseña nueva. Devuelve la clave del mensaje de error o null si es válida.
     */
    public static String passwordProblem(String password, String playerName, int min, int max) {
        if (password == null || password.length() < min) {
            return "auth-pass-short";
        }
        if (password.length() > max) {
            return "auth-pass-long";
        }
        String lower = password.toLowerCase(Locale.ROOT);
        if (playerName != null && lower.contains(playerName.toLowerCase(Locale.ROOT))) {
            return "auth-pass-name";
        }
        if (COMMON.contains(lower) || lower.chars().distinct().count() < 3) {
            return "auth-pass-common";
        }
        return null;
    }

    /** El mismo UUID que da Velocity (y Paper) en modo offline. */
    public static UUID offlineUuid(String name) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
    }

    /** Las cuentas originales de Mojang usan UUID versión 4; las offline, versión 3; Floodgate, versión 0. */
    public static boolean isMojangUuid(UUID uuid) {
        return uuid != null && uuid.version() == 4;
    }

    /** "069a79f444e94726a5befca90e38aaf5" (como lo da la API de Mojang) → UUID. */
    public static UUID mojangId(String id) {
        String s = id.replace("-", "");
        if (s.length() != 32) {
            throw new IllegalArgumentException("UUID de Mojang inválido: " + id);
        }
        return new UUID(Long.parseUnsignedLong(s.substring(0, 16), 16), Long.parseUnsignedLong(s.substring(16), 16));
    }
}
