package com.minecaftnetwork.survival;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.sql.PreparedStatement;
import java.sql.Statement;

/**
 * Botanic Analytics: una muestra por minuto del estado del Survival (TPS, ms por tick, jugadores, memoria, chunks y
 * entidades) en la tabla botanic_stats. Se guardan {@code monitoreo.dias} días (30 por defecto).
 *
 * <p>Si el TPS baja de {@code monitoreo.tps-alerta} tres minutos seguidos, avisa a la consola y al staff conectado.
 * Medir es barato: son contadores que Paper ya tiene, y la escritura va en el hilo de la base de datos.
 */
final class Monitor {

    record Sample(long at, double tps, double mspt, int players, long memoryMb, int chunks, int entities) {}

    private final NetworkSurvival plugin;
    private BukkitTask task;
    private int lowMinutes;
    private Sample last;

    Monitor(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    void start() {
        stop();
        if (plugin.db().available()) {
            int days = Math.max(1, plugin.getConfig().getInt("monitoreo.dias", 30));
            long cutoff = System.currentTimeMillis() - days * 86_400_000L;
            plugin.db().write("tabla de estadísticas", c -> {
                try (Statement st = c.createStatement()) {
                    st.executeUpdate("""
                            CREATE TABLE IF NOT EXISTS botanic_stats (
                              at BIGINT NOT NULL PRIMARY KEY,
                              tps DOUBLE NOT NULL,
                              mspt DOUBLE NOT NULL,
                              players INT NOT NULL,
                              memory_mb BIGINT NOT NULL,
                              chunks INT NOT NULL,
                              entities INT NOT NULL
                            ) CHARACTER SET utf8mb4""");
                }
                try (PreparedStatement ps = c.prepareStatement("DELETE FROM botanic_stats WHERE at < ?")) {
                    ps.setLong(1, cutoff);
                    ps.executeUpdate();
                }
                return null;
            });
        }
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::sample, 1200L, 1200L);
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    /** Última muestra (para /ns estado), o null si aún no hay. */
    Sample last() {
        return last;
    }

    Sample now() {
        int chunks = 0;
        int entities = 0;
        for (World w : Bukkit.getWorlds()) {
            chunks += w.getChunkCount();
            entities += w.getEntityCount();
        }
        Runtime rt = Runtime.getRuntime();
        long mem = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
        double tps = Math.min(20.0, Bukkit.getTPS()[0]);
        return new Sample(System.currentTimeMillis(), Math.round(tps * 100) / 100.0,
                Math.round(Bukkit.getAverageTickTime() * 100) / 100.0, Bukkit.getOnlinePlayers().size(), mem, chunks, entities);
    }

    private void sample() {
        Sample s = now();
        last = s;
        double limit = plugin.getConfig().getDouble("monitoreo.tps-alerta", 15);
        if (s.tps() < limit) {
            lowMinutes++;
            if (lowMinutes == 3) {
                String text = "TPS bajo (" + s.tps() + ") durante 3 minutos: " + s.players() + " jugadores, " + s.chunks()
                        + " chunks, " + s.entities() + " entidades, " + s.memoryMb() + " MB.";
                plugin.getLogger().warning(text);
                for (Player p : Bukkit.getOnlinePlayers()) {
                    if (p.hasPermission(Commands.ADMIN)) {
                        p.sendMessage(Botanic.MM.deserialize("<red>[Monitoreo]</red> <gray>" + Botanic.MM.escapeTags(text)));
                    }
                }
            }
        } else {
            lowMinutes = 0;
        }
        plugin.db().write("estadísticas", c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT IGNORE INTO botanic_stats (at, tps, mspt, players, memory_mb, chunks, entities) VALUES (?, ?, ?, ?, ?, ?, ?)")) {
                ps.setLong(1, s.at());
                ps.setDouble(2, s.tps());
                ps.setDouble(3, s.mspt());
                ps.setInt(4, s.players());
                ps.setLong(5, s.memoryMb());
                ps.setInt(6, s.chunks());
                ps.setInt(7, s.entities());
                ps.executeUpdate();
            }
            return null;
        });
    }
}
