package com.minecaftnetwork.survival;

import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;

/**
 * Botanic Events: jefes. Monstruos vanilla con mucha más vida y daño, barra de jefe, habilidades (invocar, salto,
 * veneno, fuego, embestida) y premio repartido según el daño que hizo cada jugador (al menos 5 %).
 *
 * <p>Aparecen al final de una mazmorra, como "jefe del mundo" en el mundo de recursos cada {@code jefe-mundo.cada-horas}
 * horas (si hay suficientes jugadores) y con /ns jefe &lt;id&gt;. Un jefe que queda de un reinicio se quita al cargar.
 */
final class Bosses implements Listener {

    static final class Active {
        final String id;
        final LivingEntity entity;
        final BossBar bar;
        final Map<UUID, Double> damage = new HashMap<>();
        final long started = System.currentTimeMillis();
        Consumer<Boolean> onEnd;   // true = derrotado

        Active(String id, LivingEntity entity, BossBar bar) {
            this.id = id;
            this.entity = entity;
            this.bar = bar;
        }
    }

    private final NetworkSurvival plugin;
    private final NamespacedKey bossKey;
    private final NamespacedKey minionKey;
    private final Map<UUID, Active> active = new HashMap<>();
    private BukkitTask task;
    private long nextWorldBoss;

    Bosses(NetworkSurvival plugin) {
        this.plugin = plugin;
        this.bossKey = new NamespacedKey(plugin, "boss");
        this.minionKey = new NamespacedKey(plugin, "minion");
    }

