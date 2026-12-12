package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LotteryDrawTest {

    @Test
    void moreTicketsMoreChances() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        Map<UUID, Integer> t = new LinkedHashMap<>();
        t.put(a, 1);
        t.put(b, 9);
        assertEquals(a, LotteryDraw.pick(t, 0.0));
        assertEquals(a, LotteryDraw.pick(t, 0.099));
        assertEquals(b, LotteryDraw.pick(t, 0.1));
        assertEquals(b, LotteryDraw.pick(t, 0.999));
        assertNull(LotteryDraw.pick(Map.of(), 0.5));
    }

    @Test
    void winnerGets75PercentAndTheRestIsDestroyed() {
        assertEquals(187_500, LotteryDraw.prize(250_000, 0.75));
        assertEquals(0, LotteryDraw.prize(0, 0.75));
    }
}
