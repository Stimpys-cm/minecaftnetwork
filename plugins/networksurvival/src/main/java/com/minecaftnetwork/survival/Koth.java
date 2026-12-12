package com.minecaftnetwork.survival;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

/**
 * T4.6: KOTH en el mundo de recursos. Cada {@code koth.intervalo-horas} (con {@code jugadores-minimos} conectados) aparece
 * una zona en un punto al azar; quien se queda solo (con su ciudad, su clan o solo) {@code segundos-captura} dentro del
 * círculo de captura la gana. Dos bandos dentro = disputada (se congela). Dura como mucho {@code duracion-minutos}.
 * Dentro de la zona no funcionan los accesorios de movimiento ni las élitras. Premios desde {@code koth.recompensas};
 * la ciudad del capturador recibe en su tesorería un 20 % extra de lo que él cobró y el KOTH cuenta para su prestigio
 * semanal. El combate y la desconexión en combate ya los maneja {@link CombatTag}; en el mundo de recursos se pierde el
 * inventario al morir.
 */
final class Koth implements Listener, TabExecutor {

    private static final Set<PotionEffectType> MOVEMENT = Set.of(PotionEffectType.SPEED, PotionEffectType.JUMP_BOOST,
            PotionEffectType.DOLPHINS_GRACE);

    private final NetworkSurvival plugin;
    private BukkitTask task;
    private long lastStart = System.currentTimeMillis();

    // partida en curso (null = ninguna)
    private Location center;
    private long started;
    private KothRules.State state = KothRules.State.EMPTY;
    private final Map<UUID, Integer> zoneSeconds = new HashMap<>();
    private final Map<UUID, Integer> captureSeconds = new HashMap<>();
    private final Set<UUID> inZone = new HashSet<>();
    private BossBar bar;

    Koth(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    private ConfigurationSection cfg() {
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("koth");
        return c == null ? plugin.getConfig().createSection("koth") : c;
    }

    boolean enabled() {
        return cfg().getBoolean("activado", true);
    }

    void start() {
        stop();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 40L, 40L);
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        if (center != null) {
            end(null, true);
        }
    }

    boolean running() {
        return center != null;
    }

    /** ¿Está dentro de la zona del KOTH? (los accesorios de movimiento no funcionan) */
    boolean inZone(Player p) {
        return inZone.contains(p.getUniqueId());
    }

    private int zoneRadius() {
        return Math.max(10, cfg().getInt("radio-zona", 50));
    }

    private int captureRadius() {
        return Math.max(2, cfg().getInt("radio-captura", 6));
    }

    // ---------------------------------------------------------------- inicio y fin

