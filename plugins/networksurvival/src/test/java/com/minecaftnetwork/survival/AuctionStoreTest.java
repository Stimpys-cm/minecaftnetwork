package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Subastas y buzón contra una MariaDB de verdad (T1.6). Corre si existe MCN_TEST_DB_URL (el CI levanta una MariaDB);
 * sin ella se salta. Aplica las migraciones del plugin antes de empezar.
 */
class AuctionStoreTest {

    private static final String URL = System.getenv("MCN_TEST_DB_URL");
    private static final String USER = System.getenv().getOrDefault("MCN_TEST_DB_USER", "root");
    private static final String PASS = System.getenv().getOrDefault("MCN_TEST_DB_PASS", "");

    @BeforeAll
    static void migrate() {
        assumeTrue(URL != null && !URL.isBlank(), "Sin MCN_TEST_DB_URL: se salta la prueba con MariaDB");
        Flyway.configure().dataSource(URL, USER, PASS).locations("classpath:db/migration").table("botanic_flyway_history")
                .baselineOnMigrate(true).baselineVersion("0").load().migrate();
    }

    private static Connection connect() throws SQLException {
        return DriverManager.getConnection(URL, USER, PASS);
    }

    @Test
    void concurrentBuyHasExactlyOneWinner() throws Exception {
        long now = System.currentTimeMillis();
        long id;
        try (Connection c = connect()) {
            id = AuctionStore.insert(c, UUID.randomUUID(), new byte[] {1, 2, 3}, 50_000, now, now + 3_600_000);
        }
        int buyers = 16;
        ExecutorService pool = Executors.newFixedThreadPool(buyers);
        CountDownLatch go = new CountDownLatch(1);
        List<UUID> ids = new ArrayList<>();
        List<Future<Boolean>> results = new ArrayList<>();
        for (int i = 0; i < buyers; i++) {
            UUID buyer = UUID.randomUUID();
            ids.add(buyer);
            results.add(pool.submit(() -> {
                try (Connection c = connect()) {
                    go.await();
                    return AuctionStore.buy(c, id, buyer, System.currentTimeMillis());
                }
            }));
        }
        go.countDown();
        int winners = 0;
        UUID winner = null;
        for (int i = 0; i < buyers; i++) {
            if (results.get(i).get(30, TimeUnit.SECONDS)) {
                winners++;
                winner = ids.get(i);
            }
        }
        pool.shutdown();
        assertEquals(1, winners);
        try (Connection c = connect(); PreparedStatement ps = c.prepareStatement("SELECT status, buyer FROM auctions WHERE id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals("SOLD", rs.getString(1));
                assertEquals(winner, EconomyStore.uuid(rs.getBytes(2)));
            }
        }
    }

    @Test
    void cannotBuyExpiredOrCancelled() throws Exception {
        long now = System.currentTimeMillis();
        UUID seller = UUID.randomUUID();
        try (Connection c = connect()) {
            long old = AuctionStore.insert(c, seller, new byte[] {9}, 100, now - 7_200_000, now - 1);
            assertFalse(AuctionStore.buy(c, old, UUID.randomUUID(), now));
            long other = AuctionStore.insert(c, seller, new byte[] {8}, 100, now, now + 60_000);
            assertFalse(AuctionStore.cancel(c, other, UUID.randomUUID(), now), "solo el vendedor la quita");
            assertTrue(AuctionStore.cancel(c, other, seller, now));
            assertFalse(AuctionStore.buy(c, other, UUID.randomUUID(), now));
        }
    }

    @Test
    void expireSendsItemToMailboxOnceAndClaimIsSingle() throws Exception {
        long now = System.currentTimeMillis();
        UUID seller = UUID.randomUUID();
        try (Connection c = connect()) {
            long id = AuctionStore.insert(c, seller, new byte[] {7, 7}, 100, now - 7_200_000, now - 1);
            assertTrue(AuctionStore.expire(c, id, now));
            assertFalse(AuctionStore.expire(c, id, now), "no se caduca dos veces");
            List<AuctionStore.Mail> mail = AuctionStore.unclaimed(c, seller);
            assertEquals(1, mail.size());
            assertEquals("ITEM", mail.get(0).kind());
            assertEquals(2, mail.get(0).payload().length);
            long mailId = mail.get(0).id();
            assertFalse(AuctionStore.claim(c, mailId, UUID.randomUUID(), now), "otro jugador no lo recoge");
            assertTrue(AuctionStore.claim(c, mailId, seller, now));
            assertFalse(AuctionStore.claim(c, mailId, seller, now), "dos clics no duplican");
            assertTrue(AuctionStore.unclaimed(c, seller).isEmpty());
        }
    }
}
