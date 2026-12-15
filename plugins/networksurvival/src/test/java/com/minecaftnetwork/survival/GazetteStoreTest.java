package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

/** T5.7: las consultas de la Gaceta corren y la Gaceta guardada se lee igual. Sin MCN_TEST_DB_URL se salta. */
class GazetteStoreTest {

    private static final String URL = System.getenv("MCN_TEST_DB_URL");
    private static final String USER = System.getenv().getOrDefault("MCN_TEST_DB_USER", "root");
    private static final String PASS = System.getenv().getOrDefault("MCN_TEST_DB_PASS", "");

    @Test
    void gaceta() throws Exception {
        assumeTrue(URL != null && !URL.isBlank(), "sin MCN_TEST_DB_URL");
        Flyway.configure().dataSource(URL, USER, PASS).locations("classpath:db/migration").table("botanic_flyway_history")
                .baselineOnMigrate(true).baselineVersion("0").load().migrate();
        try (Connection c = DriverManager.getConnection(URL, USER, PASS)) {
            List<GazetteRules.Section> s = GazetteStore.collect(c, "1999-W01", 0, 1_000, id -> "x");
            assertEquals(6, s.size());
            assertEquals("Índice Botánico", s.get(5).title());
            assertTrue(s.get(0).lines().isEmpty(), "semana sin Pesadillas");
            String week = "Z" + (System.nanoTime() % 10_000_000);
            GazetteStore.save(c, week, List.of("portada", "página 2"), System.currentTimeMillis() + 10_000_000);
            assertEquals(List.of(week, "portada", "página 2"), GazetteStore.latest(c));
        }
    }
}
