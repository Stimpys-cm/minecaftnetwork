package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

/** Registro del staff: se guarda y se busca por staff o por jugador. Sin MCN_TEST_DB_URL se salta. */
class StaffStoreTest {

    private static final String URL = System.getenv("MCN_TEST_DB_URL");
    private static final String USER = System.getenv().getOrDefault("MCN_TEST_DB_USER", "root");
    private static final String PASS = System.getenv().getOrDefault("MCN_TEST_DB_PASS", "");

    @Test
    void registroYBusqueda() throws Exception {
        assumeTrue(URL != null && !URL.isBlank(), "sin MCN_TEST_DB_URL");
        Flyway.configure().dataSource(URL, USER, PASS).locations("classpath:db/migration").table("botanic_flyway_history")
                .baselineOnMigrate(true).baselineVersion("0").load().migrate();
        try (Connection c = DriverManager.getConnection(URL, USER, PASS)) {
            String tag = Long.toString(System.nanoTime(), 36);
            String staff = ("S" + tag).substring(0, Math.min(16, tag.length() + 1));
            String target = ("T" + tag).substring(0, Math.min(16, tag.length() + 1));
            long now = System.currentTimeMillis();
            StaffStore.log(c, UUID.randomUUID(), staff, "ENTRAR", null, null, "", now);
            StaffStore.log(c, UUID.randomUUID(), staff, "CONGELAR", UUID.randomUUID(), target, "x".repeat(300), now + 1);
            List<StaffStore.Action> byStaff = StaffStore.recent(c, staff, 10);
            assertEquals(2, byStaff.size());
            assertEquals("CONGELAR", byStaff.get(0).action(), "lo más nuevo primero");
            assertEquals(200, byStaff.get(0).detail().length(), "el detalle se corta");
            assertNull(byStaff.get(1).target());
            List<StaffStore.Action> byTarget = StaffStore.recent(c, target, 10);
            assertEquals(1, byTarget.size());
            assertTrue(StaffStore.recent(c, null, 1).size() == 1);
        }
    }
}
