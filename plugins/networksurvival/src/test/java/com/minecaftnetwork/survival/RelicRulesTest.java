package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class RelicRulesTest {

    @Test
    void maximoDosRunas() {
        List<String> slots = Arrays.asList("luciernaga", null, "savia", "raices", "eco");
        assertEquals(List.of("luciernaga", "savia"), RelicRules.active(slots, 2), "cuentan las dos primeras");
        assertTrue(RelicRules.over(slots, 2));
        assertEquals(List.of("raices"), RelicRules.active(Arrays.asList(null, "raices", "raices"), 2), "la misma runa dos veces cuenta una");
        assertFalse(RelicRules.over(Arrays.asList("raices", "raices"), 2));
    }

    @Test
    void probabilidades() {
        assertEquals(0.10, RelicRules.nightmareChance(0.10, 0.03, 1), 1e-9);
        assertEquals(0.22, RelicRules.nightmareChance(0.10, 0.03, 5), 1e-9);
        assertEquals(1.0, RelicRules.nightmareChance(0.9, 0.5, 5), 1e-9);
        assertTrue(RelicRules.drops(0.15, 0.149));
        assertFalse(RelicRules.drops(0.15, 0.15));
        assertEquals("b", RelicRules.pick(List.of("a", "b", "c"), 0.5));
        assertEquals("c", RelicRules.pick(List.of("a", "b", "c"), 0.9999999));
        assertNull(RelicRules.pick(List.of(), 0.3));
        assertTrue(RelicRules.ready(0, 10_000, 10_000));
        assertFalse(RelicRules.ready(5_000, 10_000, 10_000));
    }
}
