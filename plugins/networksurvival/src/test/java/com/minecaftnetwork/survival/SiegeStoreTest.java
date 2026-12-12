package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

/** T5.5: declarar cobra y no repite la misma guerra; empezar y terminar una sola vez; premio vigente. */
class SiegeStoreTest {

    private static final String URL = System.getenv("MCN_TEST_DB_URL");
    private static final String USER = System.getenv().getOrDefault("MCN_TEST_DB_USER", "root");
    private static final String PASS = System.getenv().getOrDefault("MCN_TEST_DB_PASS", "");

    private static int nation(Connection c, String name, long treasury) throws Exception {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO nations (name, capital_city, treasury, created_at) VALUES (?, 1, ?, ?)",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, name);
            ps.setLong(2, treasury);
            ps.setTimestamp(3, new Timestamp(1_000));
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    @Test
    void guerra() throws Exception {
        assumeTrue(URL != null && !URL.isBlank(), "sin MCN_TEST_DB_URL");
        Flyway.configure().dataSource(URL, USER, PASS).locations("classpath:db/migration").table("botanic_flyway_history")
                .baselineOnMigrate(true).baselineVersion("0").load().migrate();
        try (Connection c = DriverManager.getConnection(URL, USER, PASS)) {
            int tag = (int) (System.nanoTime() % 1_000_000);
            int a = nation(c, "A" + tag, 6_000_000);
            int b = nation(c, "B" + tag, 0);
            assertEquals(SiegeStore.NO_MONEY, SiegeStore.declare(c, b, a, 5_000_000, 1_000, 200_000_000));
            long war = SiegeStore.declare(c, a, b, 5_000_000, 1_000, 200_000_000);
            assertTrue(war > 0);
            assertEquals(SiegeStore.PENDING, SiegeStore.declare(c, b, a, 0, 1_000, 200_000_000), "ya hay una entre las dos");
            assertTrue(SiegeStore.open(c).stream().anyMatch(w -> w.id() == war));
            assertTrue(SiegeStore.begin(c, war));
            assertFalse(SiegeStore.begin(c, war));
            assertTrue(SiegeStore.finish(c, war, b, 900_000_000_000L));
            assertFalse(SiegeStore.finish(c, war, a, 900_000_000_000L), "una sola vez");
            assertEquals(900_000_000_000L, SiegeStore.bonuses(c, 2_000).get(b));
            assertFalse(SiegeStore.bonuses(c, 2_000).containsKey(a));
        }
    }
}
