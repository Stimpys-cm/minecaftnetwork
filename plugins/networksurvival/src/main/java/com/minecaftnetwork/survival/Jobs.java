package com.minecaftnetwork.survival;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;

/** T3.4: trabajos periódicos que deben correr una sola vez por periodo aunque haya reinicios (tabla server_jobs). */
final class Jobs {

    private Jobs() {}

    /** true si este proceso se queda con el periodo (y debe correr el trabajo); false si ya corrió. */
    static boolean claim(Connection c, String name, long period) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT IGNORE INTO server_jobs (name, last_run) VALUES (?, 0)")) {
            ps.setString(1, name);
            ps.executeUpdate();
        }
        try (PreparedStatement ps = c.prepareStatement("UPDATE server_jobs SET last_run = ? WHERE name = ? AND last_run < ?")) {
            ps.setLong(1, period);
            ps.setString(2, name);
            ps.setLong(3, period);
            return ps.executeUpdate() == 1;
        }
    }
}
