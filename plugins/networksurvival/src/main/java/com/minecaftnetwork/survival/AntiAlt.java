package com.minecaftnetwork.survival;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.Statistic;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;

/**
 * Anti-alt y tiempo activo (T1.3). Al entrar (hilo asíncrono del login) guarda al jugador en {@code players} y el
 * hash de su IP (SHA-256 con pepper; nunca la IP) en {@code player_ip_hashes}. Cada minuto suma tiempo activo a quien
 * no está AFK (AFK = sin mover la cámara en {@code anti-alt.afk-minutos}). {@link FaucetPolicy} decide.
 * Si MariaDB no está, no bloquea a nadie.
 */
final class AntiAlt implements Listener {

    private static final class Profile {
        final UUID uuid;
        UUID person;
        long firstJoin;
        long totalActive;
        long today;
        long yesterday;
        int missionsToday;
        int missionsYesterday;
        long day = LocalDate.now().toEpochDay();
        List<FaucetPolicy.Account> sameIp = List.of();
        boolean loaded;
        boolean newRow;
        long previousSeen;   // última vez que se le vio antes de esta conexión (0 = nuevo)
        byte[] ipHash;
        volatile long lastRotation = System.currentTimeMillis();

        Profile(UUID uuid) {
            this.uuid = uuid;
            this.person = uuid;
        }

        /** Cambio de día: lo de hoy pasa a ser ayer. */
        void roll(long now) {
            if (now != day) {
                yesterday = now == day + 1 ? today : 0;
                missionsYesterday = now == day + 1 ? missionsToday : 0;
                today = 0;
                missionsToday = 0;
                day = now;
            }
        }
    }

    private final NetworkSurvival plugin;
    private final Map<UUID, Profile> profiles = new ConcurrentHashMap<>();
    /** Segundos activos sin guardar: uuid → {día, segundos (hoy), segundos (total), misiones (hoy)} */
    private final Map<UUID, long[]> pending = new HashMap<>();
    private FaucetPolicy policy;
    private long afkMillis;
    private boolean pauseIfAfk;
    private byte[] pepper;
    private BukkitTask minuteTask;
    private BukkitTask saveTask;

