package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class InflationMathTest {

    private static double f(long now, long weekAgo, double days) {
        return InflationMath.factor(now, weekAgo, days, 14, 0.03, 2.0, 0.70, 1.10);
    }

    @Test
    void onTargetIsOne() {
        assertEquals(1.0, f(103_000, 100_000, 30), 1e-9);
    }

    @Test
    void fastGrowthLowersFaucets() {
        assertEquals(0.86, f(110_000, 100_000, 30), 1e-9);   // 10 %: 1 - 2 × 0.07
    }

    @Test
    void clampedAtBothEnds() {
        assertEquals(0.70, f(200_000, 100_000, 30), 1e-9);   // +100 %
        assertEquals(1.10, f(50_000, 100_000, 30), 1e-9);    // -50 %
        assertEquals(1.06, f(100_000, 100_000, 30), 1e-9);   // sin crecer: 1 + 2 × 0.03
    }

    @Test
    void firstTwoWeeksAndMissingDataAreNeutral() {
        assertEquals(1.0, f(200_000, 100_000, 13.9), 1e-9);
        assertEquals(1.0, f(200_000, 0, 30), 1e-9);
    }

    @Test
    void applyRoundsToCents() {
        assertEquals(86.0, InflationMath.apply(100, 0.86), 1e-9);
        assertEquals(0.33, InflationMath.apply(0.47, 0.70), 1e-9);
    }
}
