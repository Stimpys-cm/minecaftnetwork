package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class MobPayoutTest {

    private static final long MIN = 60_000;
    /** Valores de docs/config.yml: 50 % del daño, celdas de 32, 10 min, 40 muertes, ×0.10, $200/h, $1,500/día. */
    private final MobPayout payout = new MobPayout(0.5, 32, 10 * MIN, 40, 0.10, 20_000, 150_000);
    private final UUID ana = UUID.randomUUID();

    @Test
    void playerMustDealHalfTheHealth() {
        assertFalse(payout.enoughDamage(9.9, 20));
        assertTrue(payout.enoughDamage(10, 20));
    }

    @Test
    void cellsAre32BlocksAndHandleNegatives() {
        assertEquals(payout.cell("w", 0, 0), payout.cell("w", 31, 31));
        assertNotEquals(payout.cell("w", 31, 0), payout.cell("w", 32, 0));
        assertNotEquals(payout.cell("w", 0, 0), payout.cell("w", -1, 0));
        assertNotEquals(payout.cell("w", 0, 0), payout.cell("nether", 0, 0));
    }

    @Test
    void denseFarmGetsPenalizedAfter40Kills() {
        String cell = payout.cell("w", 100, 100);
        for (int i = 0; i < 40; i++) {
            assertEquals(1.0, payout.densityMult(cell, i * 1000L));
        }
        assertEquals(0.10, payout.densityMult(cell, 41_000));
        // otra celda no se ve afectada
        assertEquals(1.0, payout.densityMult(payout.cell("w", 500, 500), 41_000));
    }

    @Test
    void penaltyEndsWhenTheWindowPasses() {
        String cell = payout.cell("w", 0, 0);
        for (int i = 0; i < 45; i++) {
            payout.densityMult(cell, 0);
        }
        assertEquals(0.10, payout.densityMult(cell, 5 * MIN));
        assertEquals(1.0, payout.densityMult(cell, 10 * MIN + 1));   // las de minuto 0 ya salieron de la ventana
    }

    @Test
    void hourlyAndDailyCaps() {
        assertEquals(19_000, payout.capAndRecord(ana, 19_000, 1, 1));
        assertEquals(1_000, payout.capAndRecord(ana, 5_000, 1, 1));    // tope de $200 la hora
        assertEquals(0, payout.capAndRecord(ana, 5_000, 1, 1));
        long total = 20_000;
        for (long h = 2; h < 20; h++) {
            total += payout.capAndRecord(ana, 20_000, h, 1);
        }
        assertEquals(150_000, total);                                   // tope de $1,500 al día
        assertEquals(20_000, payout.capAndRecord(ana, 20_000, 21, 2)); // día nuevo
    }

    @Test
    void savedDayCountsTowardsTheCap() {
        payout.loadDay(ana, 5, 149_000);
        assertEquals(1_000, payout.capAndRecord(ana, 20_000, 100, 5));
    }
}
