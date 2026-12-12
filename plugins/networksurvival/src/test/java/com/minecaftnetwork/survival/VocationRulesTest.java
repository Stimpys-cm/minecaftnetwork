package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class VocationRulesTest {

    private static final long D = VocationRules.DAY_MS;

    @Test
    void cooldownDeSieteDias() {
        long t = 1_700_000_000_000L;
        // recién cambiada: faltan 7 días
        assertEquals(7 * D, VocationRules.msLeft(t, t, 7, true));
        assertEquals(7, VocationRules.daysShown(VocationRules.msLeft(t, t, 7, true)));
        // un minuto antes de cumplirse: todavía no, y se muestra 1 día
        long almost = t + 7 * D - 60_000;
        assertTrue(VocationRules.msLeft(t, almost, 7, true) > 0);
        assertEquals(1, VocationRules.daysShown(VocationRules.msLeft(t, almost, 7, true)));
        // exactamente a los 7 días y después: ya puede
        assertEquals(0, VocationRules.msLeft(t, t + 7 * D, 7, true));
        assertEquals(0, VocationRules.msLeft(t, t + 30 * D, 7, true));
        // a los 3 días y medio: faltan 4 (redondeo hacia arriba)
        assertEquals(4, VocationRules.daysShown(VocationRules.msLeft(t, t + 3 * D + D / 2, 7, true)));
    }

    @Test
    void sinVocacionOSinEsperaSiemprePuede() {
        long t = 1_700_000_000_000L;
        assertEquals(0, VocationRules.msLeft(t, t, 7, false));
        assertEquals(0, VocationRules.msLeft(t, t, 0, true));
        assertEquals(0, VocationRules.daysShown(0));
    }

    @Test
    void ventaPorFuente() {
        assertEquals("minero", VocationRules.sellVocation("DIAMOND"));
        assertEquals("minero", VocationRules.sellVocation("RAW_IRON"));
        assertEquals("minero", VocationRules.sellVocation("deepslate_gold_ore"));
        assertEquals("minero", VocationRules.sellVocation("IRON_BLOCK"));
        assertEquals("lenador", VocationRules.sellVocation("OAK_LOG"));
        assertEquals("lenador", VocationRules.sellVocation("CRIMSON_STEM"));
        assertEquals("granjero", VocationRules.sellVocation("WHEAT"));
        assertEquals("pescador", VocationRules.sellVocation("SALMON"));
        assertEquals("", VocationRules.sellVocation("ROTTEN_FLESH"));
        assertEquals("", VocationRules.sellVocation("GRASS_BLOCK"));
    }

    @Test
    void descuentoArtesano() {
        assertEquals(450_000, VocationRules.artisanPrice(500_000, 10));
        assertEquals(91, VocationRules.artisanPrice(101, 10));   // 10.1 de descuento → 10
        assertEquals(500_000, VocationRules.artisanPrice(500_000, 0));
        assertEquals(50_000, VocationRules.artisanPrice(500_000, 99));   // tope 90 %
    }
}
