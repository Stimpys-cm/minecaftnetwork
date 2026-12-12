package com.minecaftnetwork.survival;

import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.scheduler.BukkitTask;

/**
 * Dinero por monstruos (T1.4). Paga quien mató, solo si hizo al menos la mitad de la vida del monstruo; no pagan
 * los de generadores, las mazmorras ni quien está AFK; una celda con demasiadas muertes paga el 10 %; topes por
 * hora y por día (guardados en {@code daily_counters.mob_earned}). Precios por monstruo en mob-rewards.mobs.
 */
final class MobRewards implements Listener {

    private final NetworkSurvival plugin;
    private MobPayout payout;
    /** monstruo → {jugador → daño} */
    private final Map<UUID, Map<UUID, Double>> damage = new HashMap<>();
    private final Map<UUID, Long> damageTime = new HashMap<>();
    private final Map<UUID, long[]> pending = new HashMap<>();   // uuid → {día, centavos}
    private BukkitTask purgeTask;
    private BukkitTask saveTask;

    MobRewards(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    void load() {
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("mob-rewards");
        MobPayout old = payout;
        payout = new MobPayout(
                s == null ? 0.5 : s.getDouble("dano-jugador-minimo", 0.5),
                s == null ? 32 : s.getInt("anti-granja.tamano-celda", 32),
                (s == null ? 10 : s.getLong("anti-granja.ventana-minutos", 10)) * 60_000L,
                s == null ? 40 : s.getInt("anti-granja.muertes-antes-de-penalizar", 40),
                s == null ? 0.10 : s.getDouble("anti-granja.multiplicador", 0.10),
                EconomyService.cents(s == null ? 200 : s.getDouble("tope-por-hora", 200)),
                EconomyService.cents(s == null ? 1500 : s.getDouble("tope-diario", 1500)));
        if (old != null) {
            plugin.getLogger().info("Pago por monstruos recargado (las cuentas de hoy siguen en memoria hasta el siguiente guardado).");
        }
    }

    void start() {
        AsyncDb db = plugin.dataLayer() == null ? null : plugin.dataLayer().db();
        if (db != null) {
            LocalDate today = LocalDate.now();
            try {
                Map<UUID, Long> rows = db.query(c -> {
                    Map<UUID, Long> out = new HashMap<>();
                    try (PreparedStatement ps = c.prepareStatement("SELECT uuid, mob_earned FROM daily_counters WHERE day = ? AND mob_earned > 0")) {
                        ps.setDate(1, Date.valueOf(today));
                        try (ResultSet rs = ps.executeQuery()) {
                            while (rs.next()) {
                                out.put(EconomyStore.uuid(rs.getBytes(1)), rs.getLong(2));
                            }
                        }
                    }
                    return out;
                }).get(plugin.getConfig().getInt("economia.espera-arranque-segundos", 20), TimeUnit.SECONDS);
                rows.forEach((id, cents) -> payout.loadDay(id, today.toEpochDay(), cents));
            } catch (Exception e) {
                plugin.getLogger().log(Level.WARNING, "Monstruos: no se pudo leer lo ganado hoy; empieza de cero.", AsyncDb.unwrap(e));
            }
        }
        purgeTask = Bukkit.getScheduler().runTaskTimer(plugin, this::purge, 1200, 1200);
        saveTask = Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, () -> save(false), 600, 600);
    }

