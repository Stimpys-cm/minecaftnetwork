package com.minecaftnetwork.survival;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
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
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.time.Duration;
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
 *
 * <p>T4.5 Jefes del Mundo: rotan en orden, se anuncian unos minutos antes, piden un mínimo de personas distintas (las
 * cuentas alternas cuentan como una), la vida sube con los jugadores cerca y el premio va por escalones de daño
 * (top 1, top 2-3, participante con al menos el mínimo). Todas las habilidades se avisan antes con título y partículas.
 */
final class Bosses implements Listener {

    static final class Active {
        final String id;
        final LivingEntity entity;
        final BossBar bar;
        final Map<UUID, Double> damage = new HashMap<>();
        final long started = System.currentTimeMillis();
        Consumer<Boolean> onEnd;   // true = derrotado
        boolean world;             // jefe del mundo: premio por escalones
        boolean casting;           // avisando una habilidad
        int heads;                 // T5.8: cabezas (Wither de Raíces); cada una cae por separado
        int down;                  // cabezas ya derrotadas
        boolean shielded;          // protegido unos segundos tras perder una cabeza
        int phases = 1;            // T7.1: fases (jefes.<id>.fases); cada una con sus habilidades
        int phase;                 // fase actual (0 = la primera)
        boolean noReward;          // parte de la raid: la raid da el premio al final, sin botín propio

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
    private boolean announced;
    private int rotation;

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

    /** T7.1: la rotación de Jefes del Mundo sobrevive a los reinicios (server_jobs "jefe-rotacion"). */
    void loadRotation() {
        AsyncDb db = plugin.dataLayer() == null ? null : plugin.dataLayer().db();
        if (db == null) {
            return;
        }
        db.onMain(db.query(c -> {
            try (java.sql.PreparedStatement ps = c.prepareStatement("SELECT last_run FROM server_jobs WHERE name = 'jefe-rotacion'")) {
                try (java.sql.ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getLong(1) : -1L;
                }
            }
        }), r -> {
            if (r >= 0) {
                rotation = (int) (long) r;
            }
        }, "Rotación de jefes");
    }

    private void saveRotation() {
        AsyncDb db = plugin.dataLayer() == null ? null : plugin.dataLayer().db();
        if (db == null) {
            return;
        }
        long value = rotation;
        db.onMain(db.transaction(c -> {
            try (java.sql.PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO server_jobs (name, last_run) VALUES ('jefe-rotacion', ?) ON DUPLICATE KEY UPDATE last_run = VALUES(last_run)")) {
                ps.setLong(1, value);
                return ps.executeUpdate();
            }
        }), n -> { }, "Rotación de jefes");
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
        announced = false;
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
        if (e instanceof org.bukkit.entity.Boss vanilla && vanilla.getBossBar() != null) {
            vanilla.getBossBar().setVisible(false);   // T5.8: Wither con la barra del plugin, no la vanilla
        }
        BossBar bar = BossBar.bossBar(Botanic.MM.deserialize(name), 1f, BossBar.Color.GREEN, BossBar.Overlay.NOTCHED_10);
        Active a = new Active(id, e, bar);
        a.onEnd = onEnd;
        a.heads = Math.max(1, c.getInt("cabezas", 1));
        a.phases = Math.max(1, c.getList("fases", List.of()).size());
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
            float frac = (float) Math.max(0, Math.min(1, e.getHealth() / (max == null ? e.getHealth() : max.getValue())));
            a.bar.progress(frac);
            int ph = BossRules.phase(frac, a.phases, a.phase);
            if (ph > a.phase) {
                a.phase = ph;
                phaseChange(a);   // T7.1
            }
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
            if (!near.isEmpty() && e instanceof org.bukkit.entity.Warden wd) {
                // T5.8: el Warden busca por enojo; sin él se mete bajo tierra y desaparece
                Player t = e instanceof Mob m && m.getTarget() instanceof Player tp && near.contains(tp) ? tp
                        : near.get(ThreadLocalRandom.current().nextInt(near.size()));
                if (wd.getAnger(t) < 80) {
                    wd.setAnger(t, 100);
                }
            }
            if (!near.isEmpty() && !a.casting && ThreadLocalRandom.current().nextInt(3) == 0) {
                telegraph(a);
            }
        }
        long warn = (long) (plugin.getConfig().getDouble("jefe-mundo.anuncio-previo-minutos", 10) * 60_000L);
        if (!announced && warn > 0 && nextWorldBoss != Long.MAX_VALUE && now >= nextWorldBoss - warn) {
            announced = true;
            String id = nextWorldId();
            if (id != null && enoughPeople()) {
                String name = Botanic.MM.stripTags(plugin.getConfig().getString("jefes." + id + ".nombre", id));
                long min = Math.max(1, Math.round((nextWorldBoss - now) / 60_000d));
                for (Player p : Bukkit.getOnlinePlayers()) {
                    plugin.send(p, "boss-world-soon", "boss", name, "minutes", String.valueOf(min));
                }
            }
        }
        if (now >= nextWorldBoss) {
            scheduleWorldBoss();
            worldBoss();
        }
    }

