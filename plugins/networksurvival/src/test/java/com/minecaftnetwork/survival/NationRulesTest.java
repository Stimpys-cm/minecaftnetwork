package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

class NationRulesTest {

    @Test
    void tributo() {
        NationRules.Tribute t = NationRules.tribute(1_500_000, 0.10, 0.50);
        assertEquals(150_000, t.total());
        assertEquals(75_000, t.kept(), "la mitad a la nación");
        assertEquals(75_000, t.destroyed(), "la otra mitad se destruye");
        NationRules.Tribute odd = NationRules.tribute(1_001, 0.10, 0.50);
        assertEquals(odd.total(), odd.kept() + odd.destroyed(), "no se pierde ni se crea un centavo");
        assertEquals(0, NationRules.tribute(-5, 0.1, 0.5).total());
        assertEquals(0.05, NationRules.clampRate(0.01, 0.05, 0.20), 1e-9);
        assertEquals(0.20, NationRules.clampRate(0.50, 0.05, 0.20), 1e-9);
        assertEquals(0.12, NationRules.clampRate(0.12, 0.05, 0.20), 1e-9);
    }

    @Test
    void requisitosYMaravillas() {
        assertNull(NationRules.cannotFound(4, 4, 30_000_000, 25_000_000, 15, 15, false));
        assertEquals("nivel", NationRules.cannotFound(3, 4, 30_000_000, 25_000_000, 15, 15, false));
        assertEquals("tesoreria", NationRules.cannotFound(4, 4, 1, 25_000_000, 15, 15, false));
        assertEquals("estrellas", NationRules.cannotFound(4, 4, 30_000_000, 25_000_000, 14, 15, false));
        assertEquals("ya-en-nacion", NationRules.cannotFound(4, 4, 30_000_000, 25_000_000, 15, 15, true));
        assertFalse(NationRules.active(1, 2));
        assertTrue(NationRules.active(2, 2));
        assertTrue(NationRules.canJoin(2, 2, false));
        assertFalse(NationRules.canJoin(1, 2, false));
        assertFalse(NationRules.canJoin(3, 2, true));
        Map<String, Long> req = Map.of("PRISMARINE", 5000L, "DINERO", 100_000_000L);
        assertFalse(NationRules.complete(req, Map.of("PRISMARINE", 5000L)));
        assertTrue(NationRules.complete(req, Map.of("PRISMARINE", 5000L, "DINERO", 100_000_000L)));
        assertFalse(NationRules.complete(Map.of(), Map.of()));
    }
}
