package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

/** T4.6: los KOTH capturados cuentan para el prestigio de la ciudad en su semana. Sin MCN_TEST_DB_URL se salta. */
class KothStoreTest {

    private static final String URL = System.getenv("MCN_TEST_DB_URL");
    private static final String USER = System.getenv().getOrDefault("MCN_TEST_DB_USER", "root");
    private static final String PASS = System.getenv().getOrDefault("MCN_TEST_DB_PASS", "");

    @Test
    void capturasPorSemana() throws Exception {
        assumeTrue(URL != null && !URL.isBlank(), "sin MCN_TEST_DB_URL");
        Flyway.configure().dataSource(URL, USER, PASS).locations("classpath:db/migration").table("botanic_flyway_history")
                .baselineOnMigrate(true).baselineVersion("0").load().migrate();
        try (Connection c = DriverManager.getConnection(URL, USER, PASS)) {
            int city = 900_000 + (int) (System.nanoTime() % 99_999);
            long week = 20_000;
            KothStore.record(c, 1_000, 2_000, UUID.randomUUID(), 5, city, week);
            KothStore.record(c, 3_000, 4_000, UUID.randomUUID(), null, city, week);
            KothStore.record(c, 5_000, 6_000, UUID.randomUUID(), null, city, week + 7);
            KothStore.record(c, 7_000, 8_000, null, null, null, week);
            assertEquals(2, KothStore.captures(c, city, week));
            assertEquals(1, KothStore.captures(c, city, week + 7));
            assertEquals(0, KothStore.captures(c, city + 1, week));
        }
    }
}
