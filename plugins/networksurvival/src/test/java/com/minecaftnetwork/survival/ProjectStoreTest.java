package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

/** T5.1: la donación no pasa de lo que falta, los donantes se ordenan y la fase sube una sola vez. Sin MCN_TEST_DB_URL se salta. */
class ProjectStoreTest {

    private static final String URL = System.getenv("MCN_TEST_DB_URL");
    private static final String USER = System.getenv().getOrDefault("MCN_TEST_DB_USER", "root");
    private static final String PASS = System.getenv().getOrDefault("MCN_TEST_DB_PASS", "");

    @Test
    void donarYFases() throws Exception {
        assumeTrue(URL != null && !URL.isBlank(), "sin MCN_TEST_DB_URL");
        Flyway.configure().dataSource(URL, USER, PASS).locations("classpath:db/migration").table("botanic_flyway_history")
                .baselineOnMigrate(true).baselineVersion("0").load().migrate();
        try (Connection c = DriverManager.getConnection(URL, USER, PASS)) {
            String p = "t" + (System.nanoTime() % 1_000_000_000L);
            UUID a = UUID.randomUUID(), b = UUID.randomUUID();
            assertEquals(64, ProjectStore.donate(c, p, a, "item:OAK_LOG", 64, 100, 2, 1_000));
            assertEquals(36, ProjectStore.donate(c, p, b, "item:OAK_LOG", 64, 100, 2, 2_000), "solo lo que falta");
            assertEquals(0, ProjectStore.donate(c, p, b, "item:OAK_LOG", 64, 100, 2, 3_000));
            assertEquals(10, ProjectStore.donate(c, p, b, "dinero", 10, 1_000, 2, 4_000));
            ProjectStore.Snapshot s = ProjectStore.load(c, p, 10);
            assertEquals(100L, s.have().get("item:OAK_LOG"));
            assertEquals(List.of(a, b), s.top(), "a: 3,200 puntos; b: 1,800 + 50");
            assertTrue(ProjectStore.advance(c, p, 1, false, 5_000));
            assertFalse(ProjectStore.advance(c, p, 1, false, 5_000), "la misma fase no se anuncia dos veces");
            assertTrue(ProjectStore.advance(c, p, 3, true, 6_000));
            assertEquals(3, ProjectStore.load(c, p, 10).phase());
        }
    }
}
