package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class EssenceRulesTest {

    @Test
    void weeklyStarCap() {
        assertEquals(1, EssenceRules.starsAllowed(0, 1, 4));
        assertEquals(2, EssenceRules.starsAllowed(2, 3, 4), "solo caben 2 más");
        assertEquals(0, EssenceRules.starsAllowed(4, 1, 4));
        assertEquals(0, EssenceRules.starsAllowed(9, 1, 4), "si ya se pasó, nada");
        assertEquals(0, EssenceRules.starsAllowed(0, 0, 4));
    }

    @Test
    void stackingNeverPassesTwo() {
        assertEquals(2.0, EssenceRules.stack(2.0, 2.0, 1.5), 1e-9);   // Trébol ×2 + booster +50 %
        assertEquals(1.5, EssenceRules.stack(2.0, 1.5), 1e-9);
        assertEquals(2.0, EssenceRules.stack(2.0, 2.0), 1e-9);
        assertEquals(1.0, EssenceRules.stack(2.0), 1e-9);
        assertEquals(1.0, EssenceRules.stack(2.0, 0, -1), 1e-9, "los valores inválidos no cuentan");
    }

    @Test
    void isoWeeks() {
        assertEquals("2026-W50", EssenceRules.isoWeek(LocalDate.of(2026, 12, 10)));
        assertEquals("2026-W53", EssenceRules.isoWeek(LocalDate.of(2026, 12, 31)));
        assertEquals("2027-W01", EssenceRules.isoWeek(LocalDate.of(2027, 1, 4)));
    }

    @Test
    void dustConversion() {
        assertArrayEquals(new int[] {2, 3}, EssenceRules.dustToStars(23, 10));
        assertArrayEquals(new int[] {0, 9}, EssenceRules.dustToStars(9, 10));
        assertArrayEquals(new int[] {0, 5}, EssenceRules.dustToStars(5, 0));
    }
}
