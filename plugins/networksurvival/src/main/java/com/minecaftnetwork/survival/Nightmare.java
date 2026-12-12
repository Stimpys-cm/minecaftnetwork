package com.minecaftnetwork.survival;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

/**
 * T4.4: Pesadilla I–V de las mazmorras. {@code /mazmorra entrar <id> <1-5>}: entrada más cara, enemigos con más vida y
 * daño, afijos que rotan cada semana (iguales para todos), castigo al morir (un % del dinero con tope, destruido) y
 * máximo de corridas con premio por semana. {@code /mazmorra ranking}: mejores marcas de la semana; el primero de la
 * semana pasada recibe un título. Las partidas se guardan en {@code dungeon_runs} (también las de Normal, que son el
 * requisito). Solo las mazmorras con {@code registro} (CUEVA_RAICES, PANTANO_SOMBRIO o FORTALEZA_HUESO) tienen Pesadilla.
 */
final class Nightmare implements Listener {

    static final String TITLE = "pesadilla:cazador_pesadillas";

    private final NetworkSurvival plugin;
    private BukkitTask weekly;

    Nightmare(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    private ConfigurationSection cfg() {
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("mazmorras.pesadilla");
        return c == null ? plugin.getConfig().createSection("mazmorras.pesadilla") : c;
    }

    private AsyncDb db() {
        return plugin.dataLayer() == null ? null : plugin.dataLayer().db();
    }

    boolean enabled() {
        return cfg().getBoolean("activado", true);
    }

    int maxLevel() {
        return Math.max(1, Math.min(5, cfg().getInt("niveles", 5)));
    }

    void start() {
        stop();
        // cada hora: si empezó semana nueva, el primero del ranking de la semana pasada recibe el título
        weekly = Bukkit.getScheduler().runTaskTimer(plugin, this::weeklyTitle, 20L * 60, 20L * 3600);
    }

    void stop() {
        if (weekly != null) {
            weekly.cancel();
            weekly = null;
        }
    }

    static String week() {
        return EssenceRules.isoWeek(LocalDate.now());
    }

    /** Nombre del registro de una mazmorra (columna dungeon_runs.dungeon) o null. */
    String registry(String dungeonId) {
        String r = plugin.getConfig().getString("mazmorras.lista." + dungeonId + ".registro", "");
        return switch (r.toUpperCase(Locale.ROOT)) {
            case "CUEVA_RAICES", "PANTANO_SOMBRIO", "FORTALEZA_HUESO" -> r.toUpperCase(Locale.ROOT);
            default -> null;
        };
    }

    // ---------------------------------------------------------------- reglas

    double cost(double base, int level) {
        return EconomyService.dollars(NightmareRules.entry(EconomyService.cents(base), level,
                cfg().getDouble("multiplicador-entrada", 2.0), cfg().getDouble("incremento-entrada-por-nivel", 0.25)));
    }

    double strength(int level) {
        return NightmareRules.strength(level, cfg().getDouble("vida-dano-nivel1", 0.80), cfg().getDouble("vida-dano-por-nivel", 0.20));
    }

    List<String> affixes(int level) {
        List<String> all = cfg().getStringList("afijos");
        int n = NightmareRules.affixCount(level, cfg().getInt("afijos-por-nivel.1-2", 1), cfg().getInt("afijos-por-nivel.3-4", 2),
                cfg().getInt("afijos-por-nivel.5", 3));
        return NightmareRules.affixes(all, week(), n);
    }

    String affixNames(List<String> list) {
        if (list.isEmpty()) {
            return "ninguno";
        }
        StringBuilder sb = new StringBuilder();
        for (String a : list) {
            if (!sb.isEmpty()) {
                sb.append(", ");
            }
            sb.append(cfg().getString("nombres-afijos." + a, a));
        }
        return sb.toString();
    }

    static String roman(int level) {
        return switch (level) {
            case 1 -> "I";
            case 2 -> "II";
            case 3 -> "III";
            case 4 -> "IV";
            case 5 -> "V";
            default -> String.valueOf(level);
        };
    }

    /** Requisitos para entrar en Pesadilla: Combate y haber ganado Normal de esa mazmorra. then corre en el hilo principal. */
    void check(Player p, String dungeonId, Runnable then) {
        String reg = registry(dungeonId);
        AsyncDb db = db();
        if (!enabled() || reg == null || db == null) {
            plugin.send(p, "nightmare-off");
            return;
        }
        int need = cfg().getInt("combate-minimo", 15);
        int has = plugin.progress().level(p, "combate");
        if (has < need) {
            plugin.send(p, "nightmare-skill", "level", String.valueOf(need), "have", String.valueOf(has));
            return;
        }
        UUID id = p.getUniqueId();
        db.onMain(db.query(c -> NightmareStore.clearedNormal(c, id, reg)), ok -> {
            if (!p.isOnline()) {
                return;
            }
            if (Boolean.TRUE.equals(ok)) {
                then.run();
            } else {
                plugin.send(p, "nightmare-normal-first");
            }
        }, "requisito de Pesadilla de " + p.getName());
    }

    /** Muerte en Pesadilla: se destruye un % del dinero, con tope. Devuelve los centavos quitados. */
    long punish(Player p, String dungeonId) {
        long wallet = EconomyService.cents(plugin.shop().balance(p));
        long cents = NightmareRules.deathPenalty(wallet, cfg().getDouble("muerte.porcentaje", 0.25),
                EconomyService.cents(cfg().getDouble("muerte.tope", 5000)));
        if (cents > 0 && plugin.shop().withdraw(p, EconomyService.dollars(cents), "pesadilla-muerte", dungeonId)) {
            plugin.send(p, "nightmare-death", "money", plugin.shop().money(EconomyService.dollars(cents)));
            return cents;
        }
        return 0;
    }

    /** Guarda la partida (Normal o Pesadilla) en dungeon_runs. */
    void record(Dungeons.Run r, boolean won) {
        String reg = registry(r.id);
        AsyncDb db = db();
        if (reg == null || db == null || r.began == 0 || r.deaths.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        var deaths = new java.util.HashMap<>(r.deaths);
        var lost = new java.util.HashMap<>(r.lost);
        String week = r.week;
        db.transaction(c -> NightmareStore.record(c, reg, r.level, week, r.began, now, won, deaths, lost))
                .exceptionally(err -> {
                    plugin.getLogger().warning("Mazmorras: no se pudo guardar la partida de " + r.id + ": " + AsyncDb.unwrap(err).getMessage());
                    return 0L;
                });
    }

    /** Victoria en Pesadilla: ¿le toca premio esta semana? then(true) en el hilo principal. */
    void claim(Player p, Consumer<Boolean> then) {
        AsyncDb db = db();
        if (db == null) {
            then.accept(false);
            return;
        }
        UUID id = p.getUniqueId();
        int cap = Math.max(0, cfg().getInt("max-corridas-con-premio", 12));
        db.onMain(db.transaction(c -> NightmareStore.claimReward(c, id, week(), cap)), ok -> then.accept(Boolean.TRUE.equals(ok)),
                "premio de Pesadilla de " + p.getName());
    }

    double rewardFactor(int level) {
        return level <= 0 ? 1.0 : 1.0 + cfg().getDouble("premio-por-nivel", 0.5) * level;
    }

    // ---------------------------------------------------------------- ranking

    void ranking(Player p) {
        AsyncDb db = db();
        if (db == null) {
            plugin.send(p, "nightmare-off");
            return;
        }
        String week = week();
        db.onMain(db.query(c -> NightmareStore.clears(c, week)), rows -> {
            List<NightmareRules.Clear> top = NightmareRules.rank(rows, 10);
            plugin.send(p, "nightmare-ranking-header", "week", week, "affixes", affixNames(affixes(maxLevel())));
            if (top.isEmpty()) {
                plugin.send(p, "nightmare-ranking-empty");
            }
            int pos = 1;
            for (NightmareRules.Clear c : top) {
                OfflinePlayer op = Bukkit.getOfflinePlayer(c.player());
                long s = c.millis() / 1000;
                plugin.send(p, "nightmare-ranking-line", "pos", String.valueOf(pos++), "player", op.getName() == null ? "?" : op.getName(),
                        "level", roman(c.level()), "time", (s / 60) + ":" + String.format("%02d", s % 60));
            }
        }, "ranking de Pesadilla");
    }

    private void weeklyTitle() {
        AsyncDb db = db();
        if (db == null || !cfg().getBoolean("ranking.activado", true)) {
            return;
        }
        LocalDate monday = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        String last = EssenceRules.isoWeek(monday.minusDays(7));
        long now = System.currentTimeMillis();
        db.onMain(db.transaction(c -> {
            if (!Jobs.claim(c, "pesadilla-ranking", monday.toEpochDay())) {
                return null;
            }
            List<NightmareRules.Clear> top = NightmareRules.rank(NightmareStore.clears(c, last), 1);
            if (top.isEmpty()) {
                return null;
            }
            NightmareStore.giveTitle(c, top.get(0).player(), TITLE, now);
            return top.get(0).player();
        }), winner -> {
            if (winner == null) {
                return;
            }
            String title = cfg().getString("ranking.titulo", "Cazador de Pesadillas");
            OfflinePlayer op = Bukkit.getOfflinePlayer(winner);
            Bukkit.broadcast(plugin.text("nightmare-champion", "player", op.getName() == null ? "?" : op.getName(), "title", title));
            Player online = op.getPlayer();
            if (online != null) {
                plugin.titles().award(online, TITLE, title);   // ya está guardado; esto refresca lo que ve
            }
        }, "título semanal de Pesadilla");
    }

    // ---------------------------------------------------------------- monstruos y afijos

    /** Al aparecer un monstruo o jefe de la partida: más vida y, con Furioso, más rápido y fuerte. */
    void buff(Dungeons.Run r, LivingEntity e) {
        if (r.level <= 0) {
            return;
        }
        AttributeInstance max = e.getAttribute(Attribute.MAX_HEALTH);
        if (max != null) {
            double hp = max.getBaseValue() * strength(r.level);
            max.setBaseValue(hp);
            e.setHealth(Math.min(hp, max.getValue()));
        }
        if (r.affixes.contains("FURIOSO")) {
            e.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, PotionEffect.INFINITE_DURATION, 0, false, false));
            e.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, PotionEffect.INFINITE_DURATION, 0, false, false));
        }
    }

    /** Monstruos por oleada con Enjambre. */
    int waveSize(Dungeons.Run r, int count) {
        return r.affixes.contains("ENJAMBRE") ? (int) Math.ceil(count * cfg().getDouble("enjambre-extra", 1.5)) : count;
    }

    /** Cada pocos segundos: Niebla oscurece a los jugadores. */
    void pulse(Dungeons.Run r, List<Player> players) {
        if (r.affixes.contains("NIEBLA")) {
            for (Player p : players) {
                p.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 100, 0, false, false));
            }
        }
    }

    private static Entity source(Entity damager) {
        if (damager instanceof Projectile pr && pr.getShooter() instanceof Entity shooter) {
            return shooter;
        }
        return damager;
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onDamage(EntityDamageByEntityEvent e) {
        Dungeons d = plugin.dungeons();
        if (d == null) {
            return;
        }
        Entity from = source(e.getDamager());
        if (e.getEntity() instanceof Player victim) {
            Dungeons.Run r = d.runOf(from);
            if (r == null || r.level <= 0) {
                return;
            }
            e.setDamage(e.getDamage() * strength(r.level));
            if (r.affixes.contains("VAMPIRICO") && from instanceof LivingEntity mob) {
                AttributeInstance max = mob.getAttribute(Attribute.MAX_HEALTH);
                if (max != null) {
                    mob.setHealth(Math.min(max.getValue(), mob.getHealth() + e.getDamage() * cfg().getDouble("vampirico-curacion", 0.3)));
                }
            }
            if (r.affixes.contains("RAICES_ATRAPANTES")) {
                victim.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 40, 1, false, true));
            }
        } else if (from instanceof Player attacker) {
            Dungeons.Run r = d.runOf(e.getEntity());
            if (r == null || r.level <= 0 || !r.affixes.contains("REFLEJO")) {
                return;
            }
            double back = e.getDamage() * cfg().getDouble("reflejo-porcentaje", 0.10);
            if (back > 0) {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (attacker.isOnline() && !attacker.isDead()) {
                        attacker.damage(back);
                    }
                });
            }
        }
    }

    @EventHandler
    public void onMobDeath(EntityDeathEvent e) {
        Dungeons d = plugin.dungeons();
        Dungeons.Run r = d == null ? null : d.runOf(e.getEntity());
        if (r == null || r.level <= 0 || !r.affixes.contains("EXPLOSIVO") || plugin.bosses().isBoss(e.getEntity())) {
            return;
        }
        var at = e.getEntity().getLocation();
        float power = (float) cfg().getDouble("explosivo-potencia", 1.5);
        Bukkit.getScheduler().runTaskLater(plugin, () -> at.getWorld().createExplosion(at, power, false, false), 20L);
    }
}
