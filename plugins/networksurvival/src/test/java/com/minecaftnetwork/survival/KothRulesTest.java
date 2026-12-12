package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class KothRulesTest {

    @Test
    void captura() {
        KothRules.State s = KothRules.State.EMPTY;
        for (int i = 0; i < 89; i++) {
            s = KothRules.step(s, Set.of("ciudad:1"), 2);
        }
        assertEquals("ciudad:1", s.holder());
        assertFalse(KothRules.captured(s, 180), "178 s: aún no");
        s = KothRules.step(s, Set.of("ciudad:1"), 2);
        assertTrue(KothRules.captured(s, 180), "180 s dentro solo");
    }

    @Test
    void disputadaYRobo() {
        KothRules.State s = new KothRules.State("clan:3", 10);
        assertEquals(s, KothRules.step(s, Set.of("clan:3", "ciudad:1"), 2), "disputada: se congela");
        assertEquals(s, KothRules.step(s, Set.of(), 2), "vacía: se congela");
        s = KothRules.step(s, Set.of("ciudad:1"), 6);
        assertEquals("clan:3", s.holder(), "primero baja el contador del otro");
        assertEquals(4, s.seconds(), 1e-9);
        s = KothRules.step(s, Set.of("ciudad:1"), 6);
        assertEquals("ciudad:1", s.holder());
        assertEquals(0, s.seconds(), 1e-9, "empieza de cero");
        assertFalse(KothRules.captured(KothRules.State.EMPTY, 0));
        assertNull(KothRules.State.EMPTY.holder());
    }

    @Test
    void bandosParticipantesYCiudad() {
        UUID a = new UUID(0, 1), b = new UUID(0, 2);
        assertEquals("ciudad:4", KothRules.side(4, 9, a), "la ciudad manda sobre el clan");
        assertEquals("clan:9", KothRules.side(null, 9, a));
        assertEquals("jugador:" + a, KothRules.side(null, null, a));
        assertEquals(Set.of(a), KothRules.participants(Map.of(a, 120, b, 119), 120));
        assertEquals(40_000, KothRules.cityShare(200_000, 0.20));
        assertTrue(KothRules.due(0, 3 * 3_600_000L, 3 * 3_600_000L));
        assertFalse(KothRules.due(1, 3 * 3_600_000L, 3 * 3_600_000L));
    }
}