    /** Empieza un KOTH. force: sin mínimo de jugadores. Devuelve null si se pudo, o el motivo. */
    String begin(boolean force) {
        if (center != null) {
            return "ya hay un KOTH en curso";
        }
        World w = plugin.resources() == null ? null : plugin.resources().world();
        if (w == null) {
            return "no hay mundo de recursos";
        }
        int min = cfg().getInt("jugadores-minimos", 4);
        if (!force && Bukkit.getOnlinePlayers().size() < min) {
            return "faltan jugadores (" + min + ")";
        }
        int near = Math.max(0, cfg().getInt("distancia-centro.min", 300));
        int far = Math.max(near + 1, Math.min(cfg().getInt("distancia-centro.max", 1500), (int) (w.getWorldBorder().getSize() / 2) - zoneRadius()));
        double angle = ThreadLocalRandom.current().nextDouble(Math.PI * 2);
        int dist = ThreadLocalRandom.current().nextInt(near, Math.max(near + 1, far));
        int x = (int) (w.getWorldBorder().getCenter().getX() + Math.cos(angle) * dist);
        int z = (int) (w.getWorldBorder().getCenter().getZ() + Math.sin(angle) * dist);
        lastStart = System.currentTimeMillis();
        // la altura se lee con el chunk cargado (sin bloquear el hilo principal)
        w.getChunkAtAsync(x >> 4, z >> 4).thenAccept(chunk -> {
            if (center != null) {
                return;
            }
            int y = w.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES) + 1;
            center = new Location(w, x + 0.5, y, z + 0.5);
            started = System.currentTimeMillis();
            state = KothRules.State.EMPTY;
            zoneSeconds.clear();
            captureSeconds.clear();
            bar = BossBar.bossBar(plugin.text("koth-bar-free"), 0f, BossBar.Color.RED, BossBar.Overlay.PROGRESS);
            Bukkit.broadcast(plugin.text("koth-start", "x", String.valueOf(x), "y", String.valueOf(y), "z", String.valueOf(z),
                    "minutes", String.valueOf(cfg().getInt("duracion-minutos", 20)), "seconds", String.valueOf(cfg().getInt("segundos-captura", 180))));
        });
        return null;
    }

    /** Termina el KOTH. winner null = sin ganador. quiet: apagado del servidor. */
    private void end(UUID winner, boolean quiet) {
        Location c = center;
        center = null;
        for (UUID id : inZone) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && bar != null) {
                p.hideBossBar(bar);
            }
        }
        inZone.clear();
        bar = null;
        if (c == null) {
            return;
        }
        long now = System.currentTimeMillis();
        Map<UUID, Integer> zone = new HashMap<>(zoneSeconds);
        String side = state.holder();
        Player captor = winner == null ? null : Bukkit.getPlayer(winner);
        CityLands.CityInfo city = winner == null || plugin.cityLands() == null ? null : plugin.cityLands().cityOf(winner);
        Clans.Clan clan = winner == null || plugin.clans() == null ? null : plugin.clans().clanOf(winner);
        long week = plugin.cityPrestige() == null ? 0 : plugin.cityPrestige().week();
        long begun = started;
        AsyncDb db = plugin.dataLayer() == null ? null : plugin.dataLayer().db();
        if (quiet) {
            if (db != null) {
                db.transaction(cn -> {
                    KothStore.record(cn, begun, now, null, null, null, week);
                    return true;
                });
            }
            return;
        }
        if (captor == null) {
            Bukkit.broadcast(plugin.text("koth-end-none"));
            if (db != null) {
                db.transaction(cn -> {
                    KothStore.record(cn, begun, now, null, null, null, week);
                    return true;
                });
            }
            return;
        }
        ConfigurationSection r = cfg().getConfigurationSection("recompensas");
        double paid = give(captor, r == null ? null : r.getConfigurationSection("capturador"));
        long share = KothRules.cityShare(EconomyService.cents(paid), cfg().getDouble("tesoreria-ciudad", 0.20));
        Bukkit.broadcast(plugin.text("koth-won", "player", captor.getName(), "side", sideName(side)));
        // participantes: polvo; su bando: probabilidad de estrella
        int minSecs = r == null ? 120 : r.getInt("participacion-minima-segundos", 120);
        double starProb = r == null ? 0.30 : r.getDouble("bando-ganador.estrella-prob", 0.30);
        for (UUID id : KothRules.participants(zone, minSecs)) {
            Player p = Bukkit.getPlayer(id);
            if (p == null) {
                continue;
            }
            if (!id.equals(winner)) {
                give(p, r == null ? null : r.getConfigurationSection("participante"));
                if (side != null && side.equals(sideOf(p)) && ThreadLocalRandom.current().nextDouble() < starProb) {
                    plugin.items().giveEssence(p, "estrella", 1);
                    plugin.send(p, "koth-side-star");
                }
            }
        }
        if (db != null) {
            Integer cityId = city == null ? null : city.id();
            Integer clanId = clan == null ? null : clan.id;
            UUID who = winner;
            String name = captor.getName();
            db.transaction(cn -> {
                KothStore.record(cn, begun, now, who, clanId, cityId, week);
                if (cityId != null && share > 0) {
                    CityPlots.treasury(cn, cityId, share);
                    FoundationStore.audit(cn, cityId, who, "KOTH", null, name + " capturó el KOTH: +" + EconomyService.dollars(share)
                            + " a la tesorería", now);
                }
                return true;
            }).whenComplete((ok, err) -> {
                if (err != null) {
                    plugin.getLogger().warning("KOTH: no se pudo guardar el resultado: " + AsyncDb.unwrap(err).getMessage());
                } else if (cityId != null && share > 0) {
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        if (plugin.cityLands() != null) {
                            plugin.cityLands().reload();   // la tesorería nueva se ve en /ciudad info
                        }
                        Player p = Bukkit.getPlayer(who);
                        if (p != null) {
                            plugin.send(p, "koth-city", "money", plugin.shop().money(EconomyService.dollars(share)));
                        }
                    });
                }
            });
        }
    }

    /** Da un premio (dinero, esencias, llaves). Devuelve el dinero que se pagó de verdad. */
    private double give(Player p, ConfigurationSection c) {
        if (c == null) {
            return 0;
        }
        double paid = 0;
        double money = c.getDouble("dinero", 0);
        if (money > 0) {
            paid = plugin.shop().pay(p, money, "koth", "premio");
        }
        ConfigurationSection ess = c.getConfigurationSection("esencias");
        if (ess != null) {
            for (String k : ess.getKeys(false)) {
                plugin.items().giveEssence(p, k, ess.getInt(k));
            }
        }
        ConfigurationSection keys = c.getConfigurationSection("llaves");
        if (keys != null) {
            for (String crate : keys.getKeys(false)) {
                plugin.crates().giveKeys(p.getUniqueId(), crate, keys.getInt(crate));
            }
        }
        plugin.send(p, "koth-reward", "money", plugin.shop().money(paid));
        if (plugin.pass() != null) {
            plugin.pass().xp(p, "koth");   // T5.6
        }
        return paid;
    }

    // ---------------------------------------------------------------- cada 2 segundos

    private String sideOf(Player p) {
        CityLands.CityInfo city = plugin.cityLands() == null ? null : plugin.cityLands().cityOf(p.getUniqueId());
        Clans.Clan clan = plugin.clans() == null ? null : plugin.clans().clanOf(p.getUniqueId());
        return KothRules.side(city == null ? null : city.id(), clan == null ? null : clan.id, p.getUniqueId());
    }

    private String sideName(String side) {
        if (side == null) {
            return "?";
        }
        String[] parts = side.split(":", 2);
        try {
            return switch (parts[0]) {
                case "ciudad" -> {
                    CityLands.CityInfo c = plugin.cityLands() == null ? null : plugin.cityLands().city(Integer.parseInt(parts[1]));
                    yield c == null ? "una ciudad" : "la ciudad " + c.name();
                }
                case "clan" -> "un clan";
                default -> {
                    String n = Bukkit.getOfflinePlayer(UUID.fromString(parts[1])).getName();
                    yield n == null ? "?" : n;
                }
            };
        } catch (RuntimeException e) {
            return "?";
        }
    }

    private void tick() {
        if (center == null) {
            long every = (long) (Math.max(0.25, cfg().getDouble("intervalo-horas", 3)) * 3_600_000L);
            if (enabled() && KothRules.due(lastStart, every, System.currentTimeMillis())) {
                lastStart = System.currentTimeMillis();   // aunque falten jugadores: se vuelve a intentar en el próximo intervalo
                begin(false);
            }
            return;
        }
        if (!center.isWorldLoaded() || center.getWorld() == null) {
            end(null, false);
            return;
        }
        long now = System.currentTimeMillis();
        int zr = zoneRadius();
        int cr = captureRadius();
        Set<String> sides = new HashSet<>();
        Set<UUID> nowIn = new HashSet<>();
        List<Player> capturing = new ArrayList<>();
        for (Player p : center.getWorld().getPlayers()) {
            if (p.isDead() || p.getGameMode() == GameMode.SPECTATOR || p.getGameMode() == GameMode.CREATIVE) {
                continue;
            }
            Location at = p.getLocation();
            double dx = at.getX() - center.getX();
            double dz = at.getZ() - center.getZ();
            double d2 = dx * dx + dz * dz;
            if (d2 > (double) zr * zr) {
                continue;
            }
            nowIn.add(p.getUniqueId());
            boolean afk = plugin.antiAlt() != null && plugin.antiAlt().isAfk(p);
            if (!afk) {
                zoneSeconds.merge(p.getUniqueId(), 2, Integer::sum);
            }
            if (!afk && d2 <= (double) cr * cr && Math.abs(at.getY() - center.getY()) <= 8) {
                sides.add(sideOf(p));
                capturing.add(p);
                captureSeconds.merge(p.getUniqueId(), 2, Integer::sum);
            }
        }
        // entrar y salir de la zona: barra y accesorios de movimiento
        for (UUID id : new ArrayList<>(inZone)) {
            if (!nowIn.contains(id)) {
                inZone.remove(id);
                Player p = Bukkit.getPlayer(id);
                if (p != null) {
                    p.hideBossBar(bar);
                }
            }
        }
        for (UUID id : nowIn) {
            Player p = Bukkit.getPlayer(id);
            if (p == null) {
                continue;
            }
            if (inZone.add(id)) {
                p.showBossBar(bar);
                plugin.send(p, "koth-enter");
            }
            for (PotionEffectType t : MOVEMENT) {
                PotionEffect e = p.getPotionEffect(t);
                if (e != null && e.isAmbient()) {   // los accesorios dan efectos "ambient"; las pociones bebidas no
                    p.removePotionEffect(t);
                }
            }
            if (p.isGliding()) {
                p.setGliding(false);
            }
        }
        state = KothRules.step(state, sides, 2);
        double need = Math.max(10, cfg().getInt("segundos-captura", 180));
        bar.progress((float) Math.max(0, Math.min(1, state.seconds() / need)));
        bar.name(sides.size() > 1 ? plugin.text("koth-bar-contested")
                : state.holder() == null ? plugin.text("koth-bar-free")
                : plugin.text("koth-bar-held", "side", sideName(state.holder()), "seconds", String.valueOf((int) Math.max(0, need - state.seconds()))));
        drawRing(cr);
        if (KothRules.captured(state, need)) {
            UUID captor = null;
            int best = -1;
            for (Player p : capturing) {
                if (sideOf(p).equals(state.holder()) && captureSeconds.getOrDefault(p.getUniqueId(), 0) > best) {
                    best = captureSeconds.getOrDefault(p.getUniqueId(), 0);
                    captor = p.getUniqueId();
                }
            }
            end(captor, false);
            return;
        }
        if (now - started >= Math.max(1, cfg().getInt("duracion-minutos", 20)) * 60_000L) {
            end(null, false);
        }
    }

    private void drawRing(int r) {
        World w = center.getWorld();
        for (int i = 0; i < 32; i++) {
            double a = Math.PI * 2 * i / 32;
            w.spawnParticle(Particle.FLAME, center.getX() + Math.cos(a) * r, center.getY() + 0.2, center.getZ() + Math.sin(a) * r, 1, 0, 0, 0, 0);
        }
        w.spawnParticle(Particle.END_ROD, center.getX(), center.getY() + 2, center.getZ(), 6, 0.2, 1.5, 0.2, 0.01);
    }

    @EventHandler(ignoreCancelled = true)
    public void onGlide(EntityToggleGlideEvent e) {
        if (e.isGliding() && e.getEntity() instanceof Player p && inZone(p)) {
            e.setCancelled(true);
        }
    }

    // ---------------------------------------------------------------- /koth

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (center == null) {
            long every = (long) (Math.max(0.25, cfg().getDouble("intervalo-horas", 3)) * 3_600_000L);
            long left = Math.max(0, lastStart + every - System.currentTimeMillis());
            plugin.send(sender, enabled() ? "koth-none" : "koth-off", "minutes", String.valueOf((left + 59_999) / 60_000));
            return true;
        }
        long left = Math.max(0, started + cfg().getInt("duracion-minutos", 20) * 60_000L - System.currentTimeMillis());
        plugin.send(sender, "koth-status", "x", String.valueOf(center.getBlockX()), "y", String.valueOf(center.getBlockY()),
                "z", String.valueOf(center.getBlockZ()), "side", state.holder() == null ? "nadie" : sideName(state.holder()),
                "minutes", String.valueOf((left + 59_999) / 60_000));
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return List.of();
    }
}
