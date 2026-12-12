package com.minecaftnetwork.core.velocity.auth;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthRulesTest {

    @Test
    void hashVerifiesOnlyTheRightPassword() {
        String h = PasswordHasher.hash("Jardin-Secreto-42", 20_000);
        assertTrue(h.startsWith("pbkdf2_sha256$20000$"));
        assertTrue(PasswordHasher.verify("Jardin-Secreto-42", h));
        assertFalse(PasswordHasher.verify("jardin-secreto-42", h));
        assertFalse(PasswordHasher.verify("", h));
    }

    @Test
    void samePasswordGivesDifferentHashes() {
        assertNotEquals(PasswordHasher.hash("Jardin-Secreto-42", 20_000), PasswordHasher.hash("Jardin-Secreto-42", 20_000));
    }

    @Test
    void brokenHashesNeverVerify() {
        assertFalse(PasswordHasher.verify("x", null));
        assertFalse(PasswordHasher.verify("x", "x"));
        assertFalse(PasswordHasher.verify("x", "pbkdf2_sha256$abc$$"));
        assertFalse(PasswordHasher.verify("x", "$2a$10$abcdefghijklmnopqrstuv"));
    }

    @Test
    void rehashWhenIterationsGoUp() {
        String h = PasswordHasher.hash("Jardin-Secreto-42", 20_000);
        assertFalse(PasswordHasher.needsRehash(h, 20_000));
        assertTrue(PasswordHasher.needsRehash(h, 600_000));
        assertTrue(PasswordHasher.needsRehash("otra-cosa", 20_000));
    }

    @Test
    void javaNames() {
        assertTrue(AuthRules.validJavaName("Moises_CM"));
        assertTrue(AuthRules.validJavaName("abc"));
        assertFalse(AuthRules.validJavaName("ab"));
        assertFalse(AuthRules.validJavaName("12345678901234567"));
        assertFalse(AuthRules.validJavaName(".Bedrock"));
        assertFalse(AuthRules.validJavaName("con espacio"));
        assertFalse(AuthRules.validJavaName(null));
    }

    @Test
    void passwordRules() {
        assertNull(AuthRules.passwordProblem("Rosa#Jardin9", "Moises", 8, 64));
        assertEquals("auth-pass-short", AuthRules.passwordProblem("abc12", "Moises", 8, 64));
        assertEquals("auth-pass-long", AuthRules.passwordProblem("a".repeat(65), "Moises", 8, 64));
        assertEquals("auth-pass-name", AuthRules.passwordProblem("moises2026", "Moises", 8, 64));
        assertEquals("auth-pass-common", AuthRules.passwordProblem("12345678", "Moises", 8, 64));
        assertEquals("auth-pass-common", AuthRules.passwordProblem("aaaaaaaaaa", "Moises", 8, 64));
    }

    @Test
    void offlineUuidMatchesVanilla() {
        // UUID offline conocido de "Notch" (el mismo que calculan Velocity y Paper).
        assertEquals(UUID.fromString("b50ad385-829d-3141-a216-7e7d7539ba7f"), AuthRules.offlineUuid("Notch"));
        assertEquals(3, AuthRules.offlineUuid("Notch").version());
        assertFalse(AuthRules.isMojangUuid(AuthRules.offlineUuid("Notch")));
    }

    @Test
    void mojangIds() {
        UUID notch = AuthRules.mojangId("069a79f444e94726a5befca90e38aaf5");
        assertEquals(UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5"), notch);
        assertTrue(AuthRules.isMojangUuid(notch));
        assertFalse(AuthRules.isMojangUuid(new UUID(0, 0x0009_01ab_cdef_1234L)));
    }
}
