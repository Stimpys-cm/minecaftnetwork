package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class StargazeRulesTest {

    @Test
    void mirarElCieloDaPolvoConTope() {
        assertTrue(StargazeRules.gazing(-60f, 70, 69, 45));
        assertFalse(StargazeRules.gazing(-30f, 70, 69, 45), "no mira lo bastante arriba");
        assertFalse(StargazeRules.gazing(-80f, 40, 69, 45), "hay techo encima");
        assertFalse(StargazeRules.reward(2, 0, 3, 6));
        assertTrue(StargazeRules.reward(3, 0, 3, 6));
        assertTrue(StargazeRules.reward(6, 1, 3, 6));
        assertFalse(StargazeRules.reward(21, 6, 3, 6), "tope por evento");
    }
}
