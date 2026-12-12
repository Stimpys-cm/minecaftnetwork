package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

/** T5.6: XP por nivel, premios reclamados una vez y temporada nueva desde cero. Sin MCN_TEST_DB_URL se salta. */
class PassStoreTest {

    private static final String URL = System.getenv("MCN_TEST_DB_URL");
    private static final String USER = System.getenv().getOrDefault("MCN_TEST_DB_USER", "root");
    private static final String PASS = System.getenv().getOrDefault("MCN_TEST_DB_PASS", "");

    @Test
    void pase() throws Exception {
        assumeTrue(URL != null && !URL.isBlank(), "sin MCN_TEST_DB_URL");
        Flyway.configure().dataSource(URL, USER, PASS).locations("classpath:db/migration").table("botanic_flyway_history")
                .baselineOnMigrate(true).baselineVersion("0").load().migrate();
        try (Connection c = DriverManager.getConnection(URL, USER, PASS)) {
            String name = "T" + (System.nanoTime() % 1_000_000_000L);
            int s1 = PassStore.season(c, name, LocalDate.of(2026, 12, 1), LocalDate.of(2027, 3, 1));
            assertEquals(s1, PassStore.season(c, name, LocalDate.of(2026, 12, 1), LocalDate.of(2027, 3, 1)), "misma temporada");
            UUID a = UUID.randomUUID(), b = UUID.randomUUID();
            PassStore.addXp(c, s1, Map.of(a, 1500L, b, 400L), 1000, 60);
            PassStore.addXp(c, s1, Map.of(a, 600L), 1000, 60);
            assertEquals(2100, PassStore.get(c, s1, a)[0]);
            assertEquals(List.of(1, 2), PassStore.claim(c, s1, a, 1000, 60));
            assertEquals(List.of(), PassStore.claim(c, s1, a, 1000, 60), "una sola vez");
            PassStore.addXp(c, s1, Map.of(a, 1000L), 1000, 60);
            assertEquals(List.of(3), PassStore.claim(c, s1, a, 1000, 60));
            assertEquals(List.of(a, b), PassStore.top(c, s1, 3));
            int s2 = PassStore.season(c, name + "b", LocalDate.of(2027, 3, 1), LocalDate.of(2027, 6, 1));
            assertEquals(0, PassStore.get(c, s2, a)[0], "temporada nueva desde cero");
        }
    }
}
