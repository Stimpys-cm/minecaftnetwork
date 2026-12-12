package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class PassRulesTest {

    @Test
    void xpPorNivel() {
        assertEquals(0, PassRules.tier(999, 1000, 60));
        assertEquals(1, PassRules.tier(1000, 1000, 60));
        assertEquals(60, PassRules.tier(999_999, 1000, 60), "tope de 60");
        assertEquals(1, PassRules.toNext(999, 1000, 60));
        assertEquals(1000, PassRules.toNext(1000, 1000, 60));
        assertEquals(0, PassRules.toNext(60_000, 1000, 60));
        assertEquals("polvo", PassRules.freeKind(1));
        assertEquals("llave", PassRules.freeKind(5));
        assertEquals("titulo", PassRules.freeKind(60));
    }

    @Test
    void reclamarUnaVez() {
        byte[] bits = new byte[0];
        assertEquals(List.of(1, 2, 3), PassRules.claimable(bits, 3));
        bits = PassRules.mark(bits, 2);
        assertTrue(PassRules.claimed(bits, 2));
        assertFalse(PassRules.claimed(bits, 1));
        assertEquals(List.of(1, 3), PassRules.claimable(bits, 3));
        bits = PassRules.mark(bits, 60);
        assertEquals(8, bits.length, "60 niveles caben en 8 bytes (la columna es de 32)");
        assertTrue(PassRules.claimed(bits, 60));
        assertFalse(PassRules.claimed(bits, 59));
        assertFalse(PassRules.claimed(bits, 0));
    }
}
