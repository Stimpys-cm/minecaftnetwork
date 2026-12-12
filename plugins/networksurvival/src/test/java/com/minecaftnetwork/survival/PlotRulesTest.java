package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.minecaftnetwork.survival.PlotRules.State;
import org.junit.jupiter.api.Test;

class PlotRulesTest {

    private static final long DAY = 86_400_000L;

    @Test
    void quemaDiezPorCientoEnVentaYCincoEnAlquiler() {
        assertEquals(new PlotRules.Split(1_800_000, 200_000), PlotRules.split(2_000_000, 0.10));
        assertEquals(new PlotRules.Split(28_500, 1_500), PlotRules.split(30_000, 0.05));
        assertEquals(new PlotRules.Split(0, 0), PlotRules.split(-5, 0.10));
        assertEquals(new PlotRules.Split(1, 0), PlotRules.split(1, 0.10), "se redondea");
    }

    @Test
    void graciaLuegoCongeladaLuegoDesalojo() {
        long since = 1_000 * DAY;
        assertEquals(State.OCUPADA, PlotRules.state(0, since + 100 * DAY, 7, 14));
        assertEquals(State.OCUPADA, PlotRules.state(since, since - 1, 7, 14));
        assertEquals(State.MOROSA, PlotRules.state(since, since, 7, 14));
        assertEquals(State.MOROSA, PlotRules.state(since, since + 7 * DAY - 1, 7, 14));
        assertEquals(State.CONGELADA, PlotRules.state(since, since + 7 * DAY, 7, 14));
        assertEquals(State.CONGELADA, PlotRules.state(since, since + 21 * DAY - 1, 7, 14));
        assertEquals(State.DESALOJO, PlotRules.state(since, since + 21 * DAY, 7, 14));
    }

    @Test
    void desdeCuandoDebeYRenovar() {
        long now = 500 * DAY;
        assertEquals(0, PlotRules.overdueSince(now + DAY, now, 0, 0), "alquiler al día");
        assertEquals(now - DAY, PlotRules.overdueSince(now - DAY, now, 0, 0));
        assertEquals(now - 3 * DAY, PlotRules.overdueSince(now - DAY, now, 500, now - 3 * DAY), "lo más antiguo");
        assertEquals(now - 2 * DAY, PlotRules.overdueSince(0, now, 500, now - 2 * DAY));
        assertEquals(now + 7 * DAY, PlotRules.renew(now - 3 * DAY, now));
        assertEquals(now + 9 * DAY, PlotRules.renew(now + 2 * DAY, now));
        assertEquals(15_000, PlotRules.dailyTax(10_000, 1.5));
        assertEquals(0, PlotRules.dailyTax(10_000, 0));
    }
}
