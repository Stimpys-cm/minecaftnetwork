package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RiftRulesTest {

    private static final List<String> WORLDS = List.of("recursos", "world");

    private static RiftRules.Spot at(String w, int x, int z, boolean city, boolean claim, boolean ground, List<RiftRules.Center> others) {
        return RiftRules.check(w, x, z, WORLDS, 3000, 0, 0, 500, city, claim, ground, others, 300);
    }

    @Test
    void validacionDeUbicacion() {
        assertEquals(RiftRules.Spot.OK, at("recursos", 1000, -800, false, false, true, List.of()));
        assertEquals(RiftRules.Spot.WRONG_WORLD, at("world_nether", 1000, 0, false, false, true, List.of()));
        assertEquals(RiftRules.Spot.OUTSIDE_BORDER, at("world", 3001, 0, false, false, true, List.of()));
        assertEquals(RiftRules.Spot.NEAR_SPAWN, at("world", 300, 300, false, false, true, List.of()));
        assertEquals(RiftRules.Spot.IN_CITY, at("world", 1000, 1000, true, false, true, List.of()));
        assertEquals(RiftRules.Spot.IN_CLAIM, at("world", 1000, 1000, false, true, true, List.of()));
        assertEquals(RiftRules.Spot.BAD_GROUND, at("world", 1000, 1000, false, false, false, List.of()));
        List<RiftRules.Center> other = List.of(new RiftRules.Center("world", 1100, 1000));
        assertEquals(RiftRules.Spot.NEAR_RIFT, at("world", 1000, 1000, false, false, true, other));
        assertEquals(RiftRules.Spot.OK, at("recursos", 1000, 1000, false, false, true, other));   // otro mundo
        assertEquals(RiftRules.Spot.OK, at("world", 1400, 1000, false, false, true, other));
    }

    @Test
    void creceCadaDosHoras() {
        long h2 = 2 * 3_600_000L;
        assertEquals(1, RiftRules.level(1, 0, h2 - 1, h2, 5));
        assertEquals(2, RiftRules.level(1, 0, h2, h2, 5));
        assertEquals(5, RiftRules.level(1, 0, 100 * h2, h2, 5));
        assertEquals(3, RiftRules.level(3, 10, 5, h2, 5));
    }

    @Test
    void repartoPorParticipacion() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID c = UUID.randomUUID();
        Map<UUID, Double> dmg = new HashMap<>();
        dmg.put(a, 70.0);
        dmg.put(b, 28.0);
        dmg.put(c, 2.0);   // 2 %: no llega al 3 %
        Map<UUID, Integer> r = RiftRules.share(dmg, 100, 0.03);
        assertEquals(70, r.get(a));
        assertEquals(28, r.get(b));
        assertTrue(!r.containsKey(c));
        assertTrue(RiftRules.share(Map.of(), 100, 0.03).isEmpty());
        assertEquals(1, RiftRules.share(Map.of(a, 1.0, b, 99.0), 10, 0.0).get(a));   // al menos 1
    }

    @Test
    void oleadas() {
        assertEquals(4, RiftRules.waveSize(3, 1, 1, 12));
        assertEquals(12, RiftRules.waveSize(3, 5, 10, 12));
    }
}
