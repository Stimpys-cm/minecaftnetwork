package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

/** T5.2: Encargo cumplido una sola vez, premio solo con el aporte mínimo y una sola vez, y ganador del mes. */
class GuildStoreTest {

    private static final String URL = System.getenv("MCN_TEST_DB_URL");
    private static final String USER = System.getenv().getOrDefault("MCN_TEST_DB_USER", "root");
    private static final String PASS = System.getenv().getOrDefault("MCN_TEST_DB_PASS", "");

    @Test
    void encargoYReparto() throws Exception {
        assumeTrue(URL != null && !URL.isBlank(), "sin MCN_TEST_DB_URL");
        Flyway.configure().dataSource(URL, USER, PASS).locations("classpath:db/migration").table("botanic_flyway_history")
                .baselineOnMigrate(true).baselineVersion("0").load().migrate();
        try (Connection c = DriverManager.getConnection(URL, USER, PASS)) {
            String week = "G" + (System.nanoTime() % 10_000_000);
            UUID a = UUID.randomUUID(), b = UUID.randomUUID();
            Map<String, Long> targets = Map.of("mineros", 100L);
            assertEquals(List.of(), GuildStore.add(c, week, Map.of("mineros", Map.of(a, 60L, b, 5L)), targets, 1_000));
            assertEquals(List.of("mineros"), GuildStore.add(c, week, Map.of("mineros", Map.of(a, 40L)), targets, 2_000));
            assertEquals(List.of(), GuildStore.add(c, week, Map.of("mineros", Map.of(b, 40L)), targets, 3_000), "ya estaba cumplido");
            assertEquals(145, GuildStore.week(c, week).get("mineros")[0]);
            assertEquals(100, GuildStore.mine(c, week, a));
            assertEquals(1, GuildStore.claim(c, a, 50));
            assertEquals(0, GuildStore.claim(c, a, 50), "una sola vez");
            assertEquals(0, GuildStore.claim(c, b, 50), "45 < 50");
            Map<String, GuildRules.Month> m = GuildStore.month(c, List.of(week));
            assertEquals(1, m.get("mineros").completed());
            assertEquals(a, GuildStore.topContributor(c, "mineros", List.of(week)));
            String month = "M" + (System.nanoTime() % 1_000_000);
            assertTrue(GuildStore.setMonth(c, month, "mineros", a));
            assertFalse(GuildStore.setMonth(c, month, "granjeros", b));
            assertFalse(GuildStore.choose(c, month, b, "FIEBRE_MINERA"), "solo el elector");
            assertTrue(GuildStore.choose(c, month, a, "FIEBRE_MINERA"));
            assertEquals("FIEBRE_MINERA", GuildStore.month(c, month)[2]);
        }
    }
}
