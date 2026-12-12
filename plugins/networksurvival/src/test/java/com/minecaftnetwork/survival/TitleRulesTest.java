package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class TitleRulesTest {

    @Test
    void largo() {
        assertTrue(TitleRules.fits("Campeón del Coliseo", 24));
        assertFalse(TitleRules.fits("Un título larguísimo que no cabe en el chat", 24));
        assertFalse(TitleRules.fits("  ", 24));
        assertFalse(TitleRules.fits(null, 24));
    }

    @Test
    void paginas() {
        assertEquals(1, TitleRules.pages(0, 5));
        assertEquals(1, TitleRules.pages(5, 5));
        assertEquals(2, TitleRules.pages(6, 5));
        assertEquals(1, TitleRules.page(6, 1, 5));
        assertEquals(0, TitleRules.page(6, 2, 5), "se pasa: vuelve a la primera");
        assertEquals(0, TitleRules.page(6, -1, 5));
    }
}
