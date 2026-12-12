package com.minecaftnetwork.core.velocity.auth;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/**
 * Hash de contraseñas con PBKDF2-HMAC-SHA256 (incluido en Java, sin librerías extra).
 * Formato guardado: {@code pbkdf2_sha256$<iteraciones>$<sal base64>$<hash base64>}.
 * Las iteraciones van en el propio hash: si se suben en la config, las contraseñas viejas siguen valiendo
 * y se re-hashean solas la próxima vez que el jugador inicia sesión.
 */
public final class PasswordHasher {

    public static final String PREFIX = "pbkdf2_sha256";
    /** Recomendación de OWASP (2023) para PBKDF2-HMAC-SHA256. */
    public static final int DEFAULT_ITERATIONS = 600_000;
    private static final int SALT_BYTES = 16;
    private static final int KEY_BITS = 256;
    private static final SecureRandom RANDOM = new SecureRandom();

    private PasswordHasher() {}

    public static String hash(String password, int iterations) {
        if (iterations < 10_000) {
            iterations = 10_000;
        }
        byte[] salt = new byte[SALT_BYTES];
        RANDOM.nextBytes(salt);
        byte[] key = derive(password, salt, iterations);
        Base64.Encoder b64 = Base64.getEncoder().withoutPadding();
        return PREFIX + "$" + iterations + "$" + b64.encodeToString(salt) + "$" + b64.encodeToString(key);
    }

    /** Compara en tiempo constante. Un hash con formato raro nunca valida. */
    public static boolean verify(String password, String stored) {
        Parsed p = parse(stored);
        if (p == null) {
            return false;
        }
        byte[] key = derive(password, p.salt, p.iterations);
        return MessageDigest.isEqual(key, p.key);
    }

    /** true si el hash es de otro formato o usa menos iteraciones que las configuradas. */
    public static boolean needsRehash(String stored, int iterations) {
        Parsed p = parse(stored);
        return p == null || p.iterations < iterations;
    }

    private record Parsed(int iterations, byte[] salt, byte[] key) {}

    private static Parsed parse(String stored) {
        if (stored == null) {
            return null;
        }
        String[] parts = stored.split("\\$");
        if (parts.length != 4 || !PREFIX.equals(parts[0])) {
            return null;
        }
        try {
            int iterations = Integer.parseInt(parts[1]);
            byte[] salt = Base64.getDecoder().decode(parts[2]);
            byte[] key = Base64.getDecoder().decode(parts[3]);
            if (iterations < 1 || salt.length == 0 || key.length == 0) {
                return null;
            }
            return new Parsed(iterations, salt, key);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static byte[] derive(String password, byte[] salt, int iterations) {
        char[] chars = password.toCharArray();
        PBEKeySpec spec = new PBEKeySpec(chars, salt, iterations, KEY_BITS);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("PBKDF2WithHmacSHA256 no está disponible en esta JVM", e);
        } finally {
            spec.clearPassword();
            Arrays.fill(chars, '\0');
        }
    }
}
