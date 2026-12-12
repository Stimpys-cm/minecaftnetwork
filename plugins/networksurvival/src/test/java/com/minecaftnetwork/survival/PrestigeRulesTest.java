package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

class PrestigeRulesTest {

    @Test
    void calculoDelPrestigioSemanal() {
        Map<String, Integer> def = Map.of();
        // 4 activos ×10 + 6 parcelas ×5 + pagó 100 + monumento 50 + 2 encargos ×15 + 1 KOTH ×50 + 1 evento ×30 + 3 aportes ×20
        assertEquals(40 + 30 + 100 + 50 + 30 + 50 + 30 + 60,
                PrestigeRules.points(new PrestigeRules.Week(4, 6, true, true, 2, 1, 1, 3), def));
        assertEquals(40 + 30, PrestigeRules.points(new PrestigeRules.Week(4, 6, false, false, 0, 0, 0, 0), def));
        assertEquals(0, PrestigeRules.points(new PrestigeRules.Week(0, 0, false, false, 0, 0, 0, 0), def));
        assertEquals(4 * 2 + 1, PrestigeRules.points(new PrestigeRules.Week(4, 1, false, false, 0, 0, 0, 0),
                Map.of("ciudadano-activo", 2, "parcela-ocupada", 1)), "valores de config");
    }

    @Test
    void ciudadanoActivoConTresHoras() {
        assertTrue(PrestigeRules.active(180, 3));
        assertFalse(PrestigeRules.active(179, 3));
        assertTrue(PrestigeRules.active(90, 1.5));
    }
}
