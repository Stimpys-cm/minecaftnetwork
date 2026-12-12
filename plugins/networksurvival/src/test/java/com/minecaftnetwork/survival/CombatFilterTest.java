package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class CombatFilterTest {

    private final CombatFilter f = new CombatFilter(List.of("home", "tpa", "back", "pay", "pagar", "/Warp"));

    @Test
    void blocksEscapeCommandsWithArgsAndCase() {
        assertTrue(f.blocked("/home"));
        assertTrue(f.blocked("/HOME casa"));
        assertTrue(f.blocked("/tpa Steve"));
        assertTrue(f.blocked("/back"));
        assertTrue(f.blocked("/pagar Steve 100"));
        assertTrue(f.blocked("/warp mina"), "la lista también acepta \"/warp\"");
    }

    @Test
    void blocksNamespacedForms() {
        assertTrue(f.blocked("/essentials:home"));
        assertTrue(f.blocked("/essentials:tpa Steve"));
        assertTrue(f.blocked("/networksurvival:pagar Steve 5"));
    }

    @Test
    void letsOtherCommandsThrough() {
        assertFalse(f.blocked("/homes"));
        assertFalse(f.blocked("/tpaccept"));
        assertFalse(f.blocked("/msg Steve home"));
        assertFalse(f.blocked("/dinero"));
        assertFalse(f.blocked(""));
    }

    @Test
    void rootParsing() {
        assertEquals("home", CombatFilter.root("//home"));
        assertEquals("tpa", CombatFilter.root("  /Essentials:TPA x"));
        assertEquals("", CombatFilter.root(null));
    }
}
