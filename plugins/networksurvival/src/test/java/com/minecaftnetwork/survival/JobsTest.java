package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

/** Un trabajo periódico corre una sola vez por periodo (T3.4). Sin MCN_TEST_DB_URL se salta. */
class JobsTest {

    private static final String URL = System.getenv("MCN_TEST_DB_URL");
    private static final String USER = System.getenv().getOrDefault("MCN_TEST_DB_USER", "root");
    private static final String PASS = System.getenv().getOrDefault("MCN_TEST_DB_PASS", "");

    @Test
    void unaVezPorPeriodo() throws Exception {
        assumeTrue(URL != null && !URL.isBlank(), "sin MCN_TEST_DB_URL");
        Flyway.configure().dataSource(URL, USER, PASS).locations("classpath:db/migration").table("botanic_flyway_history")
                .baselineOnMigrate(true).baselineVersion("0").load().migrate();
        String name = "t-" + UUID.randomUUID().toString().substring(0, 20);
        try (Connection c = DriverManager.getConnection(URL, USER, PASS)) {
            assertTrue(Jobs.claim(c, name, 100));
            assertFalse(Jobs.claim(c, name, 100), "mismo día: ya corrió");
            assertFalse(Jobs.claim(c, name, 99), "un día viejo no vuelve a correr");
            assertTrue(Jobs.claim(c, name, 101));
        }
    }
}