    /** Habilidades de la fase actual (jefes.<id>.fases[fase]) o, sin fases, jefes.<id>.habilidades. */
    private List<String> abilities(Active a) {
        List<?> phases = plugin.getConfig().getList("jefes." + a.id + ".fases", List.of());
        if (a.phase < phases.size() && phases.get(a.phase) instanceof List<?> l) {
            List<String> out = new ArrayList<>();
            for (Object o : l) {
                out.add(String.valueOf(o));
            }
            return out;
        }
        return plugin.getConfig().getStringList("jefes." + a.id + ".habilidades");
    }

    /** T7.1: cambio de fase avisado con título, sonido y una ola de esbirros. */
    private void phaseChange(Active a) {
        Location l = a.entity.getLocation();
        Title t = Title.title(plugin.text("boss-phase", "phase", String.valueOf(a.phase + 1), "phases", String.valueOf(a.phases)),
                plugin.text("boss-phase-" + a.id + "-" + (a.phase + 1)),
                Title.Times.times(Duration.ofMillis(200), Duration.ofMillis(2000), Duration.ofMillis(400)));
        for (Player p : l.getWorld().getPlayers()) {
            if (p.getLocation().distanceSquared(l) < 48 * 48) {
                p.showTitle(t);
            }
        }
        l.getWorld().playSound(l, Sound.ENTITY_ENDER_DRAGON_GROWL, 1.2f, 0.7f);
        l.getWorld().spawnParticle(Particle.EXPLOSION_EMITTER, l.clone().add(0, 1, 0), 1);
        a.casting = false;
    }

