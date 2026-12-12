package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class MarketPricingTest {

    /** Valores de docs/config.yml: 100 % hasta $4,000, 50 % hasta $8,000, 20 % hasta $12,000; tope $12,000. */
    private final MarketPricing fixed = new MarketPricing(List.of(
            new MarketPricing.Tier(400_000, 1.0), new MarketPricing.Tier(800_000, 0.5), new MarketPricing.Tier(1_200_000, 0.2)),
            1_200_000, false, 0.30, 0.7, 12);
    private final MarketPricing dynamic = new MarketPricing(List.of(new MarketPricing.Tier(1_200_000, 1.0)),
            1_200_000, true, 0.30, 0.7, 12);

    @Test
    void firstTierPaysFullPrice() {
        MarketPricing.Quote q = fixed.quote(0, 0, 1000, 100, 50);   // 50 x $1.00
        assertEquals(50, q.units());
        assertEquals(5_000, q.netCents());
    }

    @Test
    void tiersPayLessAsYouEarnMore() {
        assertEquals(10_000, fixed.quote(0, 0, 1000, 10_000, 1).netCents());          // 100 %
        assertEquals(5_000, fixed.quote(400_000, 0, 1000, 10_000, 1).netCents());     // 50 %
        assertEquals(2_000, fixed.quote(800_000, 0, 1000, 10_000, 1).netCents());     // 20 %
    }

    @Test
    void hardCapStopsTheSaleAndNeverGoesOver() {
        MarketPricing.Quote q = fixed.quote(1_199_000, 0, 1000, 10_000, 64);
        assertEquals(1, q.units());              // solo cabía lo que faltaba para el tope
        assertEquals(1_000, q.netCents());
        assertEquals(0, fixed.quote(1_200_000, 0, 1000, 10_000, 64).units());
    }

    @Test
    void earningFromZeroToCapSellsTheRightAmount() {
        // $100 por unidad: 40 al 100 % ($4,000) + 80 al 50 % ($4,000) + 200 al 20 % ($4,000) = 320 unidades
        MarketPricing.Quote q = fixed.quote(0, 0, 1000, 10_000, 10_000);
        assertEquals(320, q.units());
        assertEquals(1_200_000, q.netCents());
    }

    @Test
    void dynamicPriceDropsWithVolumeAndHasAFloor() {
        assertEquals(1.0, dynamic.dynamicMult(0, 1000), 1e-9);
        assertEquals(0.65, dynamic.dynamicMult(500, 1000), 1e-9);
        assertEquals(0.30, dynamic.dynamicMult(5_000, 1000), 1e-9);
        MarketPricing.Quote q = dynamic.quote(0, 0, 100, 100, 100);
        assertTrue(q.netCents() < 100 * 100);
        assertEquals(100, q.rollingAfter(), 1e-9);
    }

    @Test
    void volumeHalvesEveryHalfLife() {
        assertEquals(500, dynamic.decay(1000, 12 * 3_600_000L), 1e-6);
        assertEquals(250, dynamic.decay(1000, 24 * 3_600_000L), 1e-6);
        assertEquals(1000, dynamic.decay(1000, 0), 1e-9);
    }
}