    AntiAlt(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    void load() {
        FileConfiguration c = plugin.getConfig();
        policy = new FaucetPolicy(c.getInt("anti-alt.cuentas-con-grifos-por-ip", 2),
                c.getLong("anti-alt.tiempo-activo-minimo-grifos-minutos", 30) * 60,
                c.getLong("anti-alt.tiempo-activo-minimo-pagar-horas", 24) * 3600);
        afkMillis = Math.max(1, c.getLong("anti-alt.afk-minutos", 5)) * 60_000L;
        pauseIfAfk = c.getBoolean("anti-alt.pausa-ingresos-si-afk", true);
    }

    void start() {
        pepper = loadPepper();
        minuteTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickMinute, 1200, 1200);
        saveTask = Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, () -> save(false), 1300, 1200);
        for (Player p : Bukkit.getOnlinePlayers()) {
            profiles.computeIfAbsent(p.getUniqueId(), Profile::new);   // tras /reload: sin datos, no bloquea
        }
    }

    void stop() {
        if (minuteTask != null) {
            minuteTask.cancel();
        }
        if (saveTask != null) {
            saveTask.cancel();
        }
        save(true);
    }

    // ------------------------------------------------------------------ consultas

    boolean isAfk(Player p) {
        Profile pr = profiles.get(p.getUniqueId());
        return pr != null && System.currentTimeMillis() - pr.lastRotation >= afkMillis;
    }

    /** Ingresos que se pausan si está AFK (monstruos). */
    boolean earningPaused(Player p) {
        return pauseIfAfk && isAfk(p);
    }

    /** ¿Parecen la misma persona? (mismo hash de IP o la misma persona enlazada). Sin datos: no. */
    /** Última vez que se le vio antes de esta conexión (milisegundos), 0 si es nuevo o no cargó. Para la bienvenida de regreso. */
    long previousSeen(UUID id) {
        Profile pr = profiles.get(id);
        return pr == null || !pr.loaded ? 0 : pr.previousSeen;
    }

    boolean samePerson(Player a, Player b) {
        Profile pa = profiles.get(a.getUniqueId());
        Profile pb = profiles.get(b.getUniqueId());
        if (pa == null || pb == null) {
            return false;
        }
        return pa.person.equals(pb.person) || (pa.ipHash != null && java.util.Arrays.equals(pa.ipHash, pb.ipHash));
    }

    long active24h(Player p) {
        Profile pr = profiles.get(p.getUniqueId());
        if (pr == null) {
            return 0;
        }
        pr.roll(LocalDate.now().toEpochDay());
        return FaucetPolicy.last24h(pr.today, pr.yesterday, LocalTime.now().toSecondOfDay() / 86_400d);
    }

    /**
     * ¿Puede cobrar este grifo? needsActive = pide tiempo activo (misiones, fuente, interés, votos); el diario solo
     * revisa la conexión. Si no puede, se le avisa.
     */
    boolean faucet(Player p, boolean needsActive) {
        Profile pr = profiles.get(p.getUniqueId());
        if (pr == null || !pr.loaded || p.hasPermission(Commands.ADMIN)) {
            return true;   // el staff no es una cuenta alternativa
        }
        if (!policy.ipAllows(pr.person, pr.sameIp)) {
            plugin.send(p, "faucet-alt", "n", String.valueOf(plugin.getConfig().getInt("anti-alt.cuentas-con-grifos-por-ip", 2)));
            return false;
        }
        long active = active24h(p);
        if (needsActive && !policy.activeEnough(active)) {
            plugin.send(p, "faucet-active", "min", String.valueOf(policy.minActive24h() / 60), "llevas", String.valueOf(active / 60));
            return false;
        }
        return true;
    }

    /** /pagar: bloqueado en cuentas nuevas. Si no puede, se le avisa. */
    boolean canPay(Player p) {
        Profile pr = profiles.get(p.getUniqueId());
        if (pr == null || !pr.loaded || p.hasPermission(Commands.ADMIN) || policy.canPay(pr.totalActive)) {
            return true;
        }
        plugin.send(p, "pay-new-account", "horas", String.valueOf(policy.minActiveForPay() / 3600),
                "llevas", String.valueOf(pr.totalActive / 3600));
        return false;
    }

    /** Anota una misión diaria completada (para el interés del banco). */
    void missionDone(Player p) {
        Profile pr = profiles.get(p.getUniqueId());
        if (pr != null) {
            pr.roll(LocalDate.now().toEpochDay());
            pr.missionsToday++;
        }
        synchronized (this) {
            long day = LocalDate.now().toEpochDay();
            long[] x = pending.computeIfAbsent(p.getUniqueId(), k -> new long[]{day, 0, 0, 0});
            x[0] = day;
            x[3]++;
        }
    }

    /** ¿Completó alguna misión hoy o ayer? (aprox. "en las últimas 24 h"). */
    boolean missionRecently(Player p) {
        Profile pr = profiles.get(p.getUniqueId());
        if (pr == null) {
            return false;
        }
        pr.roll(LocalDate.now().toEpochDay());
        return pr.missionsToday > 0 || pr.missionsYesterday > 0;
    }

    /** Tiempo activo total (segundos). Sin datos devuelve Long.MAX_VALUE para no bloquear. */
    long totalActive(Player p) {
        Profile pr = profiles.get(p.getUniqueId());
        return pr == null || !pr.loaded ? Long.MAX_VALUE : pr.totalActive;
    }

    /** Hash de la IP con la que entró (null si no se sabe). */
    byte[] ipHash(UUID id) {
        Profile pr = profiles.get(id);
        return pr == null ? null : pr.ipHash;
    }

    /** Si hay datos de este jugador (sin MariaDB no se bloquea nada). */
    boolean known(Player p) {
        Profile pr = profiles.get(p.getUniqueId());
        return pr != null && pr.loaded;
    }

    // ------------------------------------------------------------------ eventos

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPreLogin(AsyncPlayerPreLoginEvent e) {
        if (e.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) {
            return;
        }
        Profile pr = new Profile(e.getUniqueId());
        profiles.put(pr.uuid, pr);
        AsyncDb db = plugin.dataLayer() == null ? null : plugin.dataLayer().db();
        if (db == null || pepper == null) {
            return;
        }
        byte[] ip = hash(e.getAddress().getHostAddress());
        pr.ipHash = ip;
        String platform = bedrock(pr.uuid) ? "BEDROCK" : "JAVA";
        try {
            db.transaction(c -> {
                loadProfile(c, pr, e.getName(), platform, ip);
                return null;
            }).get(5, TimeUnit.SECONDS);   // hilo del login, no el main thread
            pr.loaded = true;
        } catch (Exception ex) {
            plugin.getLogger().log(Level.WARNING, "Anti-alt: no se pudo leer a " + e.getName() + "; no se le bloquea nada.", AsyncDb.unwrap(ex));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Profile pr = profiles.computeIfAbsent(p.getUniqueId(), Profile::new);
        pr.lastRotation = System.currentTimeMillis();
        if (pr.newRow) {
            // primera vez en la tabla: se parte del tiempo jugado que ya tenía (estadística de Minecraft)
            pr.newRow = false;
            long seconds = p.getStatistic(Statistic.PLAY_ONE_MINUTE) / 20L;
            pr.totalActive += seconds;
            addPending(pr.uuid, 0, seconds);
        }
        if (plugin.getConfig().getBoolean("anti-alt.respetar-floodgate-linking", true) && plugin.isBedrock(p)) {
            try {
                UUID linked = FloodgateLink.javaUuid(p.getUniqueId());
                if (linked != null && !linked.equals(pr.uuid)) {
                    pr.person = linked;
                    saveLink(pr.uuid, linked);
                }
            } catch (NoClassDefFoundError ignored) {
                // sin Floodgate
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (e.getFrom().getYaw() != e.getTo().getYaw() || e.getFrom().getPitch() != e.getTo().getPitch()) {
            Profile pr = profiles.get(e.getPlayer().getUniqueId());
            if (pr != null) {
                pr.lastRotation = System.currentTimeMillis();
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        profiles.remove(e.getPlayer().getUniqueId());
    }

    /** Cada minuto: +60 s a quien no está AFK. */
    private void tickMinute() {
        long today = LocalDate.now().toEpochDay();
        for (Player p : Bukkit.getOnlinePlayers()) {
            Profile pr = profiles.get(p.getUniqueId());
            if (pr == null || isAfk(p)) {
                continue;
            }
            pr.roll(today);
            pr.today += 60;
            pr.totalActive += 60;
            addPending(pr.uuid, 60, 60);
        }
    }

    private synchronized void addPending(UUID id, long todaySeconds, long totalSeconds) {
        long day = LocalDate.now().toEpochDay();
        long[] x = pending.computeIfAbsent(id, k -> new long[]{day, 0, 0, 0});
        if (x[0] != day) {
            // los segundos de ayer sin guardar se guardan como de hoy: diferencia de un minuto como mucho
            x[0] = day;
        }
        x[1] += todaySeconds;
        x[2] += totalSeconds;
    }

    // ------------------------------------------------------------------ base de datos

    private void loadProfile(Connection c, Profile pr, String name, String platform, byte[] ip) throws SQLException {
        byte[] id = EconomyStore.bytes(pr.uuid);
        Timestamp now = new Timestamp(System.currentTimeMillis());
        try (PreparedStatement ps = c.prepareStatement("SELECT last_seen FROM players WHERE uuid = ?")) {
            ps.setBytes(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                pr.previousSeen = rs.next() && rs.getTimestamp(1) != null ? rs.getTimestamp(1).getTime() : 0;
            }
        }
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO players (uuid, name, platform, first_join, last_seen) "
                + "VALUES (?, ?, ?, ?, ?) ON DUPLICATE KEY UPDATE name = VALUES(name), last_seen = VALUES(last_seen)")) {
            ps.setBytes(1, id);
            ps.setString(2, name);
            ps.setString(3, platform);
            ps.setTimestamp(4, now);
            ps.setTimestamp(5, now);
            ps.executeUpdate();
        }
        try (PreparedStatement ps = c.prepareStatement("SELECT first_join, playtime_active_s, linked_uuid FROM players WHERE uuid = ?")) {
            ps.setBytes(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    pr.firstJoin = rs.getTimestamp(1).getTime();
                    pr.newRow = pr.firstJoin == now.getTime();   // la fila se acaba de crear con esta hora
                    pr.totalActive = rs.getLong(2);
                    byte[] linked = rs.getBytes(3);
                    if (linked != null) {
                        pr.person = EconomyStore.uuid(linked);
                    }
                }
            }
        }
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO player_ip_hashes (uuid, ip_hash, first_seen, last_seen) "
                + "VALUES (?, ?, ?, ?) ON DUPLICATE KEY UPDATE last_seen = VALUES(last_seen)")) {
            ps.setBytes(1, id);
            ps.setBytes(2, ip);
            ps.setTimestamp(3, now);
            ps.setTimestamp(4, now);
            ps.executeUpdate();
        }
        List<FaucetPolicy.Account> same = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT DISTINCT p.uuid, p.linked_uuid, p.first_join FROM player_ip_hashes h "
                + "JOIN players p ON p.uuid = h.uuid WHERE h.ip_hash IN (SELECT ip_hash FROM player_ip_hashes WHERE uuid = ?)")) {
            ps.setBytes(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    UUID u = EconomyStore.uuid(rs.getBytes(1));
                    byte[] linked = rs.getBytes(2);
                    same.add(new FaucetPolicy.Account(u, linked == null ? u : EconomyStore.uuid(linked), rs.getTimestamp(3).getTime()));
                }
            }
        }
        pr.sameIp = List.copyOf(same);
        long today = LocalDate.now().toEpochDay();
        try (PreparedStatement ps = c.prepareStatement("SELECT day, active_seconds, missions_done FROM daily_counters WHERE uuid = ? AND day >= ?")) {
            ps.setBytes(1, id);
            ps.setDate(2, Date.valueOf(LocalDate.ofEpochDay(today - 1)));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    long d = rs.getDate(1).toLocalDate().toEpochDay();
                    if (d == today) {
                        pr.today = rs.getLong(2);
                        pr.missionsToday = rs.getInt(3);
                    } else if (d == today - 1) {
                        pr.yesterday = rs.getLong(2);
                        pr.missionsYesterday = rs.getInt(3);
                    }
                }
            }
        }
    }

    private void saveLink(UUID uuid, UUID linked) {
        AsyncDb db = plugin.dataLayer() == null ? null : plugin.dataLayer().db();
        if (db == null) {
            return;
        }
        db.query(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE players SET linked_uuid = ? WHERE uuid = ?")) {
                ps.setBytes(1, EconomyStore.bytes(linked));
                ps.setBytes(2, EconomyStore.bytes(uuid));
                return ps.executeUpdate();
            }
        });
    }

    private void save(boolean wait) {
        AsyncDb db = plugin.dataLayer() == null ? null : plugin.dataLayer().db();
        if (db == null) {
            return;
        }
        Map<UUID, long[]> batch;
        synchronized (this) {
            if (pending.isEmpty()) {
                return;
            }
            batch = new HashMap<>(pending);
            pending.clear();
        }
        var future = db.transaction(c -> {
            try (PreparedStatement total = c.prepareStatement(
                    "UPDATE players SET playtime_active_s = playtime_active_s + ?, last_seen = ? WHERE uuid = ?");
                 PreparedStatement daily = c.prepareStatement("INSERT INTO daily_counters (uuid, day, active_seconds, missions_done) VALUES (?, ?, ?, ?) "
                         + "ON DUPLICATE KEY UPDATE active_seconds = active_seconds + VALUES(active_seconds), "
                         + "missions_done = LEAST(255, missions_done + VALUES(missions_done))")) {
                Timestamp now = new Timestamp(System.currentTimeMillis());
                for (Map.Entry<UUID, long[]> x : batch.entrySet()) {
                    byte[] id = EconomyStore.bytes(x.getKey());
                    total.setLong(1, x.getValue()[2]);
                    total.setTimestamp(2, now);
                    total.setBytes(3, id);
                    total.addBatch();
                    if (x.getValue()[1] > 0 || x.getValue()[3] > 0) {
                        daily.setBytes(1, id);
                        daily.setDate(2, Date.valueOf(LocalDate.ofEpochDay(x.getValue()[0])));
                        daily.setLong(3, x.getValue()[1]);
                        daily.setLong(4, Math.min(255, x.getValue()[3]));
                        daily.addBatch();
                    }
                }
                total.executeBatch();
                daily.executeBatch();
            }
            return null;
        });
        future.whenComplete((ok, err) -> {
            if (err != null) {
                plugin.getLogger().warning("Anti-alt: no se pudo guardar el tiempo activo, se reintenta: " + AsyncDb.unwrap(err).getMessage());
                synchronized (this) {
                    batch.forEach((id, v) -> {
                        long[] cur = pending.computeIfAbsent(id, k -> new long[]{v[0], 0, 0, 0});
                        cur[1] += v[1];
                        cur[2] += v[2];
                        cur[3] += v[3];
                    });
                }
            }
        });
        if (wait) {
            try {
                future.get(10, TimeUnit.SECONDS);
            } catch (Exception ignored) {
                // ya se avisó
            }
        }
    }

    // ------------------------------------------------------------------ IP

    private byte[] hash(String ip) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(ip.getBytes(StandardCharsets.UTF_8));
            md.update(pepper);
            return md.digest();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 32 bytes al azar en plugins/NetworkSurvival/pepper.key (se crea una vez; no se comparte). */
    private byte[] loadPepper() {
        File f = new File(plugin.getDataFolder(), "pepper.key");
        try {
            if (f.exists()) {
                return HexFormat.of().parseHex(Files.readString(f.toPath(), StandardCharsets.UTF_8).trim());
            }
            byte[] b = new byte[32];
            new SecureRandom().nextBytes(b);
            Files.writeString(f.toPath(), HexFormat.of().formatHex(b) + "\n", StandardCharsets.UTF_8);
            return b;
        } catch (IOException | IllegalArgumentException e) {
            plugin.getLogger().log(Level.SEVERE, "Anti-alt: no se pudo leer ni crear pepper.key; no se guardan IPs.", e);
            return null;
        }
    }

    private static boolean bedrock(UUID id) {
        if (!Bukkit.getPluginManager().isPluginEnabled("floodgate")) {
            return false;
        }
        try {
            return ShopForms.isBedrock(id);
        } catch (NoClassDefFoundError e) {
            return false;
        }
    }
}
