package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class BestiaryRulesTest {

    private static final List<Integer> T = List.of(10, 50, 250, 1000, 5000);

    @Test
    void rangosPorMuertes() {
        assertEquals(0, BestiaryRules.rank(0, T));
        assertEquals(0, BestiaryRules.rank(9, T));
        assertEquals(1, BestiaryRules.rank(10, T));
        assertEquals(2, BestiaryRules.rank(50, T));
        assertEquals(4, BestiaryRules.rank(4999, T));
        assertEquals(5, BestiaryRules.rank(5000, T));
        assertEquals(5, BestiaryRules.rank(1_000_000, T));
        assertEquals(5, BestiaryRules.rank(1_000_000, List.of(1, 2, 3, 4, 5, 6, 7)));   // nunca más de 5 rangos
    }

    @Test
    void bonusMaximoCincoPorCiento() {
        assertEquals(0.0, BestiaryRules.bonus(0, 0.01, 0.05), 1e-9);
        assertEquals(0.03, BestiaryRules.bonus(3, 0.01, 0.05), 1e-9);
        assertEquals(0.05, BestiaryRules.bonus(5, 0.01, 0.05), 1e-9);
        // aunque el config pida más, el tope es 5 %
        assertEquals(0.05, BestiaryRules.bonus(5, 0.10, 0.50), 1e-9);
        assertEquals(0.05, BestiaryRules.bonus(99, 1.0, 1.0), 1e-9);
        for (int r = 0; r <= 10; r++) {
            assertTrue(BestiaryRules.bonus(r, 0.02, 0.2) <= BestiaryRules.HARD_MAX_BONUS);
        }
        assertEquals(0.0, BestiaryRules.bonus(3, -0.01, 0.05), 1e-9);
    }

    @Test
    void siguienteRango() {
        assertEquals(10, BestiaryRules.toNext(0, T));
        assertEquals(1, BestiaryRules.toNext(49, T));
        assertEquals(-1, BestiaryRules.toNext(5000, T));
    }

    @Test
    void familiasYCapitulos() {
        Map<String, Long> k = Map.of("zombie", 60L, "skeleton", 12L);
        assertTrue(BestiaryRules.familyComplete(k, List.of("zombie", "skeleton"), T, 1));
        assertFalse(BestiaryRules.familyComplete(k, List.of("zombie", "skeleton"), T, 2));
        assertFalse(BestiaryRules.familyComplete(k, List.of("zombie", "husk"), T, 1));
        assertFalse(BestiaryRules.familyComplete(k, List.of(), T, 1));
        assertTrue(BestiaryRules.chapterComplete(Set.of("a", "b", "c"), List.of("a", "b")));
        assertFalse(BestiaryRules.chapterComplete(Set.of("a"), List.of("a", "b")));
        assertFalse(BestiaryRules.chapterComplete(Set.of("a"), List.of()));
    }

    @Test
    void categoriasDeLogros() {
        assertEquals("oficios", BestiaryRules.category("nivel:mineria"));
        assertEquals("caza", BestiaryRules.category("bestiario"));
        assertEquals("constancia", BestiaryRules.category("racha"));
        assertEquals("comunidad", BestiaryRules.category("clan"));
        assertEquals("exploracion", BestiaryRules.category("paginas"));
    }
}
