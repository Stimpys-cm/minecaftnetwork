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
 * Escrow de los contratos P2P contra una MariaDB de verdad (T3.7). Corre si existe MCN_TEST_DB_URL; sin ella se salta
 * (salvo la prueba de la comisión, que no necesita base de datos).
 */
class ContractStoreTest {

    private static final String URL = System.getenv("MCN_TEST_DB_URL");
    private static final String USER = System.getenv().getOrDefault("MCN_TEST_DB_USER", "root");
    private static final String PASS = System.getenv().getOrDefault("MCN_TEST_DB_PASS", "");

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

    @Test
    void comision() {
        assertEquals(200, ContractStore.fee(10_000, 0.02));
        assertEquals(0, ContractStore.fee(10_000, 0));
        assertEquals(0, ContractStore.fee(-5, 0.02));
        assertEquals(10_000, ContractStore.fee(10_000, 5.0));
    }

    @Test
    void cumplirAlaVezTieneUnSoloGanador() throws Exception {
        assumeTrue(db(), "Sin MCN_TEST_DB_URL");
        long now = System.currentTimeMillis();
        UUID poster = UUID.randomUUID();
        long id;
        try (Connection c = connect()) {
            id = ContractStore.insert(c, poster, "OAK_LOG", 1280, 300_000, 6_000, now, now + 3_600_000);
        }
        int fillers = 12;
        ExecutorService pool = Executors.newFixedThreadPool(fillers);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        // el que publica también intenta cancelar a la vez
        Future<Boolean> cancel = pool.submit(() -> {
            try (Connection c = connect()) {
                go.await();
                return ContractStore.cancel(c, id, poster, System.currentTimeMillis());
            }
        });
        for (int i = 0; i < fillers; i++) {
            UUID f = UUID.randomUUID();
            results.add(pool.submit(() -> {
                try (Connection c = connect()) {
                    go.await();
                    return ContractStore.fill(c, id, f, System.currentTimeMillis());
                }
            }));
        }
        go.countDown();
        int wins = cancel.get(30, TimeUnit.SECONDS) ? 1 : 0;
        for (Future<Boolean> r : results) {
            if (r.get(30, TimeUnit.SECONDS)) {
                wins++;
            }
        }
        pool.shutdown();
        assertEquals(1, wins, "solo un cierre mueve la garantía");
        try (Connection c = connect()) {
            assertFalse(ContractStore.expire(c, id, now + 7_200_000), "ya cerrado: no vence");
            assertFalse(ContractStore.cancel(c, id, poster, now), "ya cerrado: no se cancela");
        }
    }

    @Test
    void quienPublicaNoPuedeCumplirloYVencerDevuelve() throws Exception {
        assumeTrue(db(), "Sin MCN_TEST_DB_URL");
        long now = System.currentTimeMillis();
        UUID poster = UUID.randomUUID();
        try (Connection c = connect()) {
            long id = ContractStore.insert(c, poster, "WHEAT", 64, 10_000, 200, now - 10_000, now - 1);
            assertFalse(ContractStore.fill(c, id, poster, now), "el que publica no cobra su propio contrato");
            assertFalse(ContractStore.fill(c, id, UUID.randomUUID(), now), "vencido: nadie lo cumple");
            assertTrue(ContractStore.expired(c, now).stream().anyMatch(k -> k.id() == id));
            assertTrue(ContractStore.expire(c, id, now));
            assertFalse(ContractStore.expire(c, id, now), "solo se devuelve una vez");
            long open = ContractStore.insert(c, poster, "WHEAT", 64, 10_000, 200, now, now + 60_000);
            assertEquals(1, ContractStore.openCount(c, poster));
            assertFalse(ContractStore.cancel(c, open, UUID.randomUUID(), now), "otro no puede cancelarlo");
            assertTrue(ContractStore.cancel(c, open, poster, now));
            try (PreparedStatement ps = c.prepareStatement("SELECT status FROM p2p_contracts WHERE id = ?")) {
                ps.setLong(1, open);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    assertEquals("CANCELLED", rs.getString(1));
                }
            }
        }
    }
}
