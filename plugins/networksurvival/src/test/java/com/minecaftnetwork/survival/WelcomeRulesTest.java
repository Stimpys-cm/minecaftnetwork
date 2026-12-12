package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class WelcomeRulesTest {

    private static final long DAY = 86_400_000L;

    @Test
    void regreso() {
        long now = 100 * DAY;
        assertFalse(WelcomeRules.returning(now - 13 * DAY, now, 14));
        assertTrue(WelcomeRules.returning(now - 14 * DAY, now, 14));
        assertFalse(WelcomeRules.returning(0, now, 14), "jugador nuevo: no es regreso");
        assertTrue(WelcomeRules.open(now - 6 * DAY, now, 7));
        assertFalse(WelcomeRules.open(now - 7 * DAY, now, 7));
    }

    @Test
    void progreso() {
        assertArrayEquals(new int[] {2, 0, 1}, WelcomeRules.parse("2,x,1", 3));
        assertArrayEquals(new int[] {0, 0}, WelcomeRules.parse(null, 2));
        assertEquals("2,0,1", WelcomeRules.format(new int[] {2, 0, 1}));
        assertTrue(WelcomeRules.allDone(new int[] {3, 1}, new int[] {2, 1}));
        assertFalse(WelcomeRules.allDone(new int[] {3}, new int[] {2, 1}));
    }

    @Test
    void pasoSinPresion() {
        LocalDate end = LocalDate.of(2027, 3, 1);
        assertEquals(1, WelcomeRules.passMultiplier(LocalDate.of(2027, 2, 21), end, 7, 2), 1e-9);
        assertEquals(2, WelcomeRules.passMultiplier(LocalDate.of(2027, 2, 22), end, 7, 2), 1e-9);
        assertEquals(1, WelcomeRules.passMultiplier(end, end, 7, 2), 1e-9, "terminó la temporada");
    }
}