    void start() {
        stop();
        scheduleWorldBoss();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 40L, 40L);
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        for (Active a : new ArrayList<>(active.values())) {
            end(a, false);
        }
    }

    private void scheduleWorldBoss() {
        double hours = plugin.getConfig().getDouble("jefe-mundo.cada-horas", 6);
        nextWorldBoss = hours <= 0 ? Long.MAX_VALUE : System.currentTimeMillis() + (long) (hours * 3_600_000L);
    }

    List<String> ids() {
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("jefes");
        return s == null ? List.of() : List.copyOf(s.getKeys(false));
    }

    boolean isBoss(Entity e) {
        return e.getPersistentDataContainer().has(bossKey, PersistentDataType.STRING);
    }

    /** Aparece un jefe. Devuelve null si el id no existe. */
    Active spawn(String id, Location at, Consumer<Boolean> onEnd) {
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("jefes." + id);
        if (c == null || at.getWorld() == null) {
            return null;
        }
        EntityType type = Registry.ENTITY_TYPE.get(NamespacedKey.minecraft(c.getString("tipo", "zombie").toLowerCase(Locale.ROOT)));
        if (type == null || type.getEntityClass() == null || !LivingEntity.class.isAssignableFrom(type.getEntityClass())) {
            plugin.getLogger().warning("Jefe " + id + ": tipo no válido " + c.getString("tipo"));
            return null;
        }
        String name = c.getString("nombre", id);
        LivingEntity e = (LivingEntity) at.getWorld().spawnEntity(at, type);
        e.getPersistentDataContainer().set(bossKey, PersistentDataType.STRING, id);
        e.customName(Botanic.MM.deserialize(name));
        e.setCustomNameVisible(true);
        e.setRemoveWhenFarAway(false);
        e.setPersistent(false);
        double hp = Math.max(20, c.getDouble("vida", 300));
        AttributeInstance max = e.getAttribute(Attribute.MAX_HEALTH);
        if (max != null) {
            max.setBaseValue(hp);
            e.setHealth(hp);
        }
        AttributeInstance dmg = e.getAttribute(Attribute.ATTACK_DAMAGE);
        if (dmg != null) {
            dmg.setBaseValue(c.getDouble("dano", dmg.getBaseValue()));
        }
        AttributeInstance kb = e.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
        if (kb != null) {
            kb.setBaseValue(0.8);
        }
        if (e instanceof org.bukkit.entity.Ageable ag) {
            ag.setAdult();
        }
        BossBar bar = BossBar.bossBar(Botanic.MM.deserialize(name), 1f, BossBar.Color.GREEN, BossBar.Overlay.NOTCHED_10);
        Active a = new Active(id, e, bar);
        a.onEnd = onEnd;
        active.put(e.getUniqueId(), a);
        at.getWorld().playSound(at, Sound.ENTITY_WITHER_SPAWN, 1f, 0.8f);
        return a;
    }

    private void tick() {
        long now = System.currentTimeMillis();
        for (Active a : new ArrayList<>(active.values())) {
            LivingEntity e = a.entity;
            if (!e.isValid()) {
                end(a, false);
                continue;
            }
            int despawn = plugin.getConfig().getInt("jefe-mundo.minutos-para-irse", 30);
            if (a.onEnd == null && now - a.started > despawn * 60_000L) {
                Bukkit.broadcast(Botanic.MM.deserialize("<gray>El jefe se fue sin ser derrotado."));
                e.remove();
                end(a, false);
                continue;
            }
            AttributeInstance max = e.getAttribute(Attribute.MAX_HEALTH);
            a.bar.progress((float) Math.max(0, Math.min(1, e.getHealth() / (max == null ? e.getHealth() : max.getValue()))));
            List<Player> near = new ArrayList<>();
            for (Player p : e.getWorld().getPlayers()) {
                if (p.getLocation().distanceSquared(e.getLocation()) < 48 * 48) {
                    near.add(p);
                    p.showBossBar(a.bar);
                } else {
                    p.hideBossBar(a.bar);
                }
            }
            if (!near.isEmpty() && e instanceof Mob m && (m.getTarget() == null || !m.getTarget().isValid())) {
                m.setTarget(near.get(ThreadLocalRandom.current().nextInt(near.size())));
            }
            if (!near.isEmpty() && ThreadLocalRandom.current().nextInt(3) == 0) {
                ability(a, near);
            }
        }
        if (now >= nextWorldBoss) {
            scheduleWorldBoss();
            worldBoss();
        }
    }

    private void ability(Active a, List<Player> near) {
        List<String> list = plugin.getConfig().getStringList("jefes." + a.id + ".habilidades");
        if (list.isEmpty()) {
            return;
        }
        String ab = list.get(ThreadLocalRandom.current().nextInt(list.size()));
        LivingEntity e = a.entity;
        Location l = e.getLocation();
        World w = l.getWorld();
        switch (ab) {
            case "invocar" -> {
                String type = plugin.getConfig().getString("jefes." + a.id + ".esbirro", "zombie");
                EntityType t = Registry.ENTITY_TYPE.get(NamespacedKey.minecraft(type));
                if (t == null) {
                    return;
                }
                long alive = w.getNearbyEntities(l, 16, 8, 16, en -> en.getPersistentDataContainer().has(minionKey)).size();
                for (int i = 0; i < 3 && alive + i < 8; i++) {
                    Location s = l.clone().add(ThreadLocalRandom.current().nextDouble(-3, 3), 0, ThreadLocalRandom.current().nextDouble(-3, 3));
                    Entity m = w.spawnEntity(s, t);
                    m.getPersistentDataContainer().set(minionKey, PersistentDataType.BYTE, (byte) 1);
                    m.setPersistent(false);
                }
                w.spawnParticle(Particle.LARGE_SMOKE, l, 30, 1.5, 0.5, 1.5, 0.02);
            }
            case "salto" -> {
                Player target = near.get(ThreadLocalRandom.current().nextInt(near.size()));
                Vector v = target.getLocation().toVector().subtract(l.toVector()).normalize().multiply(1.2).setY(0.9);
                e.setVelocity(v);
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    if (!e.isValid()) {
                        return;
                    }
                    Location h = e.getLocation();
                    h.getWorld().spawnParticle(Particle.EXPLOSION, h, 3);
                    h.getWorld().playSound(h, Sound.ENTITY_GENERIC_EXPLODE, 0.8f, 1.2f);
                    for (Player p : h.getWorld().getPlayers()) {
                        if (p.getLocation().distanceSquared(h) < 16) {
                            p.damage(6, e);
                            p.setVelocity(p.getLocation().toVector().subtract(h.toVector()).normalize().multiply(0.8).setY(0.5));
                        }
                    }
                }, 25L);
            }
            case "veneno" -> {
                for (Player p : near) {
                    if (p.getLocation().distanceSquared(l) < 36) {
                        p.addPotionEffect(new PotionEffect(PotionEffectType.POISON, 100, 0));
                    }
                }
                w.spawnParticle(Particle.ITEM_SLIME, l, 40, 3, 0.5, 3);
            }
            case "fuego" -> {
                for (Player p : near) {
                    if (p.getLocation().distanceSquared(l) < 25) {
                        p.setFireTicks(80);
                    }
                }
                w.spawnParticle(Particle.FLAME, l, 60, 2.5, 0.5, 2.5, 0.05);
            }
            case "embestida" -> {
                for (Player p : near) {
                    if (p.getLocation().distanceSquared(l) < 25) {
                        p.setVelocity(p.getLocation().toVector().subtract(l.toVector()).normalize().multiply(1.6).setY(0.6));
                        p.damage(4, e);
                    }
                }
                w.playSound(l, Sound.ENTITY_RAVAGER_ROAR, 1f, 1f);
            }
            default -> { }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent e) {
        Active a = active.get(e.getEntity().getUniqueId());
        if (a == null) {
            return;
        }
        Entity d = e.getDamager();
        Player p = d instanceof Player pl ? pl : d instanceof Projectile pr && pr.getShooter() instanceof Player p2 ? p2 : null;
        if (p != null) {
            a.damage.merge(p.getUniqueId(), e.getFinalDamage(), Double::sum);
        }
    }

    @EventHandler
    public void onDeath(EntityDeathEvent e) {
        if (e.getEntity().getPersistentDataContainer().has(minionKey)) {
            e.getDrops().clear();
            e.setDroppedExp(0);
            return;
        }
        Active a = active.get(e.getEntity().getUniqueId());
        if (a == null) {
            return;
        }
        reward(a);
        end(a, true);
    }

    private void reward(Active a) {
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("jefes." + a.id);
        double total = a.damage.values().stream().mapToDouble(Double::doubleValue).sum();
        if (c == null || total <= 0) {
            return;
        }
        double money = c.getDouble("premio.dinero", 1000);
        UUID best = null;
        double bestDmg = 0;
        for (Map.Entry<UUID, Double> d : a.damage.entrySet()) {
            double share = d.getValue() / total;
            if (share < 0.05) {
                continue;
            }
            Player p = Bukkit.getPlayer(d.getKey());
            if (p != null) {
                double pay = Math.round(money * share * 100) / 100.0;
                pay = plugin.shop().pay(p, pay, "jefe", a.id);
                plugin.send(p, "boss-reward", "money", plugin.shop().money(pay), "percent", String.valueOf(Math.round(share * 100)));
                plugin.progress().seasonPoints(p, 10);
                giveEssences(p, c.getConfigurationSection("premio.esencias"));
            }
            if (d.getValue() > bestDmg) {
                bestDmg = d.getValue();
                best = d.getKey();
            }
        }
        ConfigurationSection keys = c.getConfigurationSection("premio.llaves");
        if (best != null && keys != null) {
            for (String crate : keys.getKeys(false)) {
                plugin.crates().giveKeys(best, crate, keys.getInt(crate));
            }
        }
        String name = c.getString("nombre", a.id);
        String top = best == null ? "?" : String.valueOf(Bukkit.getOfflinePlayer(best).getName());
        for (Player p : a.entity.getWorld().getPlayers()) {
            plugin.send(p, "boss-defeated", "boss", Botanic.MM.stripTags(name), "player", top);
        }
    }

    private void giveEssences(Player p, ConfigurationSection s) {
        if (s != null && plugin.items() != null) {
            for (String k : s.getKeys(false)) {
                plugin.items().giveEssence(p, k, s.getInt(k));
            }
        }
    }

    private void end(Active a, boolean defeated) {
        active.remove(a.entity.getUniqueId());
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.hideBossBar(a.bar);
        }
        // los esbirros que queden alrededor se van con el jefe
        if (a.entity.getWorld() != null) {
            for (Entity m : a.entity.getWorld().getNearbyEntities(a.entity.getLocation(), 32, 16, 32,
                    en -> en.getPersistentDataContainer().has(minionKey))) {
                m.remove();
            }
        }
        if (a.onEnd != null) {
            a.onEnd.accept(defeated);
        }
    }

    /** Jefe del mundo en el mundo de recursos, si hay suficientes jugadores. */
    void worldBoss() {
        World w = plugin.resources() == null ? null : plugin.resources().world();
        List<String> ids = plugin.getConfig().getStringList("jefe-mundo.jefes");
        if (w == null || ids.isEmpty() || Bukkit.getOnlinePlayers().size() < plugin.getConfig().getInt("jefe-mundo.minimo-jugadores", 3)) {
            return;
        }
        double r = Math.max(100, w.getWorldBorder().getSize() / 2 - 64) * 0.5;
        int x = (int) ThreadLocalRandom.current().nextDouble(-r, r);
        int z = (int) ThreadLocalRandom.current().nextDouble(-r, r);
        w.getChunkAtAsync(x >> 4, z >> 4).thenAccept(ch -> {
            Location l = w.getHighestBlockAt(x, z).getLocation().add(0.5, 1, 0.5);
            String id = ids.get(ThreadLocalRandom.current().nextInt(ids.size()));
            Active a = spawn(id, l, null);
            if (a != null) {
                String name = Botanic.MM.stripTags(plugin.getConfig().getString("jefes." + id + ".nombre", id));
                for (Player p : Bukkit.getOnlinePlayers()) {
                    plugin.send(p, "boss-world", "boss", name, "x", String.valueOf(x), "z", String.valueOf(z));
                }
            }
        });
    }

    /** Jefes y esbirros que quedaron de antes de un reinicio: se quitan al cargar. */
    @EventHandler
    public void onLoad(EntitiesLoadEvent e) {
        for (Entity en : e.getEntities()) {
            if ((isBoss(en) && !active.containsKey(en.getUniqueId())) || en.getPersistentDataContainer().has(minionKey)) {
                en.remove();
            }
        }
    }

    NamespacedKey minionKey() {
        return minionKey;
    }
}
