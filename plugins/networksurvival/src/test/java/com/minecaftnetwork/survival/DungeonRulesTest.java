package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

class DungeonRulesTest {

    @Test
    void huecosYEspera() {
        assertEquals(0, DungeonRules.freeSlot(Set.of(), 3));
        assertEquals(1, DungeonRules.freeSlot(Set.of(0, 2), 3));
        assertEquals(-1, DungeonRules.freeSlot(Set.of(0, 1, 2), 3));
        assertEquals(0, DungeonRules.cooldownLeft(0, 60_000, 5));
        assertEquals(50_000, DungeonRules.cooldownLeft(1_000, 60_000, 11_000));
        assertEquals(0, DungeonRules.cooldownLeft(1_000, 60_000, 61_000));
        assertEquals(0, DungeonRules.cooldownLeft(1_000, 0, 2_000));
    }

    @Test
    void puzleDeOrden() {
        List<Integer> seq = DungeonRules.sequence(4, new Random(7));
        assertEquals(Set.of(0, 1, 2, 3), Set.copyOf(seq));
        assertEquals(DungeonRules.Click.RIGHT, DungeonRules.click(seq, 0, seq.get(0)));
        assertEquals(DungeonRules.Click.WRONG, DungeonRules.click(seq, 1, seq.get(0)));
        assertEquals(DungeonRules.Click.DONE, DungeonRules.click(seq, 3, seq.get(3)));
        assertEquals(DungeonRules.Click.WRONG, DungeonRules.click(seq, 4, seq.get(3)));
    }
}
