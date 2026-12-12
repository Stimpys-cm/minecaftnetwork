package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Set;
import org.junit.jupiter.api.Test;

class ModelSelectTest {

    @Test
    void eligePorConfigSiEstaDisponible() {
        assertEquals("bettermodel", ModelSelect.choose("bettermodel", Set.of("bettermodel")));
        assertEquals("bettermodel", ModelSelect.choose("  BetterModel ", Set.of("bettermodel")));
        assertEquals("modelengine", ModelSelect.choose("modelengine", Set.of("modelengine", "bettermodel")));
    }

    @Test
    void sinPluginCaeAVanilla() {
        assertEquals("vanilla", ModelSelect.choose("bettermodel", Set.of()));
        assertEquals("vanilla", ModelSelect.choose("modelengine", Set.of("bettermodel")));   // no salta a otro
        assertEquals("vanilla", ModelSelect.choose("vanilla", Set.of("bettermodel")));
    }

    @Test
    void valorRaroUsaElDePorDefecto() {
        assertEquals("bettermodel", ModelSelect.choose(null, Set.of("bettermodel")));
        assertEquals("bettermodel", ModelSelect.choose("blockbench", Set.of("bettermodel")));
        assertEquals("vanilla", ModelSelect.choose("blockbench", Set.of()));
    }
}
