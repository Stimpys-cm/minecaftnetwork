package com.minecaftnetwork.survival;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class XrayRulesTest {

    private static final XrayRules.Limits L = new XrayRules.Limits(20 * 60_000L, 4, 60);

    @Test
    void sameVeinCountsOnce() {
        XrayRules r = new XrayRules();
        assertTrue(r.ore("diamond_ore", 0, -50, 0, 0));
        assertFalse(r.ore("diamond_ore", 1, -50, 0, 1));
        assertFalse(r.ore("diamond_ore", 1, -49, 1, 2));
        assertTrue(r.ore("diamond_ore", 40, -50, 0, 3));
        assertEquals(2, r.check(4, L).veins());
    }

    @Test
    void straightToOresIsSuspicious() {
        XrayRules r = new XrayRules();
        for (int i = 0; i < 4; i++) {
            for (int s = 0; s < 20; s++) r.stone(i * 1000L + s);
            r.ore("diamond_ore", i * 50, -50, 0, i * 1000L + 500);
        }
        XrayRules.Verdict v = r.check(5000, L);
        assertTrue(v.suspicious());
        assertEquals(4, v.veins());
        assertEquals(80, v.stone());
    }

    @Test
    void normalMiningIsFine() {
        XrayRules r = new XrayRules();
        for (int i = 0; i < 4; i++) {
            for (int s = 0; s < 300; s++) r.stone(i * 1000L + s);
            r.ore("diamond_ore", i * 50, -50, 0, i * 1000L + 500);
        }
        assertFalse(r.check(5000, L).suspicious());
    }

    @Test
    void oldVeinsLeaveTheWindow() {
        XrayRules r = new XrayRules();
        for (int i = 0; i < 4; i++) r.ore("diamond_ore", i * 50, -50, 0, i);
        assertTrue(r.check(10, L).suspicious());
        assertFalse(r.check(21 * 60_000L, L).suspicious());
    }
}
