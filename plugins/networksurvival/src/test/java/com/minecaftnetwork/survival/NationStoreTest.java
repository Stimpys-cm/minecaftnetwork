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
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

/** T5.4: fundar, unirse, tributo (la capital no paga, mitad destruida) y Maravilla terminada una sola vez. */
class NationStoreTest {

    private static final String URL = System.getenv("MCN_TEST_DB_URL");
    private static final String USER = System.getenv().getOrDefault("MCN_TEST_DB_USER", "root");
    private static final String PASS = System.getenv().getOrDefault("MCN_TEST_DB_PASS", "");

    private static int city(Connection c, String name, int clan, long treasury) throws Exception {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO cities (name, clan_id, mayor, world, core_x, core_y, core_z, level, treasury, founded_at) "
                + "VALUES (?, ?, ?, 'world', 0, 64, 0, 4, ?, ?)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, name);
            ps.setInt(2, clan);
            ps.setBytes(3, EconomyStore.bytes(UUID.randomUUID()));
            ps.setLong(4, treasury);
            ps.setTimestamp(5, new Timestamp(1_000));
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    private static long treasury(Connection c, String table, int id) throws Exception {
        try (PreparedStatement ps = c.prepareStatement("SELECT treasury FROM " + table + " WHERE id = ?")) {
            ps.setInt(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    @Test
    void nacion() throws Exception {
        assumeTrue(URL != null && !URL.isBlank(), "sin MCN_TEST_DB_URL");
        Flyway.configure().dataSource(URL, USER, PASS).locations("classpath:db/migration").table("botanic_flyway_history")
                .baselineOnMigrate(true).baselineVersion("0").load().migrate();
        try (Connection c = DriverManager.getConnection(URL, USER, PASS)) {
            int tag = (int) (System.nanoTime() % 1_000_000);
            int capital = city(c, "Cap" + tag, 5_000_000 + tag, 30_000_000);
            int member = city(c, "Mem" + tag, 6_000_000 + tag, 1_000_000);
            UUID me = UUID.randomUUID();
            assertEquals(NationStore.NO_MONEY, NationStore.found(c, "N" + tag, capital, me, 40_000_000, 0.10, 1_000));
            int nation = NationStore.found(c, "N" + tag, capital, me, 25_000_000, 0.10, 1_000);
            assertTrue(nation > 0);
            assertEquals(5_000_000, treasury(c, "cities", capital));
            assertEquals(NationStore.NAME_TAKEN, NationStore.found(c, "N" + tag, member, me, 0, 0.10, 1_000));
            assertEquals(NationStore.IN_NATION, NationStore.found(c, "M" + tag, capital, me, 0, 0.10, 1_000));
            assertEquals(0, NationStore.tribute(c, member, 600_000, 0.5, 2, 0.05, 0.20, 2_000), "aún no es miembro");
            assertTrue(NationStore.join(c, nation, member, me, 2_000));
            assertFalse(NationStore.join(c, nation, member, me, 2_000), "ya está");
            assertEquals(60_000, NationStore.tribute(c, member, 600_000, 0.5, 2, 0.05, 0.20, 3_000));
            assertEquals(940_000, treasury(c, "cities", member));
            assertEquals(30_000, treasury(c, "nations", nation), "la mitad; la otra se destruye");
            assertEquals(0, NationStore.tribute(c, capital, 600_000, 0.5, 2, 0.05, 0.20, 3_000), "la capital no paga");
            assertFalse(NationStore.leave(c, capital, me, 4_000), "la capital no sale");
            Map<String, Long> req = Map.of("PRISMARINE", 100L, "DINERO", 1_000L);
            assertEquals(100, NationStore.donate(c, nation, "FARO_ABISAL", "PRISMARINE", 100, 150));
            assertFalse(NationStore.completeIfDone(c, nation, "FARO_ABISAL", req, 5_000));
            assertEquals(1_000, NationStore.donate(c, nation, "FARO_ABISAL", "DINERO", 1_000, 1_000));
            assertTrue(NationStore.completeIfDone(c, nation, "FARO_ABISAL", req, 5_000));
            assertFalse(NationStore.completeIfDone(c, nation, "FARO_ABISAL", req, 6_000), "una sola vez");
            NationStore.Snapshot s = NationStore.load(c);
            assertEquals(nation, s.cityNation().get(member));
            assertTrue(s.completed().get(nation).contains("FARO_ABISAL"));
            assertTrue(NationStore.leave(c, member, me, 7_000));
        }
    }
}
