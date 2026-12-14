package com.minecaftnetwork.survival;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.SplittableRandom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class DungeonPowerRulesTest {

    @Test
    void cadaOleadaEsMasDura() {
        assertEquals(1.5, DungeonPowerRules.scale(1.5, 0.2, 1), 1e-9);
        assertEquals(1.5 * 1.4, DungeonPowerRules.scale(1.5, 0.2, 3), 1e-9);
    }

    @Test
    void notas() {
        assertEquals("S", DungeonPowerRules.grade(5 * 60_000, 15 * 60_000, 0, 3));
        assertEquals("A", DungeonPowerRules.grade(12 * 60_000, 15 * 60_000, 0, 3));
        assertEquals("B", DungeonPowerRules.grade(5 * 60_000, 15 * 60_000, 1, 2));
        assertEquals("C", DungeonPowerRules.grade(5 * 60_000, 15 * 60_000, 3, 2));
    }

    @Test
    void botinPorPesos() {
        List<DungeonPowerRules.Loot> t = List.of(new DungeonPowerRules.Loot("a", 0), new DungeonPowerRules.Loot("b", 5));
        SplittableRandom r = new SplittableRandom(1);
        for (int i = 0; i < 50; i++) {
            assertEquals("b", DungeonPowerRules.roll(t, r).what());
        }
        assertNull(DungeonPowerRules.roll(List.of(), r));
    }

    @Test
    void tiradas() {
        assertEquals(2 + 2 + 3, DungeonPowerRules.rolls(2, 2, 7, 3));
    }
}
