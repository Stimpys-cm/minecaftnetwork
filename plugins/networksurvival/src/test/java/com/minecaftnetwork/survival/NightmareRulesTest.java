package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class NightmareRulesTest {

    private static final List<String> ALL = List.of("VAMPIRICO", "EXPLOSIVO", "ENJAMBRE", "RAICES_ATRAPANTES", "NIEBLA", "FURIOSO", "REFLEJO");

    @Test
    void escalaPorNivel() {
        assertEquals(50_000, NightmareRules.entry(50_000, 0, 2.0, 0.25));
        assertEquals(100_000, NightmareRules.entry(50_000, 1, 2.0, 0.25));
        assertEquals(125_000, NightmareRules.entry(50_000, 2, 2.0, 0.25));
        assertEquals(200_000, NightmareRules.entry(50_000, 5, 2.0, 0.25));
        assertEquals(1.0, NightmareRules.strength(0, 0.8, 0.2), 1e-9);
        assertEquals(1.8, NightmareRules.strength(1, 0.8, 0.2), 1e-9);
        assertEquals(2.6, NightmareRules.strength(5, 0.8, 0.2), 1e-9);
        assertEquals(1, NightmareRules.affixCount(2, 1, 2, 3));
        assertEquals(2, NightmareRules.affixCount(3, 1, 2, 3));
        assertEquals(3, NightmareRules.affixCount(5, 1, 2, 3));
    }

    @Test
    void castigoConTope() {
        assertEquals(25_000, NightmareRules.deathPenalty(100_000, 0.25, 500_000));
        assertEquals(500_000, NightmareRules.deathPenalty(100_000_000, 0.25, 500_000), "tope de $5,000");
        assertEquals(0, NightmareRules.deathPenalty(-10, 0.25, 500_000));
    }

    @Test
    void rotacionDeAfijos() {
        List<String> a = NightmareRules.affixes(ALL, "2026-W50", 3);
        assertEquals(a, NightmareRules.affixes(ALL, "2026-W50", 3), "igual toda la semana");
        assertEquals(3, new HashSet<>(a).size());
        assertEquals(a.subList(0, 1), NightmareRules.affixes(ALL, "2026-W50", 1), "los niveles bajos toman los primeros");
        Set<List<String>> weeks = new HashSet<>();
        for (int w = 1; w <= 10; w++) {
            weeks.add(NightmareRules.affixes(ALL, String.format("2026-W%02d", w), 3));
        }
        assertTrue(weeks.size() > 5, "cambia de semana en semana");
        assertNotEquals(NightmareRules.affixes(ALL, "2026-W50", 3), NightmareRules.affixes(ALL, "2026-W51", 3));
    }

    @Test
    void rankingSemanal() {
        java.util.UUID a = new java.util.UUID(0, 1), b = new java.util.UUID(0, 2), c = new java.util.UUID(0, 3);
        List<NightmareRules.Clear> top = NightmareRules.rank(List.of(
                new NightmareRules.Clear(a, 2, 300_000), new NightmareRules.Clear(b, 3, 900_000),
                new NightmareRules.Clear(a, 3, 600_000), new NightmareRules.Clear(c, 1, 100_000),
                new NightmareRules.Clear(b, 3, 950_000)), 10);
        assertEquals(List.of(a, b, c), top.stream().map(NightmareRules.Clear::player).toList(), "más nivel y luego menos tiempo");
        assertEquals(600_000, top.get(0).millis(), "la mejor marca de cada uno");
        assertEquals(1, NightmareRules.rank(top, 1).size());
    }
}
