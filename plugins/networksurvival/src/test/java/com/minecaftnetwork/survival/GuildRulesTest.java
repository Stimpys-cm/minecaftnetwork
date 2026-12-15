package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

class GuildRulesTest {

    @Test
    void conteo() {
        assertEquals("mineros", GuildRules.guildOf("minero"));
        assertEquals("aventureros", GuildRules.guildOf("explorador"));
        assertNull(GuildRules.guildOf("artesano"));
        assertNull(GuildRules.guildOf(""));
        assertTrue(GuildRules.counts("mineros", "mineria"));
        assertFalse(GuildRules.counts("mineros", "tala"), "solo la habilidad del gremio");
        assertTrue(GuildRules.counts("aventureros", "excavacion"));
        assertFalse(GuildRules.counts(null, "mineria"));
    }

    @Test
    void reparto() {
        assertTrue(GuildRules.rewarded(true, 50, 50));
        assertFalse(GuildRules.rewarded(true, 49, 50), "aportó menos del mínimo");
        assertFalse(GuildRules.rewarded(false, 5000, 50), "el Encargo no se cumplió");
        assertFalse(GuildRules.rewarded(true, 0, 0), "sin aporte no hay premio");
        assertEquals("granjeros", GuildRules.best(Map.of(
                "mineros", new GuildRules.Month(2, 3.1),
                "granjeros", new GuildRules.Month(3, 3.0),
                "pescadores", new GuildRules.Month(3, 2.9))));
        assertEquals("mineros", GuildRules.best(Map.of("mineros", new GuildRules.Month(0, 0.4))));
        assertNull(GuildRules.best(Map.of("mineros", new GuildRules.Month(0, 0))));
    }
}
