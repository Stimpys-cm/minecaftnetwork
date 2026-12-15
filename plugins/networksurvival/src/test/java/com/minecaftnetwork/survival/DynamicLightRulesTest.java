package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

class DynamicLightRulesTest {

    private final DynamicLightRules rules = new DynamicLightRules(Map.of("torch", 14, "lantern", 15, "glow_berries", 8, "raro", 40));

    @Test
    void laManoQueMasIluminaManda() {
        assertEquals(14, rules.level("TORCH", "AIR"));
        assertEquals(15, rules.level("TORCH", "LANTERN"));
        assertEquals(8, rules.level("STONE", "GLOW_BERRIES"));
        assertEquals(0, rules.level("STONE", "AIR"));
        assertEquals(0, rules.level(null, null));
        assertEquals(15, rules.level("raro"));   // nunca más de 15
    }

    @Test
    void soloEnAire() {
        assertTrue(DynamicLightRules.canHoldLight("AIR"));
        assertTrue(DynamicLightRules.canHoldLight("CAVE_AIR"));
        assertTrue(DynamicLightRules.canHoldLight("LIGHT"));
        assertFalse(DynamicLightRules.canHoldLight("WATER"));
        assertFalse(DynamicLightRules.canHoldLight("STONE"));
        assertFalse(DynamicLightRules.canHoldLight("TALL_GRASS"));
    }
}
