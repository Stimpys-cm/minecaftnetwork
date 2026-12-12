package com.minecaftnetwork.survival;

import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

/**
 * Estado del Comerciante (T1.2): lo que cada jugador ganó hoy vendiendo ({@code daily_counters.market_earned}) y el
 * volumen vendido de cada ítem ({@code market_items}). Vive en memoria; se guarda en MariaDB cada
 * {@code mercado.guardar-cada-segundos} fuera del main thread. Sin base de datos funciona igual, pero se reinicia
 * al apagar.
 */
final class Market {

    private final NetworkSurvival plugin;
    private MarketPricing pricing;
    private int defaultQuota;
    private final Map<Material, Integer> quotas = new HashMap<>();

    /** uuid → {día (epochDay), centavos ganados hoy} */
    private final Map<UUID, long[]> earned = new HashMap<>();
    /** ítem → {volumen, última actualización (ms)} */
    private final Map<Material, double[]> volume = new HashMap<>();
    /** Lo ganado aún sin guardar: uuid → {día, centavos}. */
    private final Map<UUID, long[]> pendingEarned = new HashMap<>();
    /** ítem → {volumen, precio de venta, precio de compra (centavos), cuota} aún sin guardar */
    private final Map<Material, double[]> dirtyItems = new HashMap<>();
    private BukkitTask saveTask;

    Market(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    /** Lee mercado.* de config.yml (también en /ns reload economia). */
    void load() {
        FileConfiguration c = plugin.getConfig();
        List<MarketPricing.Tier> tiers = new ArrayList<>();
        for (Map<?, ?> m : c.getMapList("mercado.tramos")) {
            Object upTo = m.get("hasta");
            Object mult = m.get("multiplicador");
            if (upTo instanceof Number u && mult instanceof Number x) {
                tiers.add(new MarketPricing.Tier(EconomyService.cents(u.doubleValue()), x.doubleValue()));
            }
        }
        long cap = EconomyService.cents(c.getDouble("mercado.tope-diario", 12000));
        if (tiers.isEmpty()) {
            tiers.add(new MarketPricing.Tier(cap, 1.0));
        }
        pricing = new MarketPricing(tiers, cap, c.getBoolean("mercado.precios-dinamicos.activado", true),
                c.getDouble("mercado.precios-dinamicos.multiplicador-minimo", 0.30),
                c.getDouble("mercado.precios-dinamicos.pendiente", 0.7),
                c.getDouble("mercado.precios-dinamicos.vida-media-horas", 12));
        defaultQuota = c.getInt("mercado.cuota-por-defecto", 6000);
        synchronized (this) {
            quotas.clear();
            ConfigurationSection q = c.getConfigurationSection("mercado.cuotas");
            if (q != null) {
                for (String k : q.getKeys(false)) {
                    Material m = Material.matchMaterial(k);
                    if (m != null) {
                        quotas.put(m, q.getInt(k));
                    }
                }
            }
        }
    }

    /** Carga lo de hoy desde MariaDB (si hay) y programa el guardado. */
    void start() {
        AsyncDb db = plugin.dataLayer() == null ? null : plugin.dataLayer().db();
        if (db != null) {
            long today = LocalDate.now().toEpochDay();
            try {
                db.query(c -> {
                    loadFrom(c, today);
                    return null;
                }).get(plugin.getConfig().getInt("economia.espera-arranque-segundos", 20), TimeUnit.SECONDS);
            } catch (Exception e) {
                plugin.getLogger().log(Level.WARNING, "Mercado: no se pudo leer lo vendido hoy; empieza de cero.", AsyncDb.unwrap(e));
            }
        }
        long every = Math.max(5, plugin.getConfig().getLong("mercado.guardar-cada-segundos", 30)) * 20;
        saveTask = Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, () -> save(false), every, every);
    }

    void stop() {
        if (saveTask != null) {
            saveTask.cancel();
        }
        save(true);
    }

    MarketPricing pricing() {
        return pricing;
    }

    synchronized long earnedToday(UUID id) {
        long[] e = earned.get(id);
        return e == null || e[0] != LocalDate.now().toEpochDay() ? 0 : e[1];
    }

    /** Multiplicador actual del precio de un ítem (1 = precio completo). */
    synchronized double priceMult(Material m) {
        return pricing.dynamicMult(rolling(m), quota(m));
    }

    /** Cuánto se le paga a p por hasta {@code max} unidades de m a {@code unitDollars} cada una (con bonos). */
    synchronized MarketPricing.Quote quote(Player p, Material m, double unitDollars, int max) {
        return pricing.quote(earnedToday(p.getUniqueId()), rolling(m), quota(m), unitDollars * 100, max);
    }