    void stop() {
        if (purgeTask != null) {
            purgeTask.cancel();
        }
        if (saveTask != null) {
            saveTask.cancel();
        }
        save(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof LivingEntity target) || !(target instanceof Enemy)) {
            return;
        }
        Player p = e.getDamager() instanceof Player d ? d
                : e.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Player s ? s : null;
        if (p == null) {
            return;
        }
        double dealt = Math.min(e.getFinalDamage(), Math.max(0, target.getHealth()));
        damage.computeIfAbsent(target.getUniqueId(), k -> new HashMap<>()).merge(p.getUniqueId(), dealt, Double::sum);
        damageTime.put(target.getUniqueId(), System.currentTimeMillis());
    }

    @EventHandler(ignoreCancelled = true)
    public void onKill(EntityDeathEvent e) {
        LivingEntity mob = e.getEntity();
        Map<UUID, Double> byPlayer = damage.remove(mob.getUniqueId());
        damageTime.remove(mob.getUniqueId());
        Player killer = mob.getKiller();
        Shop shop = plugin.shop();
        if (killer == null || !(mob instanceof Enemy) || !shop.hasEconomy() || plugin.antiAlt().earningPaused(killer)) {
            return;   // T1.3: AFK no gana
        }
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("mob-rewards");
        if (s == null || !s.getBoolean("enabled", true)) {
            return;
        }
        if (mob.fromMobSpawner() && s.getBoolean("excluir-generadores", true)) {
            return;
        }
        if (s.getBoolean("excluir-mazmorras", true) && plugin.dungeons() != null && plugin.dungeons().isDungeonWorld(mob.getWorld())) {
            return;
        }
        AttributeInstance max = mob.getAttribute(Attribute.MAX_HEALTH);
        double dealt = byPlayer == null ? 0 : byPlayer.getOrDefault(killer.getUniqueId(), 0.0);
        if (!payout.enoughDamage(dealt, max == null ? 0 : max.getValue())) {
            return;   // lo mató otro (lava, golems, otro jugador…) o solo dio el último golpe
        }
        String type = mob.getType().getKey().getKey();
        double base = s.getDouble("mobs." + type, s.getDouble("default", 2));
        if (base <= 0) {
            return;
        }
        long now = System.currentTimeMillis();
        double density = payout.densityMult(payout.cell(mob.getWorld().getName(), mob.getLocation().getBlockX(),
                mob.getLocation().getBlockZ()), now);
        long cents = EconomyService.cents(base * density);
        long hour = now / 3_600_000L;
        long day = LocalDate.now().toEpochDay();
        long pay = payout.capAndRecord(killer.getUniqueId(), cents, hour, day);
        if (pay <= 0) {
            return;
        }
        synchronized (this) {
            long[] x = pending.computeIfAbsent(killer.getUniqueId(), k -> new long[]{day, 0});
            if (x[0] != day) {
                x[0] = day;
                x[1] = 0;
            }
            x[1] += pay;
        }
        // el evento de caza y la profesión suben el pago, pero no cuentan para el tope
        double reward = EconomyService.dollars(pay) * plugin.events().multiplier("caza") * plugin.progress().moneyBonus(killer, "cazador");
        reward = shop.pay(killer, reward, "monstruo", type);
        killer.sendActionBar(Botanic.MM.deserialize("<gold>+" + shop.money(reward) + " <gray>por el monstruo"
                + (density < 1 ? " <red>(zona saturada)" : "")));
    }

    /** Daño de monstruos que nunca murieron (se fueron o se descargaron). */
    private void purge() {
        long now = System.currentTimeMillis();
        damageTime.entrySet().removeIf(x -> {
            boolean old = now - x.getValue() > 300_000L;
            if (old) {
                damage.remove(x.getKey());
            }
            return old;
        });
        payout.purge(now);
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
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO daily_counters (uuid, day, mob_earned) VALUES (?, ?, ?) "
                    + "ON DUPLICATE KEY UPDATE mob_earned = mob_earned + VALUES(mob_earned)")) {
                for (Map.Entry<UUID, long[]> x : batch.entrySet()) {
                    ps.setBytes(1, EconomyStore.bytes(x.getKey()));
                    ps.setDate(2, Date.valueOf(LocalDate.ofEpochDay(x.getValue()[0])));
                    ps.setLong(3, x.getValue()[1]);
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            return null;
        });
        future.whenComplete((ok, err) -> {
            if (err != null) {
                plugin.getLogger().warning("Monstruos: no se pudo guardar lo ganado hoy, se reintenta: " + AsyncDb.unwrap(err).getMessage());
                synchronized (this) {
                    batch.forEach((id, v) -> {
                        long[] cur = pending.computeIfAbsent(id, k -> new long[]{v[0], 0});
                        if (cur[0] == v[0]) {
                            cur[1] += v[1];
                        }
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
}
