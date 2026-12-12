package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

/** T6.2: dar una vez y un solo equipado por grupo. Sin MCN_TEST_DB_URL se salta. */
class CosmeticStoreTest {

    private static final String URL = System.getenv("MCN_TEST_DB_URL");
    private static final String USER = System.getenv().getOrDefault("MCN_TEST_DB_USER", "root");
    private static final String PASS = System.getenv().getOrDefault("MCN_TEST_DB_PASS", "");

    @Test
    void cosmeticos() throws Exception {
        assumeTrue(URL != null && !URL.isBlank(), "sin MCN_TEST_DB_URL");
        Flyway.configure().dataSource(URL, USER, PASS).locations("classpath:db/migration").table("botanic_flyway_history")
                .baselineOnMigrate(true).baselineVersion("0").load().migrate();
        try (Connection c = DriverManager.getConnection(URL, USER, PASS)) {
            UUID p = UUID.randomUUID();
            long now = System.currentTimeMillis();
            assertTrue(CosmeticStore.grant(c, p, "hat.girasol", "TIENDA", now));
            assertFalse(CosmeticStore.grant(c, p, "hat.girasol", "JUEGO", now + 1), "una vez");
            assertTrue(CosmeticStore.grant(c, p, "hat.farol", "JUEGO", now + 2));
            List<String> hats = List.of("hat.girasol", "hat.farol");
            assertTrue(CosmeticStore.equip(c, p, "hat.girasol", hats));
            assertTrue(CosmeticStore.equip(c, p, "hat.farol", hats));
            assertEquals(Map.of("hat.girasol", false, "hat.farol", true), CosmeticStore.owned(c, p));
            assertFalse(CosmeticStore.equip(c, p, "hat.corona", hats), "no lo tiene");
            assertTrue(CosmeticStore.equip(c, p, null, hats));
            assertEquals(Map.of("hat.girasol", false, "hat.farol", false), CosmeticStore.owned(c, p));
        }
    }
}
