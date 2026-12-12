package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

/** T7.3: ELO en la base de datos por temporada y liga. Sin MCN_TEST_DB_URL se salta. */
class RatingStoreTest {

    private static final String URL = System.getenv("MCN_TEST_DB_URL");
    private static final String USER = System.getenv().getOrDefault("MCN_TEST_DB_USER", "root");
    private static final String PASS = System.getenv().getOrDefault("MCN_TEST_DB_PASS", "");

    @Test
    void ranking() throws Exception {
        assumeTrue(URL != null && !URL.isBlank(), "sin MCN_TEST_DB_URL");
        Flyway.configure().dataSource(URL, USER, PASS).locations("classpath:db/migration").table("botanic_flyway_history")
                .baselineOnMigrate(true).baselineVersion("0").load().migrate();
        try (Connection c = DriverManager.getConnection(URL, USER, PASS)) {
            String season = "T" + System.nanoTime();
            UUID a = UUID.randomUUID(), b = UUID.randomUUID();
            assertArrayEquals(new int[] {1000, 1016, 1000, 984}, RatingStore.record(c, season, "MIXTA", a, b, 1000, 32, 100));
            RatingStore.record(c, season, "MIXTA", a, b, 1000, 32, 100);
            assertEquals(1000, RatingStore.get(c, season, "BEDROCK", a, 1000), "otra liga empieza de cero");
            List<RatingStore.Rating> top = RatingStore.top(c, season, "MIXTA", 10);
            assertEquals(a, top.get(0).player());
            assertEquals(2, top.get(0).wins());
            assertEquals(2, top.get(1).losses());
        }
    }
}