    /**
     * T7.1: marca lugares en el suelo con partículas y, {@code delay} ticks después, golpea a quien siga a menos de
     * {@code radius} de una marca. Se esquiva moviéndose (igual en Java y Bedrock).
     */
    private void marked(LivingEntity e, List<Location> spots, Particle warn, double radius, long delay, Consumer<Player> hit) {
        for (Location s : spots) {
            for (int i = 0; i < 16; i++) {
                double ang = i * Math.PI / 8;
                s.getWorld().spawnParticle(warn, s.clone().add(Math.cos(ang) * radius, 0.15, Math.sin(ang) * radius), 1, 0, 0, 0, 0);
            }
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!e.isValid()) {
                return;
            }
            for (Player p : e.getWorld().getPlayers()) {
                for (Location s : spots) {
                    if (p.getWorld() == s.getWorld() && p.getLocation().distanceSquared(s) < radius * radius) {
                        hit.accept(p);
                        break;
                    }
                }
            }
        }, delay);
    }

    private static List<Location> feet(List<Player> near) {
        List<Location> out = new ArrayList<>();
        for (Player p : near) {
            out.add(p.getLocation());
        }
        return out;
    }

    /** Avisa la habilidad (título a los de cerca y partículas) y la lanza 1.5 s después. */
    private void telegraph(Active a) {
        List<String> list = abilities(a);
        if (list.isEmpty()) {
            return;
        }
        String ab = list.get(ThreadLocalRandom.current().nextInt(list.size()));
        Location l = a.entity.getLocation();
        a.casting = true;
        Title t = Title.title(plugin.text("boss-tell"), plugin.text("boss-tell-" + ab),
                Title.Times.times(Duration.ofMillis(100), Duration.ofMillis(1200), Duration.ofMillis(300)));
        for (Player p : l.getWorld().getPlayers()) {
            if (p.getLocation().distanceSquared(l) < 32 * 32) {
                p.showTitle(t);
            }
        }
        l.getWorld().spawnParticle(Particle.CRIT, l.clone().add(0, 0.2, 0), 60, 2, 0.1, 2, 0.05);
        l.getWorld().spawnParticle(Particle.ANGRY_VILLAGER, l.clone().add(0, 2, 0), 6, 0.6, 0.4, 0.6);
        l.getWorld().playSound(l, Sound.ENTITY_EVOKER_PREPARE_ATTACK, 1.2f, 0.8f);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            a.casting = false;
            if (!a.entity.isValid() || !active.containsKey(a.entity.getUniqueId())) {
                return;
            }
            Location now = a.entity.getLocation();
            List<Player> near = new ArrayList<>();
            for (Player p : now.getWorld().getPlayers()) {
                if (p.isValid() && p.getLocation().distanceSquared(now) < 48 * 48) {
                    near.add(p);
                }
            }
            if (!near.isEmpty()) {
                ability(a, near, ab);
            }
        }, 30L);
    }

    private void ability(Active a, List<Player> near, String ab) {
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
            case "raices" -> roots(e, near);   // T5.8
            // T7.1: mecánicas de los Jefes del Mundo (todas avisadas antes; no cambian bloques del mundo)
            case "muro-espinas" -> {
                // anillo de espinas de radio 7 durante 6 s: quien lo cruza o se queda encima recibe daño y lentitud
                Location c = l.clone();
                for (int t = 0; t < 12; t++) {
                    Bukkit.getScheduler().runTaskLater(plugin, () -> {
                        if (!e.isValid()) {
                            return;
                        }
                        for (int i = 0; i < 40; i++) {
                            double ang = i * Math.PI / 20;
                            w.spawnParticle(Particle.CRIT, c.clone().add(Math.cos(ang) * 7, 0.5, Math.sin(ang) * 7), 1, 0, 0.3, 0, 0);
                        }
                        for (Player p : w.getPlayers()) {
                            double d = Math.sqrt(Math.pow(p.getX() - c.getX(), 2) + Math.pow(p.getZ() - c.getZ(), 2));
                            if (Math.abs(d - 7) < 0.9 && Math.abs(p.getY() - c.getY()) < 3) {
                                p.damage(3, e);
                                p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 30, 1));
                            }
                        }
                    }, t * 10L);
                }
                w.playSound(l, Sound.BLOCK_SWEET_BERRY_BUSH_PLACE, 1.5f, 0.6f);
            }
            case "charcos-miel" -> marked(e, feet(near), Particle.DRIPPING_HONEY, 2.5, 30L, p -> {
                p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 120, 3));   // pegado a la miel
            });
            case "zanganos" -> {
                long alive = w.getNearbyEntities(l, 16, 8, 16, en -> en.getPersistentDataContainer().has(minionKey)).size();
                for (int i = 0; i < 4 && alive + i < 10; i++) {
                    Location s = l.clone().add(ThreadLocalRandom.current().nextDouble(-2, 2), 2, ThreadLocalRandom.current().nextDouble(-2, 2));
                    org.bukkit.entity.Bee bee = w.spawn(s, org.bukkit.entity.Bee.class);
                    bee.getPersistentDataContainer().set(minionKey, PersistentDataType.BYTE, (byte) 1);
                    bee.setPersistent(false);
                    bee.setAnger(400);
                    bee.setTarget(near.get(ThreadLocalRandom.current().nextInt(near.size())));
                }
                w.playSound(l, Sound.ENTITY_BEE_LOOP_AGGRESSIVE, 1.5f, 1f);
            }
            case "golpe-sismico" -> {
                // anillo que sale del jefe: quien esté en el suelo entre 3 y 10 bloques sale volando (saltar lo esquiva)
                w.playSound(l, Sound.ENTITY_IRON_GOLEM_ATTACK, 1.5f, 0.5f);
                for (int r = 3; r <= 10; r++) {
                    int radius = r;
                    Bukkit.getScheduler().runTaskLater(plugin, () -> {
                        for (int i = 0; i < 24; i++) {
                            double ang = i * Math.PI / 12;
                            w.spawnParticle(Particle.BLOCK, l.clone().add(Math.cos(ang) * radius, 0.2, Math.sin(ang) * radius), 2,
                                    0.1, 0.1, 0.1, Material.MOSS_BLOCK.createBlockData());
                        }
                        for (Player p : w.getPlayers()) {
                            double d = Math.sqrt(Math.pow(p.getX() - l.getX(), 2) + Math.pow(p.getZ() - l.getZ(), 2));
                            if (Math.abs(d - radius) < 0.8 && p.isOnGround()) {
                                p.damage(5, e);
                                p.setVelocity(p.getVelocity().setY(0.8));
                            }
                        }
                    }, (r - 3) * 2L);
                }
            }
            case "rocas" -> marked(e, feet(near), Particle.CRIT, 1.6, 30L, p -> {
                p.damage(7, e);
                p.getWorld().spawnParticle(Particle.BLOCK, p.getLocation().add(0, 1, 0), 30, 0.4, 0.6, 0.4, Material.MOSSY_COBBLESTONE.createBlockData());
                p.getWorld().playSound(p.getLocation(), Sound.BLOCK_STONE_BREAK, 1.2f, 0.6f);
            });
            case "lluvia-tridentes" -> {
                List<Location> spots = feet(near);
                marked(e, spots, Particle.SPLASH, 1.6, 30L, p -> p.damage(6, e));
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    for (Location s : spots) {
                        org.bukkit.entity.Trident tr = w.spawn(s.clone().add(0, 10, 0), org.bukkit.entity.Trident.class);
                        tr.setShooter(e);
                        tr.setPickupStatus(org.bukkit.entity.AbstractArrow.PickupStatus.DISALLOWED);
                        tr.setDamage(0);   // el daño ya lo hace la marca
                        tr.setVelocity(new Vector(0, -2.5, 0));
                        Bukkit.getScheduler().runTaskLater(plugin, tr::remove, 60L);
                    }
                }, 22L);
            }
            case "marea" -> {
                // la marea sube: 8 s de lentitud y el jefe arrastra hacia él a los de cerca (no se pone agua real)
                w.playSound(l, Sound.AMBIENT_UNDERWATER_ENTER, 2f, 0.6f);
                for (Player p : near) {
                    if (p.getLocation().distanceSquared(l) < 14 * 14) {
                        p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 160, 1));
                        p.setVelocity(l.toVector().subtract(p.getLocation().toVector()).normalize().multiply(0.9).setY(0.2));
                        w.spawnParticle(Particle.BUBBLE_COLUMN_UP, p.getLocation(), 30, 0.5, 1, 0.5, 0.1);
                    }
                }
            }
            case "pulso-sculk" -> {   // T5.8: Guardián Profundo
                w.spawnParticle(Particle.SCULK_SOUL, l.clone().add(0, 1, 0), 80, 4, 0.4, 4, 0.03);
                w.playSound(l, Sound.ENTITY_WARDEN_SONIC_BOOM, 1.5f, 0.8f);
                for (Player p : near) {
                    if (p.getLocation().distanceSquared(l) < 64) {
                        p.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 120, 0));
                        p.damage(6, e);
                        p.setVelocity(p.getLocation().toVector().subtract(l.toVector()).normalize().multiply(1.2).setY(0.5));
                    }
                }
            }
            default -> { }
        }
    }

    /**
     * T5.8: raíces que atrapan. Marca el suelo bajo cada jugador; 1.5 s después, quien siga en su marca queda casi
     * inmóvil 3 s y recibe un poco de daño. Se esquiva moviéndose.
     */
    void roots(LivingEntity e, List<Player> near) {
        List<Location> marks = new ArrayList<>();
        for (Player p : near) {
            Location m = p.getLocation();
            marks.add(m);
            m.getWorld().spawnParticle(Particle.BLOCK, m.clone().add(0, 0.1, 0), 40, 0.8, 0.05, 0.8, Material.ROOTED_DIRT.createBlockData());
        }
        e.getWorld().playSound(e.getLocation(), Sound.BLOCK_ROOTED_DIRT_BREAK, 1.5f, 0.6f);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            for (Player p : near) {
                for (Location m : marks) {
                    if (p.isValid() && p.getWorld() == m.getWorld() && p.getLocation().distanceSquared(m) < 2.25) {
                        p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 60, 6));
                        p.damage(4, e.isValid() ? e : null);
                        m.getWorld().spawnParticle(Particle.BLOCK, m.clone().add(0, 0.5, 0), 30, 0.4, 0.5, 0.4, Material.MANGROVE_ROOTS.createBlockData());
                        break;
                    }
                }
            }
        }, 30L);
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

    /**
     * T5.8: jefe con varias cabezas (Wither de Raíces). Cada cabeza es una parte de la vida: al bajar de ese tramo cae
     * esa cabeza, el jefe queda protegido 5 s y brotan raíces. El daño que la tumbó cuenta para el premio.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHeadDamage(org.bukkit.event.entity.EntityDamageEvent e) {
        Active a = active.get(e.getEntity().getUniqueId());
        if (a == null || a.heads <= 1 || a.down >= a.heads - 1) {
            return;
        }
        if (a.shielded) {
            e.setCancelled(true);
            return;
        }
        AttributeInstance max = a.entity.getAttribute(Attribute.MAX_HEALTH);
        double floor = RemixRules.headThreshold(max == null ? a.entity.getHealth() : max.getValue(), a.heads, a.down);
        double hp = a.entity.getHealth();
        if (hp - e.getFinalDamage() > floor) {
            return;
        }
        e.setCancelled(true);
        if (e instanceof EntityDamageByEntityEvent by) {
            Entity d = by.getDamager();
            Player p = d instanceof Player pl ? pl : d instanceof Projectile pr && pr.getShooter() instanceof Player p2 ? p2 : null;
            if (p != null) {
                a.damage.merge(p.getUniqueId(), Math.max(0, hp - floor), Double::sum);
            }
        }
        a.entity.setHealth(Math.max(1, floor));
        a.down++;
        a.shielded = true;
        Location l = a.entity.getLocation();
        l.getWorld().playSound(l, Sound.ENTITY_WITHER_HURT, 2f, 0.5f);
        l.getWorld().spawnParticle(Particle.EXPLOSION_EMITTER, l.clone().add(0, 1, 0), 1);
        List<Player> near = new ArrayList<>();
        for (Player p : l.getWorld().getPlayers()) {
            if (p.getLocation().distanceSquared(l) < 48 * 48) {
                near.add(p);
                plugin.send(p, "boss-head-down", "down", String.valueOf(a.down), "heads", String.valueOf(a.heads));
            }
        }
        if (!near.isEmpty()) {
            roots(a.entity, near);
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> a.shielded = false, 100L);
    }

    /** T5.8: los jefes (y las calaveras del Wither) no rompen bloques. */
    @EventHandler(ignoreCancelled = true)
    public void onExplode(org.bukkit.event.entity.EntityExplodeEvent e) {
        Entity en = e.getEntity();
        if (isBoss(en) || (en instanceof Projectile pr && pr.getShooter() instanceof Entity s && isBoss(s))) {
            e.blockList().clear();
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onChangeBlock(org.bukkit.event.entity.EntityChangeBlockEvent e) {
        if (isBoss(e.getEntity())) {
            e.setCancelled(true);
        }
    }

    /** Los jefes no arden con el sol (ahogado, zombis); el fuego de jugadores y bloques sí los quema. */
    @EventHandler(ignoreCancelled = true)
    public void onSun(EntityCombustEvent e) {
        if (e.getClass() == EntityCombustEvent.class && active.containsKey(e.getEntity().getUniqueId())) {
            e.setCancelled(true);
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
        if (a.noReward) {
            e.getDrops().clear();
            e.setDroppedExp(0);
        } else {
            reward(a);
            relicRolls(a);
        }
        end(a, true);
    }

    /** Reliquias: cada quien que hizo al menos el 5 % del daño tira una vez (fuera de mazmorras, que tiran las suyas). */
    private void relicRolls(Active a) {
        if (plugin.relics() == null || (plugin.dungeons() != null && plugin.dungeons().isDungeonWorld(a.entity.getWorld()))) {
            return;
        }
        double total = a.damage.values().stream().mapToDouble(Double::doubleValue).sum();
        for (Map.Entry<UUID, Double> d : a.damage.entrySet()) {
            Player p = Bukkit.getPlayer(d.getKey());
            if (p != null && total > 0 && d.getValue() / total >= 0.05) {
                plugin.relics().roll(p, "jefe", 0);
            }
        }
    }

    private void reward(Active a) {
        if (a.world && plugin.getConfig().isConfigurationSection("jefe-mundo.recompensas")) {
            worldReward(a);
            return;
        }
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

    /** T4.5: premio por escalones de daño. Quien no llega a contribucion-minima no recibe nada. */
    private void worldReward(Active a) {
        double min = plugin.getConfig().getDouble("jefe-mundo.contribucion-minima", 0.03);
        Map<UUID, BossRules.Tier> tiers = BossRules.tiers(a.damage, min);
        double total = a.damage.values().stream().mapToDouble(d -> Math.max(0, d)).sum();
        UUID best = null;
        for (Map.Entry<UUID, BossRules.Tier> t : tiers.entrySet()) {
            if (t.getValue() == BossRules.Tier.TOP1) {
                best = t.getKey();
            }
            String key = switch (t.getValue()) {
                case TOP1 -> "top1";
                case TOP2_3 -> "top2-3";
                case PARTICIPANT -> "participante";
            };
            ConfigurationSection r = plugin.getConfig().getConfigurationSection("jefe-mundo.recompensas." + key);
            Player p = Bukkit.getPlayer(t.getKey());
            if (r == null || p == null) {
                continue;   // desconectado: se queda sin premio (igual que antes)
            }
            double pay = plugin.shop().pay(p, r.getDouble("dinero", 0), "jefe", a.id + " " + key);
            String percent = String.valueOf(Math.round(a.damage.getOrDefault(t.getKey(), 0d) / total * 100));
            plugin.send(p, "boss-world-reward", "money", plugin.shop().money(pay), "percent", percent,
                    "tier", plugin.getConfig().getString("jefe-mundo.nombres-escalon." + key, key));
            plugin.progress().seasonPoints(p, t.getValue() == BossRules.Tier.PARTICIPANT ? 10 : 20);
            if (plugin.pass() != null) {
                plugin.pass().xp(p, "jefe-mundo");   // T5.6
            }
            giveEssences(p, r.getConfigurationSection("esencias"));
            ConfigurationSection keys = r.getConfigurationSection("llaves");
            if (keys != null) {
                for (String crate : keys.getKeys(false)) {
                    plugin.crates().giveKeys(t.getKey(), crate, keys.getInt(crate));
                }
            }
        }
        for (Map.Entry<UUID, Double> d : a.damage.entrySet()) {
            Player p = Bukkit.getPlayer(d.getKey());
            if (p != null && !tiers.containsKey(d.getKey())) {
                plugin.send(p, "boss-world-too-little", "percent", String.valueOf(Math.round(min * 100)));
            }
        }
        String name = Botanic.MM.stripTags(plugin.getConfig().getString("jefes." + a.id + ".nombre", a.id));
        String top = best == null ? "?" : String.valueOf(Bukkit.getOfflinePlayer(best).getName());
        for (Player p : Bukkit.getOnlinePlayers()) {
            plugin.send(p, "boss-defeated", "boss", name, "player", top);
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

    /** El siguiente de la rotación (jefe-mundo.jefes en orden), o null si la lista está vacía. */
    private String nextWorldId() {
        List<String> ids = plugin.getConfig().getStringList("jefe-mundo.jefes");
        return ids.isEmpty() ? null : ids.get(Math.floorMod(rotation, ids.size()));
    }

    /** Personas distintas conectadas: dos cuentas que parecen la misma persona (AntiAlt) cuentan una vez. */
    int uniquePeople() {
        List<Player> online = new ArrayList<>(Bukkit.getOnlinePlayers());
        AntiAlt alt = plugin.antiAlt();
        int n = 0;
        outer:
        for (int i = 0; i < online.size(); i++) {
            for (int j = 0; j < i && alt != null; j++) {
                if (alt.samePerson(online.get(i), online.get(j))) {
                    continue outer;
                }
            }
            n++;
        }
        return n;
    }

    private boolean enoughPeople() {
        return uniquePeople() >= plugin.getConfig().getInt("jefe-mundo.minimo-jugadores", 4);
    }

    /** Jefe del mundo en el mundo de recursos, si hay suficientes personas distintas. Sigue la rotación. */
    void worldBoss() {
        worldBoss(false);
    }

    /** force = /ns jefe mundo: sin mínimo de personas. Devuelve el id que va a aparecer, o null si no se pudo. */
    String worldBoss(boolean force) {
        World w = plugin.resources() == null ? null : plugin.resources().world();
        List<String> ids = plugin.getConfig().getStringList("jefe-mundo.jefes");
        if (w == null || ids.isEmpty() || (!force && !enoughPeople())) {
            return null;
        }
        String id = nextWorldId();
        rotation = BossRules.next(Math.floorMod(rotation, ids.size()), ids.size());
        saveRotation();
        double r = Math.max(100, w.getWorldBorder().getSize() / 2 - 64) * 0.5;
        int x = (int) ThreadLocalRandom.current().nextDouble(-r, r);
        int z = (int) ThreadLocalRandom.current().nextDouble(-r, r);
        w.getChunkAtAsync(x >> 4, z >> 4).thenAccept(ch -> {
            Location l = w.getHighestBlockAt(x, z).getLocation().add(0.5, 1, 0.5);
            Active a = spawn(id, l, null);
            if (a != null) {
                a.world = true;
                scaleHealth(a, uniquePeople());
                String name = Botanic.MM.stripTags(plugin.getConfig().getString("jefes." + id + ".nombre", id));
                for (Player p : Bukkit.getOnlinePlayers()) {
                    plugin.send(p, "boss-world", "boss", name, "x", String.valueOf(x), "z", String.valueOf(z));
                }
            }
        });
        return id;
    }

    /** T4.5: vida = base × (1 + vida-por-jugador × (personas − 1)). */
    private void scaleHealth(Active a, int people) {
        scaleHealth(a, people, plugin.getConfig().getDouble("jefe-mundo.vida-por-jugador", 0.12));
    }

    void scaleHealth(Active a, int people, double perPlayer) {
        AttributeInstance max = a.entity.getAttribute(Attribute.MAX_HEALTH);
        if (max == null) {
            return;
        }
        double hp = BossRules.health(max.getBaseValue(), people, perPlayer);
        max.setBaseValue(hp);
        a.entity.setHealth(Math.min(hp, max.getValue()));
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
