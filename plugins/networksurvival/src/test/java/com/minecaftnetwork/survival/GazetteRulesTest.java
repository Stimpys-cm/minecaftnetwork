package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class GazetteRulesTest {

    @Test
    void armado() {
        List<String> many = new ArrayList<>();
        for (int i = 1; i <= 15; i++) {
            many.add("Récord " + i);
        }
        List<GazetteRules.Section> sections = List.of(
                new GazetteRules.Section("Pesadilla", List.of("1. Ana · V · 12:30")),
                new GazetteRules.Section("KOTH", List.of()),
                new GazetteRules.Section("Récords", many));
        List<String> pages = GazetteRules.pages("2026-W50", sections);
        assertEquals(4, pages.size(), "portada + Pesadilla + Récords en 2 páginas; KOTH vacío no sale");
        assertTrue(pages.get(0).contains("2026-W50"));
        assertTrue(pages.get(1).contains("Ana"));
        assertTrue(pages.get(3).contains("(sigue)"));
        assertFalse(String.join("", pages).contains("KOTH"));
        String d = GazetteRules.discord("2026-W50", sections, 2000);
        assertTrue(d.startsWith("**Gaceta Botánica · 2026-W50**"));
        assertFalse(d.contains("KOTH"));
        assertTrue(d.contains("• Récord 15"));
        assertEquals(50, GazetteRules.discord("2026-W50", sections, 50).length(), "cabe en el límite de Discord");
    }

    @org.junit.jupiter.api.Test
    void indiceBotanico() {
        org.junit.jupiter.api.Assertions.assertEquals(List.of(), GazetteRules.index(0, 0, 0), "sin fotos no sale");
        org.junit.jupiter.api.Assertions.assertEquals(List.of("Dinero en circulación: $1,050,000", "Cambio en la semana: +5.0 %",
                "Premios al 95 % (frenando la inflación)"), GazetteRules.index(105_000_000, 100_000_000, 0.95));
        org.junit.jupiter.api.Assertions.assertEquals(List.of("Dinero en circulación: $2,000", "Premios al 100 %"),
                GazetteRules.index(200_000, 0, 1.0));
    }
}
