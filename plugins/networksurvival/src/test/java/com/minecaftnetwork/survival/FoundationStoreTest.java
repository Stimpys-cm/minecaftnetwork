package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Contrato de fundación y token de un solo uso contra MariaDB (T3.2). Sin MCN_TEST_DB_URL se salta. */
class FoundationStoreTest {

    private static final String URL = System.getenv("MCN_TEST_DB_URL");
    private static final String USER = System.getenv().getOrDefault("MCN_TEST_DB_USER", "root");
    private static final String PASS = System.getenv().getOrDefault("MCN_TEST_DB_PASS", "");
    private static final FoundationStore.Cost COST = new FoundationStore.Cost(10_000_000, 3, 16, 16);

    private static boolean db() {
        return URL != null && !URL.isBlank();
    }

    @BeforeAll
    static void migrate() {
        if (db()) {
            Flyway.configure().dataSource(URL, USER, PASS).locations("classpath:db/migration").table("botanic_flyway_history")
                    .baselineOnMigrate(true).baselineVersion("0").load().migrate();
        }
    }

    private static Connection connect() throws SQLException {
        return DriverManager.getConnection(URL, USER, PASS);
    }

    private static int clanId() {
        return 1_000_000 + ThreadLocalRandom.current().nextInt(1_000_000_000);
    }

    @Test
    void elContratoSoloCompraSiAlcanza() throws Exception {
        assumeTrue(db(), "sin MCN_TEST_DB_URL");
        int clan = clanId();
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        long now = System.currentTimeMillis();
        try (Connection c = connect()) {
            FoundationStore.contribute(c, clan, a, 6_000_000, 3, 16, 0, now);
            FoundationStore.contribute(c, clan, b, 3_000_000, 0, 0, 16, now + 1000);
            assertNull(FoundationStore.buy(c, clan, UUID.randomUUID(), a, COST, now), "falta $10,000");
            FoundationStore.contribute(c, clan, b, 1_000_000, 0, 0, 0, now + 2000);
            FoundationStore.Totals t = FoundationStore.sum(FoundationStore.rows(c, clan, false));
            assertEquals(10_000_000, t.money());
            assertEquals(2, t.people());
            assertEquals(now / 1000, t.openedAt() / 1000);
            UUID token = UUID.randomUUID();
            List<FoundationStore.Contribution> used = FoundationStore.buy(c, clan, token, a, COST, now);
            assertNotNull(used);
            assertEquals(2, used.size());
            assertTrue(FoundationStore.rows(c, clan, false).isEmpty());
            assertEquals("ISSUED", FoundationStore.status(c, token));
            assertEquals(token, FoundationStore.issued(c, clan));
        }
    }

    @Test
    void vencidoSeDevuelveEntero() throws Exception {
        assumeTrue(db(), "sin MCN_TEST_DB_URL");
        int clan = clanId();
        long old = System.currentTimeMillis() - 8L * 86_400_000L;
        try (Connection c = connect()) {
            FoundationStore.contribute(c, clan, UUID.randomUUID(), 500_00, 1, 2, 3, old);
            assertTrue(FoundationStore.expired(c, System.currentTimeMillis() - 7L * 86_400_000L).contains(clan));
            List<FoundationStore.Contribution> back = FoundationStore.takeAll(c, clan);
            assertEquals(1, back.size());
            assertEquals(500_00, back.get(0).money());
            assertTrue(FoundationStore.rows(c, clan, false).isEmpty());
        }
    }

    @Test
    void elTokenSoloFundaUnaVezAunqueSeaALaVez() throws Exception {
        assumeTrue(db(), "sin MCN_TEST_DB_URL");
        int clan = clanId();
        UUID token = UUID.randomUUID();
        UUID mayor = UUID.randomUUID();
        try (Connection c = connect()) {
            FoundationStore.contribute(c, clan, mayor, COST.money(), 3, 16, 16, System.currentTimeMillis());
            assertNotNull(FoundationStore.buy(c, clan, token, mayor, COST, System.currentTimeMillis()));
        }
        int n = 8;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> fs = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            int k = i;
            fs.add(pool.submit(() -> {
                go.await();
                try (Connection c = connect()) {
                    c.setAutoCommit(false);
                    try {
                        // cada intento con otro nombre: solo el token decide
                        int r = FoundationStore.found(c, token, "T" + clan % 100000 + "x" + k, clan, k == 0 ? mayor : UUID.randomUUID(),
                                List.of(), "world", 1000 + k, 70, 1000, System.currentTimeMillis());
                        c.commit();
                        return r;
                    } catch (SQLException e) {
                        c.rollback();
                        return FoundationStore.TOKEN_USED;
                    }
                }
            }));
        }
        go.countDown();
        int wins = 0;
        for (Future<Integer> f : fs) {
            if (f.get() > 0) {
                wins++;
            }
        }
        pool.shutdown();
        assertEquals(1, wins);
        try (Connection c = connect()) {
            assertEquals("PLACED", FoundationStore.status(c, token));
            try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM cities WHERE clan_id = ?")) {
                ps.setInt(1, clan);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    assertEquals(1, rs.getInt(1));
                }
            }
            // la misma piedra otra vez: rechazada
            c.setAutoCommit(false);
            assertEquals(FoundationStore.TOKEN_USED, FoundationStore.found(c, token, "Otra" + clan % 100000, clanId(), UUID.randomUUID(),
                    List.of(), "world", 5000, 70, 5000, System.currentTimeMillis()));
            c.rollback();
        }
    }
}
