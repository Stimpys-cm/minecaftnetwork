package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

/** T6.1: la misma compra se entrega una sola vez aunque se revise dos veces; gasto del mes. Sin MCN_TEST_DB_URL se salta. */
class StoreStoreTest {

    private static final String URL = System.getenv("MCN_TEST_DB_URL");
    private static final String USER = System.getenv().getOrDefault("MCN_TEST_DB_USER", "root");
    private static final String PASS = System.getenv().getOrDefault("MCN_TEST_DB_PASS", "");

    @Test
    void entregaIdempotente() throws Exception {
        assumeTrue(URL != null && !URL.isBlank(), "sin MCN_TEST_DB_URL");
        Flyway.configure().dataSource(URL, USER, PASS).locations("classpath:db/migration").table("botanic_flyway_history")
                .baselineOnMigrate(true).baselineVersion("0").load().migrate();
        try (Connection c = DriverManager.getConnection(URL, USER, PASS)) {
            UUID p = UUID.randomUUID();
            long now = System.currentTimeMillis();
            String a = "stripe:cs_" + System.nanoTime();
            String b = "clip:" + System.nanoTime();
            StoreStore.create(c, a, p, "booster-xp", 4900, "MXN", now);
            StoreStore.create(c, b, p, "sombrero-girasol", 3900, "MXN", now);
            assertEquals(2, StoreStore.pending(c, now - 1000, 50).stream().filter(x -> x.player().equals(p)).count());
            assertTrue(StoreStore.markDelivered(c, a, now + 1));
            assertFalse(StoreStore.markDelivered(c, a, now + 2), "ya entregada: no se entrega dos veces");
            assertEquals(1, StoreStore.expire(c, b, 0));
            assertFalse(StoreStore.markDelivered(c, b, now + 3), "vencida: no se entrega");
            assertEquals(4900, StoreStore.spentSince(c, p, now - 1000));
            assertEquals(0, StoreStore.pending(c, now - 1000, 50).stream().filter(x -> x.player().equals(p)).count());
        }
    }
}
