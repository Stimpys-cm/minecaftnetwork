package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class BossRulesTest {

    @Test
    void repartoTop3YMinimoDeTresPorCiento() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID c = UUID.randomUUID();
        UUID d = UUID.randomUUID();
        UUID e = UUID.randomUUID();
        UUID f = UUID.randomUUID();
        Map<UUID, Double> dmg = new LinkedHashMap<>();
        dmg.put(e, 50.0);    // 5 %: participante
        dmg.put(a, 400.0);   // 40 %: top 1
        dmg.put(c, 150.0);   // 15 %: top 3
        dmg.put(b, 280.0);   // 28 %: top 2
        dmg.put(d, 100.0);   // 10 %: participante (cuarto)
        dmg.put(f, 20.0);    // 2 %: nada
        Map<UUID, BossRules.Tier> t = BossRules.tiers(dmg, 0.03);
        assertEquals(BossRules.Tier.TOP1, t.get(a));
        assertEquals(BossRules.Tier.TOP2_3, t.get(b));
        assertEquals(BossRules.Tier.TOP2_3, t.get(c));
        assertEquals(BossRules.Tier.PARTICIPANT, t.get(d));
        assertEquals(BossRules.Tier.PARTICIPANT, t.get(e));
        assertFalse(t.containsKey(f));
        assertEquals(5, t.size());
    }

    @Test
    void elMinimoTambienAplicaAlTop() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        Map<UUID, Double> dmg = new LinkedHashMap<>();
        dmg.put(a, 98.0);
        dmg.put(b, 2.0);   // sería el segundo, pero no llega al 3 %
        Map<UUID, BossRules.Tier> t = BossRules.tiers(dmg, 0.03);
        assertEquals(BossRules.Tier.TOP1, t.get(a));
        assertFalse(t.containsKey(b));
        assertTrue(BossRules.tiers(Map.of(), 0.03).isEmpty());
        assertTrue(BossRules.tiers(Map.of(a, 0.0), 0.03).isEmpty());
    }

    @Test
    void vidaYRotacion() {
        assertEquals(1000, BossRules.health(1000, 1, 0.12), 1e-9);
        assertEquals(1360, BossRules.health(1000, 4, 0.12), 1e-9);
        assertEquals(1000, BossRules.health(1000, 0, 0.12), 1e-9);
        assertEquals(1, BossRules.next(0, 4));
        assertEquals(0, BossRules.next(3, 4));
        assertEquals(0, BossRules.next(5, 0));
    }

    @Test
    void fasesPorVida() {
        assertEquals(0, BossRules.phase(1.0, 3, 0));
        assertEquals(0, BossRules.phase(0.67, 3, 0));
        assertEquals(1, BossRules.phase(0.66, 3, 0));
        assertEquals(2, BossRules.phase(0.33, 3, 1));
        assertEquals(2, BossRules.phase(0.0, 3, 2));
        assertEquals(2, BossRules.phase(0.9, 3, 2), "si se cura no vuelve a la fase anterior");
        assertEquals(0, BossRules.phase(0.1, 1, 0), "sin fases");
    }
}
