package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class FoundationRulesTest {

    private static final String TOKEN = UUID.randomUUID().toString();

    @Test
    void lodestoneRenombradaSeRechaza() {
        // una lodestone con el nombre "Piedra de Fundación" puesto en el yunque no tiene token en el PDC
        assertEquals(FoundationRules.Problem.NOT_A_STONE, FoundationRules.stone(null, "LODESTONE", "LODESTONE", null));
        assertEquals(FoundationRules.Problem.NOT_A_STONE, FoundationRules.stone("", "LODESTONE", "LODESTONE", null));
        assertEquals(FoundationRules.Problem.NOT_A_STONE, FoundationRules.stone("Piedra de Fundación", "LODESTONE", "LODESTONE", "ISSUED"));
        // token bien formado pero que no existe en la base de datos (copiado o inventado)
        assertEquals(FoundationRules.Problem.NOT_A_STONE, FoundationRules.stone(TOKEN, "LODESTONE", "LODESTONE", null));
    }

    @Test
    void piedraVerdadera() {
        assertEquals(FoundationRules.Problem.OK, FoundationRules.stone(TOKEN, "LODESTONE", "LODESTONE", "ISSUED"));
        assertEquals(FoundationRules.Problem.TOKEN_USED, FoundationRules.stone(TOKEN, "LODESTONE", "LODESTONE", "PLACED"));
        assertEquals(FoundationRules.Problem.TOKEN_USED, FoundationRules.stone(TOKEN, "LODESTONE", "LODESTONE", "VOID"));
        assertEquals(FoundationRules.Problem.WRONG_MATERIAL, FoundationRules.stone(TOKEN, "STONE", "LODESTONE", "ISSUED"));
        assertNull(FoundationRules.token("1234"));
        assertEquals(UUID.fromString(TOKEN), FoundationRules.token(TOKEN));
    }

    @Test
    void requisitosDelClan() {
        long h10 = 10 * 3_600_000L;
        List<Long> ok = List.of(h10, h10 + 1, 20 * 3_600_000L);
        assertEquals(FoundationRules.Problem.OK, FoundationRules.clan(3, 3, ok, h10, 3, 3, 3));
        assertEquals(FoundationRules.Problem.FEW_MEMBERS, FoundationRules.clan(2, 3, ok, h10, 3, 3, 3));
        assertEquals(FoundationRules.Problem.FEW_HOURS, FoundationRules.clan(3, 3, List.of(h10, h10, h10 - 1), h10, 3, 3, 3));
        assertEquals(FoundationRules.Problem.SAME_PEOPLE, FoundationRules.clan(3, 3, ok, h10, 2, 3, 3));
        assertEquals(FoundationRules.Problem.FEW_ONLINE, FoundationRules.clan(3, 3, ok, h10, 3, 2, 3));
    }

    @Test
    void lugarYContrato() {
        assertEquals(FoundationRules.Problem.WRONG_WORLD, FoundationRules.place("world_nether", "world", 1000, 0, 0, 0, 400, false));
        assertEquals(FoundationRules.Problem.NEAR_SPAWN, FoundationRules.place("world", "world", 399, 0, 0, 0, 400, false));
        assertEquals(FoundationRules.Problem.OK, FoundationRules.place("world", "world", 400, 0, 0, 0, 400, false));
        assertEquals(FoundationRules.Problem.NEAR_CITY, FoundationRules.place("world", "world", 1000, 1000, 0, 0, 400, true));
        assertTrue(FoundationRules.covered(10_000_000, 10_000_000, 3, 3, 16, 16, 16, 16));
        assertFalse(FoundationRules.covered(9_999_999, 10_000_000, 3, 3, 16, 16, 16, 16));
        assertFalse(FoundationRules.covered(10_000_000, 10_000_000, 2, 3, 16, 16, 16, 16));
    }
}
