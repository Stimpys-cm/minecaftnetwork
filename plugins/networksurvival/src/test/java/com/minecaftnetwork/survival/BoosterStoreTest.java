package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

/** T6.2/T6.3: la cola en la base de datos, gracias una vez y Puntos de Gratitud. Sin MCN_TEST_DB_URL se salta. */
class BoosterStoreTest {

    private static final String URL = System.getenv("MCN_TEST_DB_URL");
    private static final String USER = System.getenv().getOrDefault("MCN_TEST_DB_USER", "root");
    private static final String PASS = System.getenv().getOrDefault("MCN_TEST_DB_PASS", "");

    @Test
    void colaYGracias() throws Exception {
        assumeTrue(URL != null && !URL.isBlank(), "sin MCN_TEST_DB_URL");
        Flyway.configure().dataSource(URL, USER, PASS).locations("classpath:db/migration").table("botanic_flyway_history")
                .baselineOnMigrate(true).baselineVersion("0").load().migrate();
        try (Connection c = DriverManager.getConnection(URL, USER, PASS)) {
            try (Statement s = c.createStatement()) {
                s.executeUpdate("DELETE FROM booster_thanks");
                s.executeUpdate("DELETE FROM boosters_queue");
            }
            long now = System.currentTimeMillis();
            long day = now - 3_600_000L;
            UUID buyer = UUID.randomUUID(), fan = UUID.randomUUID();
            long a = BoosterStore.enqueue(c, "XP_HABILIDADES", buyer, 60, now - 2000);
            long b = BoosterStore.enqueue(c, "XP_HABILIDADES", buyer, 60, now - 1000);
            List<BoosterStore.Booster> started = BoosterStore.startDue(c, now, day, 1, 360);
            assertEquals(1, started.size(), "solo uno a la vez");
            assertEquals(a, started.get(0).row().id());
            assertEquals(0, BoosterStore.startDue(c, now + 1000, day, 1, 360).size(), "el segundo espera");
            assertEquals(b, BoosterStore.startDue(c, now + 61 * 60_000L, day, 1, 360).get(0).row().id(), "empieza al terminar el primero");

            assertNull(BoosterStore.thank(c, a, buyer, now + 1000, 1), "no a uno mismo");
            assertEquals(buyer, BoosterStore.thank(c, a, fan, now + 1000, 1));
            assertNull(BoosterStore.thank(c, a, fan, now + 2000, 1), "una vez por booster");
            assertEquals(1, BoosterStore.points(c, buyer));
            assertFalse(BoosterStore.spend(c, buyer, 2), "no alcanza");
            assertTrue(BoosterStore.spend(c, buyer, 1));
            assertEquals(0, BoosterStore.points(c, buyer));
        }
    }
}
