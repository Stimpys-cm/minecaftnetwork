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

/** T4.4: requisito de Normal, tope semanal de premios y ranking. Sin MCN_TEST_DB_URL se salta. */
class NightmareStoreTest {

    private static final String URL = System.getenv("MCN_TEST_DB_URL");
    private static final String USER = System.getenv().getOrDefault("MCN_TEST_DB_USER", "root");
    private static final String PASS = System.getenv().getOrDefault("MCN_TEST_DB_PASS", "");

    private static Connection open() throws Exception {
        assumeTrue(URL != null && !URL.isBlank(), "sin MCN_TEST_DB_URL");
        Flyway.configure().dataSource(URL, USER, PASS).locations("classpath:db/migration").table("botanic_flyway_history")
                .baselineOnMigrate(true).baselineVersion("0").load().migrate();
        return DriverManager.getConnection(URL, USER, PASS);
    }

    @Test
    void topeSemanal() throws Exception {
        try (Connection c = open()) {
            UUID p = UUID.randomUUID();
            for (int i = 0; i < 3; i++) {
                assertTrue(NightmareStore.claimReward(c, p, "2026-W01", 3));
            }
            assertFalse(NightmareStore.claimReward(c, p, "2026-W01", 3), "llegó al tope");
            assertTrue(NightmareStore.claimReward(c, p, "2026-W02", 3), "semana nueva");
        }
    }

    @Test
    void requisitoYRanking() throws Exception {
        try (Connection c = open()) {
            UUID a = UUID.randomUUID(), b = UUID.randomUUID();
            String week = "T" + (System.nanoTime() % 10_000_000);
            assertFalse(NightmareStore.clearedNormal(c, a, "CUEVA_RAICES"));
            NightmareStore.record(c, "CUEVA_RAICES", 0, week, 1_000, 61_000, true, Map.of(a, 0, b, 1), Map.of());
            assertTrue(NightmareStore.clearedNormal(c, a, "CUEVA_RAICES"));
            assertFalse(NightmareStore.clearedNormal(c, b, "CUEVA_RAICES"), "quien murió no cuenta");
            assertFalse(NightmareStore.clearedNormal(c, a, "PANTANO_SOMBRIO"));
            NightmareStore.record(c, "CUEVA_RAICES", 2, week, 1_000, 301_000, true, Map.of(a, 0), Map.of());
            NightmareStore.record(c, "CUEVA_RAICES", 3, week, 1_000, 401_000, false, Map.of(b, 1), Map.of(b, 500_000L));
            List<NightmareRules.Clear> top = NightmareRules.rank(NightmareStore.clears(c, week), 10);
            assertEquals(1, top.size(), "solo victorias de Pesadilla sin morir");
            assertEquals(a, top.get(0).player());
            assertEquals(300_000, top.get(0).millis());
            UUID t = UUID.randomUUID();
            assertTrue(NightmareStore.giveTitle(c, t, "pesadilla:cazador_pesadillas", 1_000));
            assertFalse(NightmareStore.giveTitle(c, t, "pesadilla:cazador_pesadillas", 2_000));
        }
    }
}
