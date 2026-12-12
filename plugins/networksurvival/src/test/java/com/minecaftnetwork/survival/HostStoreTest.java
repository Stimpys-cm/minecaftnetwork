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

/** Kit de Anfitrión: el premio en garantía solo se cierra una vez. Sin MCN_TEST_DB_URL se salta. */
class HostStoreTest {

    private static final String URL = System.getenv("MCN_TEST_DB_URL");
    private static final String USER = System.getenv().getOrDefault("MCN_TEST_DB_USER", "root");
    private static final String PASS = System.getenv().getOrDefault("MCN_TEST_DB_PASS", "");

    @Test
    void unaSolaVez() throws Exception {
        assumeTrue(URL != null && !URL.isBlank(), "sin MCN_TEST_DB_URL");
        Flyway.configure().dataSource(URL, USER, PASS).locations("classpath:db/migration").table("botanic_flyway_history")
                .baselineOnMigrate(true).baselineVersion("0").load().migrate();
        try (Connection c = DriverManager.getConnection(URL, USER, PASS)) {
            UUID host = UUID.randomUUID();
            UUID winner = UUID.randomUUID();
            long now = System.currentTimeMillis();
            assertEquals(0, HostStore.lastHosted(c, host));
            long id = HostStore.open(c, host, "Carrera", 50_000, "world", 10, 64, 10, 20, now, now + 600_000);
            assertTrue(HostStore.openEvents(c).stream().anyMatch(e -> e.id() == id && e.prize() == 50_000));
            assertTrue(HostStore.close(c, id, "PREMIADO", winner, now));
            assertFalse(HostStore.close(c, id, "CANCELADO", null, now), "ya cerrado: no se devuelve además de premiar");
            assertFalse(HostStore.openEvents(c).stream().anyMatch(e -> e.id() == id));
            assertTrue(HostStore.lastHosted(c, host) > 0);
        }
    }
}
