package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class DuelRulesTest {

    @Test
    void stakeLimits() {
        assertNull(DuelRules.check(10_000, 10_000, 5_000_000, 0, 3));
        assertNull(DuelRules.check(5_000_000, 10_000, 5_000_000, 2, 3));
        assertEquals("duel-stake", DuelRules.check(9_999, 10_000, 5_000_000, 0, 3));
        assertEquals("duel-stake", DuelRules.check(5_000_001, 10_000, 5_000_000, 0, 3));
    }

    @Test
    void samePairOnlyThreeTimesADay() {
        assertEquals("duel-pair-limit", DuelRules.check(10_000, 10_000, 5_000_000, 3, 3));
    }

    @Test
    void prizeBurnsTheCommission() {
        assertEquals(19_000, DuelRules.prize(10_000, 0.05));   // $100 + $100 - 5 % = $190
        assertEquals(20_000, DuelRules.prize(10_000, 0));
        assertEquals(0, DuelRules.prize(10_000, 1.5));
    }

    @Test
    void lethalCountsAbsorption() {
        assertTrue(DuelRules.lethal(4, 0, 4));
        assertFalse(DuelRules.lethal(4, 4, 6));
        assertTrue(DuelRules.lethal(4, 4, 8));
    }

    @Test
    void eloClasificatorio() {
        org.junit.jupiter.api.Assertions.assertArrayEquals(new int[] {1016, 984}, DuelRules.elo(1000, 1000, 32, 100));
        int[] upset = DuelRules.elo(1000, 1400, 32, 100);   // gana el de menos puntos: sube mucho
        org.junit.jupiter.api.Assertions.assertEquals(1029, upset[0]);
        int[] fav = DuelRules.elo(1400, 1000, 32, 100);     // gana el favorito: sube poco (al menos 1)
        org.junit.jupiter.api.Assertions.assertEquals(1403, fav[0]);
        org.junit.jupiter.api.Assertions.assertEquals(100, DuelRules.elo(500, 101, 32, 100)[1], "nunca baja del piso");
    }
}