    /** Anota una venta ya pagada. */
    synchronized void record(Player p, Shop.Entry item, MarketPricing.Quote q) {
        Material m = item.material();
        long today = LocalDate.now().toEpochDay();
        long[] e = earned.computeIfAbsent(p.getUniqueId(), k -> new long[]{today, 0});
        if (e[0] != today) {
            e[0] = today;
            e[1] = 0;
        }
        e[1] += q.netCents();
        long[] pend = pendingEarned.computeIfAbsent(p.getUniqueId(), k -> new long[]{today, 0});
        if (pend[0] != today) {
            pend[0] = today;
            pend[1] = 0;   // un día viejo sin guardar ya no sirve para el tope
        }
        pend[1] += q.netCents();
        volume.put(m, new double[]{q.rollingAfter(), System.currentTimeMillis()});
        dirtyItems.put(m, new double[]{q.rollingAfter(), EconomyService.cents(item.sell()), EconomyService.cents(item.buy()), quota(m)});
    }

    private double rolling(Material m) {
        double[] v = volume.get(m);
        return v == null ? 0 : pricing.decay(v[0], System.currentTimeMillis() - (long) v[1]);
    }

    private int quota(Material m) {
        return quotas.getOrDefault(m, defaultQuota);
    }

    private void loadFrom(Connection c, long today) throws SQLException {
        Map<UUID, Long> e = new HashMap<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT uuid, market_earned FROM daily_counters WHERE day = ?")) {
            ps.setDate(1, Date.valueOf(LocalDate.ofEpochDay(today)));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    e.put(EconomyStore.uuid(rs.getBytes(1)), rs.getLong(2));
                }
            }
        }
        Map<Material, double[]> v = new HashMap<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT item_key, sold_rolling, updated_at FROM market_items");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Material m = Material.matchMaterial(rs.getString(1));
                if (m != null) {
                    v.put(m, new double[]{rs.getDouble(2), rs.getTimestamp(3).getTime()});
                }
            }
        }
        synchronized (this) {
            e.forEach((id, cents) -> earned.put(id, new long[]{today, cents}));
            volume.putAll(v);
        }
    }

    /** Guarda lo pendiente (en el hilo de la base de datos). */
    private void save(boolean wait) {
        AsyncDb db = plugin.dataLayer() == null ? null : plugin.dataLayer().db();
        if (db == null) {
            return;
        }
        Map<UUID, long[]> e;
        Map<Material, double[]> items;
        synchronized (this) {
            if (pendingEarned.isEmpty() && dirtyItems.isEmpty()) {
                return;
            }
            e = new HashMap<>(pendingEarned);
            items = new HashMap<>(dirtyItems);
            pendingEarned.clear();
            dirtyItems.clear();
        }
        var future = db.transaction(c -> {
            write(c, e, items);
            return null;
        });
        future.whenComplete((ok, err) -> {
            if (err != null) {
                plugin.getLogger().warning("Mercado: no se pudo guardar en MariaDB, se reintenta: " + AsyncDb.unwrap(err).getMessage());
                synchronized (this) {
                    e.forEach((id, d) -> {
                        long[] cur = pendingEarned.computeIfAbsent(id, k -> new long[]{d[0], 0});
                        if (cur[0] == d[0]) {
                            cur[1] += d[1];
                        }
                    });
                    items.forEach(dirtyItems::putIfAbsent);
                }
            }
        });
        if (wait) {
            try {
                future.get(10, TimeUnit.SECONDS);
            } catch (Exception ignored) {
                // ya se avisó arriba
            }
        }
    }

    private void write(Connection c, Map<UUID, long[]> e, Map<Material, double[]> items) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO daily_counters (uuid, day, market_earned) VALUES (?, ?, ?) "
                + "ON DUPLICATE KEY UPDATE market_earned = market_earned + VALUES(market_earned)")) {
            for (Map.Entry<UUID, long[]> x : e.entrySet()) {
                ps.setBytes(1, EconomyStore.bytes(x.getKey()));
                ps.setDate(2, Date.valueOf(LocalDate.ofEpochDay(x.getValue()[0])));
                ps.setLong(3, x.getValue()[1]);
                ps.addBatch();
            }
            ps.executeBatch();
        }
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO market_items "
                + "(item_key, base_sell, base_buy, daily_quota, sold_rolling, current_mult, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?) "
                + "ON DUPLICATE KEY UPDATE base_sell = VALUES(base_sell), base_buy = VALUES(base_buy), daily_quota = VALUES(daily_quota), "
                + "sold_rolling = VALUES(sold_rolling), current_mult = VALUES(current_mult), updated_at = VALUES(updated_at)")) {
            long now = System.currentTimeMillis();
            for (Map.Entry<Material, double[]> x : items.entrySet()) {
                double[] v = x.getValue();
                int quota = (int) v[3];
                ps.setString(1, x.getKey().name().toUpperCase(Locale.ROOT));
                ps.setLong(2, (long) v[1]);
                ps.setLong(3, (long) v[2]);
                ps.setInt(4, quota);
                ps.setDouble(5, v[0]);
                ps.setBigDecimal(6, java.math.BigDecimal.valueOf(pricing.dynamicMult(v[0], quota))
                        .setScale(4, java.math.RoundingMode.HALF_UP));
                ps.setTimestamp(7, new Timestamp(now));
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }
}
