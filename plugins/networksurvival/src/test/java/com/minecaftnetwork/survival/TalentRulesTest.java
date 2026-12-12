package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TalentRulesTest {

    private final Set<Integer> tiers = Set.of(10, 50);

    @Test
    void needsTheLevel() {
        assertFalse(TalentRules.canChoose(9, 10, tiers, Map.of()));
        assertTrue(TalentRules.canChoose(10, 10, tiers, Map.of()));
        assertTrue(TalentRules.canChoose(37, 10, tiers, Map.of()));
        assertFalse(TalentRules.canChoose(49, 50, tiers, Map.of()));
    }

    @Test
    void onlyOncePerTier() {
        Map<Integer, Character> chosen = new HashMap<>();
        chosen.put(10, 'A');
        assertFalse(TalentRules.canChoose(20, 10, tiers, chosen));
    }

    @Test
    void onlyConfiguredMultiplesOfFive() {
        assertFalse(TalentRules.canChoose(20, 15, tiers, Map.of()), "15 no tiene talentos configurados");
        assertFalse(TalentRules.canChoose(20, 12, Set.of(12), Map.of()), "12 no es múltiplo de 5");
        assertFalse(TalentRules.canChoose(20, 0, Set.of(0), Map.of()));
    }

    @Test
    void pendingInOrder() {
        assertEquals(List.of(10, 50), TalentRules.pending(50, tiers, Map.of()));
        assertEquals(List.of(50), TalentRules.pending(50, tiers, Map.of(10, 'B')));
        assertEquals(List.of(), TalentRules.pending(9, tiers, Map.of()));
    }

    @Test
    void choicesAndResetCost() {
        assertTrue(TalentRules.validChoice('A', false));
        assertFalse(TalentRules.validChoice('B', false));
        assertTrue(TalentRules.validChoice('B', true));
        assertFalse(TalentRules.validChoice('C', true));
        assertEquals(0, TalentRules.resetCost("T1", "", 500_000));
        assertEquals(500_000, TalentRules.resetCost("T1", "T1", 500_000), "ya usó el gratis de esta temporada");
        assertEquals(500_000, TalentRules.resetCost("", "", 500_000), "sin temporada no hay gratis");
    }
}
