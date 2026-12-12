package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.minecaftnetwork.survival.UpkeepRules.State;
import com.minecaftnetwork.survival.UpkeepRules.Upgrade;
import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.LocalTime;
import org.junit.jupiter.api.Test;

class UpkeepRulesTest {

    @Test
    void escalonesDeImpagoDeUnoACuatro() {
        UpkeepRules.Step s = UpkeepRules.week(0, 100, 0);
        assertEquals(1, s.debtWeeks());
        assertEquals(State.DEUDA, s.state());
        s = UpkeepRules.week(0, 100, s.debtWeeks());
        assertEquals(State.SUSPENDIDA, s.state());
        s = UpkeepRules.week(0, 100, s.debtWeeks());
        assertEquals(State.EMBARGADA, s.state());
        s = UpkeepRules.week(0, 100, s.debtWeeks());
        assertEquals(State.DISUELTA, s.state());
        assertEquals(4, UpkeepRules.week(0, 100, 4).debtWeeks(), "tope 4");
        UpkeepRules.Step paid = UpkeepRules.week(100, 100, 3);
        assertTrue(paid.paid());
        assertEquals(0, paid.debtWeeks());
        assertEquals(State.ACTIVA, paid.state());
        assertTrue(UpkeepRules.perksOn(State.DEUDA));
        assertFalse(UpkeepRules.perksOn(State.SUSPENDIDA));
        assertFalse(UpkeepRules.good(State.DEUDA));
    }

    @Test
    void cobroYMejora() {
        assertEquals(600_000 + 3 * 30_000 + 5 * 10_000, UpkeepRules.charge(600_000, 3, 30_000, 5, 10_000));
        assertEquals(Upgrade.OK, UpkeepRules.upgrade(1, 4, State.ACTIVA, 25_000_000, 25_000_000, 5, 5, 5, 5));
        assertEquals(Upgrade.CITIZENS, UpkeepRules.upgrade(1, 4, State.ACTIVA, 25_000_000, 25_000_000, 5, 5, 4, 5));
        assertEquals(Upgrade.MONEY, UpkeepRules.upgrade(1, 4, State.ACTIVA, 1, 25_000_000, 5, 5, 5, 5));
        assertEquals(Upgrade.STARS, UpkeepRules.upgrade(1, 4, State.ACTIVA, 25_000_000, 25_000_000, 4, 5, 5, 5));
        assertEquals(Upgrade.NOT_ACTIVE, UpkeepRules.upgrade(1, 4, State.DEUDA, 25_000_000, 0, 5, 0, 5, 0));
        assertEquals(Upgrade.MAX_LEVEL, UpkeepRules.upgrade(4, 4, State.ACTIVA, 0, 0, 0, 0, 0, 0));
    }

    @Test
    void periodoSemanalDomingoOchoDeLaNoche() {
        LocalTime at = LocalTime.of(20, 0);
        long sun = LocalDateTime.of(2026, 12, 13, 20, 0).toLocalDate().toEpochDay();   // domingo
        assertEquals(sun - 7, UpkeepRules.period(LocalDateTime.of(2026, 12, 13, 19, 59), DayOfWeek.SUNDAY, at));
        assertEquals(sun, UpkeepRules.period(LocalDateTime.of(2026, 12, 13, 20, 0), DayOfWeek.SUNDAY, at));
        assertEquals(sun, UpkeepRules.period(LocalDateTime.of(2026, 12, 16, 9, 0), DayOfWeek.SUNDAY, at));
        assertEquals(sun + 7, UpkeepRules.period(LocalDateTime.of(2026, 12, 20, 21, 0), DayOfWeek.SUNDAY, at));
    }
}
