package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class HostRulesTest {

    private static final long H = 3_600_000L;

    @Test
    void quienPuedeOrganizar() {
        assertEquals("reputacion", HostRules.check(4, 10, 0, 100 * H, 24 * H, 0, 2, false));
        assertEquals("ya-tiene", HostRules.check(20, 10, 0, 100 * H, 24 * H, 1, 2, true));
        assertEquals("espera", HostRules.check(20, 10, 90 * H, 100 * H, 24 * H, 0, 2, false));
        assertEquals("lleno", HostRules.check(20, 10, 0, 100 * H, 24 * H, 2, 2, false));
        assertNull(HostRules.check(20, 10, 70 * H, 100 * H, 24 * H, 1, 2, false));
    }

    @Test
    void premioDuracionYZona() {
        assertTrue(HostRules.validPrize(0, 2_000_000));
        assertFalse(HostRules.validPrize(2_000_001, 2_000_000));
        assertFalse(HostRules.validPrize(-1, 2_000_000));
        assertEquals(10, HostRules.minutes(3, 10, 60));
        assertEquals(60, HostRules.minutes(600, 10, 60));
        assertTrue(HostRules.inZone(100, 100, 20, 120, 80));
        assertFalse(HostRules.inZone(100, 100, 20, 121, 100));
    }
}
