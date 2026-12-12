package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SkillCurveTest {

    private final SkillCurve c = SkillCurve.DEFAULT;

    @Test
    void followsTheFormula() {
        assertEquals(100, c.need(1));
        assertEquals(303, c.need(2));            // 100 × 2^1.6 = 303.1
        assertEquals(3981, c.need(10));          // 100 × 10^1.6 = 3981.07
        assertEquals(52_282, c.need(50));        // 100 × 50^1.6 = 52282.0
    }

    @Test
    void levelsAndTotalsAgree() {
        for (int l = 0; l <= 50; l++) {
            long t = c.total(l);
            assertEquals(l, c.level(t), "justo al llegar al nivel " + l);
            if (l > 0) {
                assertEquals(l - 1, c.level(t - 1), "un punto antes del nivel " + l);
            }
            assertEquals(0, c.into(t));
        }
        assertEquals(0, c.level(0));
        assertEquals(50, c.level(Long.MAX_VALUE / 4), "no pasa del máximo");
    }

    @Test
    void eachLevelCostsMoreThanThePrevious() {
        for (int l = 2; l <= 50; l++) {
            assertTrue(c.need(l) > c.need(l - 1));
        }
    }

    @Test
    void doublingBaseKeepsLevelsWhenXpIsDoubled() {
        SkillCurve old = new SkillCurve(50, 1.6, 50);
        for (long xp = 0; xp < 600_000; xp += 977) {
            assertEquals(old.level(xp), c.level(xp * 2), "xp " + xp);
        }
    }
}
