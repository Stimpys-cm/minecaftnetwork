package com.minecaftnetwork.survival;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Shulker;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

/**
 * Grietas de la Marchitez (T4.2). Zonas de {@code grietas.radio} bloques que salen solas en zonas salvajes del Mundo
 * de Recursos y del principal (nunca en ciudades, terrenos de GriefPrevention ni cerca del spawn; ver
 * {@link RiftRules}). Con jugadores cerca salen oleadas de mobs vanilla con equipo; al terminar las oleadas, el Corazón
 * (un shulker quieto, con modelo si hay BetterModel) se puede romper. Si nadie la limpia, sube de nivel cada 2 h.
 * Premio repartido por daño hecho: esencias, Polvo Estelar y, a veces, una página de la Bitácora. /grietas las lista.
 * Viven en memoria: al reiniciar se cierran y se quitan sus mobs.
 */
final class Rifts implements Listener, TabExecutor {

    private static final class Rift {
        final int id;
        final Location center;
        final long created;
        final int startLevel;
        int wavesDone;
        long nextWave;
        UUID heart;
        final java.util.Set<UUID> mobs = new java.util.HashSet<>();
        final Map<UUID, Double> damage = new HashMap<>();
        final BossBar bar = BossBar.bossBar(net.kyori.adventure.text.Component.empty(), 1f, BossBar.Color.PURPLE, BossBar.Overlay.PROGRESS);
        final java.util.Set<UUID> viewers = new java.util.HashSet<>();

        Rift(int id, Location center, long created, int startLevel) {
            this.id = id;
            this.center = center;
            this.created = created;
            this.startLevel = startLevel;
        }
    }

    private final NetworkSurvival plugin;
    private final NamespacedKey key;
    private final Map<Integer, Rift> rifts = new LinkedHashMap<>();
    private int nextId = 1;
    private BukkitTask tick;
    private BukkitTask spawner;
    private boolean searching;

    Rifts(NetworkSurvival plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "grieta");
    }

    private ConfigurationSection cfg() {
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("grietas");
        return c == null ? plugin.getConfig().createSection("grietas") : c;
    }

    private boolean enabled() {
        return cfg().getBoolean("activo", true);
    }

    private int radius() {
        return Math.max(8, cfg().getInt("radio", 24));
    }

    private int maxLevel() {
        return Math.max(1, cfg().getInt("nivel-maximo", 5));
    }

    void start() {
        // restos de una grieta de antes del reinicio: fuera
        for (World w : Bukkit.getWorlds()) {
            for (Entity e : w.getEntities()) {
                if (e.getPersistentDataContainer().has(key)) {
                    e.remove();
                }
            }
        }
        tick = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 40L, 40L);
        long every = Math.max(1, cfg().getLong("minutos-entre-intentos", 10)) * 1200L;
        spawner = Bukkit.getScheduler().runTaskTimer(plugin, this::trySpawn, every, every);
    }

    void stop() {
        if (tick != null) {
            tick.cancel();
        }
        if (spawner != null) {
            spawner.cancel();
        }
        for (Rift r : List.copyOf(rifts.values())) {
            close(r, false);
        }
    }

    int level(Rift r) {
        return RiftRules.level(r.startLevel, r.created, System.currentTimeMillis(),
                Math.max(1, cfg().getLong("crecer-cada-minutos", 120)) * 60_000L, maxLevel());
    }

    private int waves(Rift r) {
        return Math.max(1, cfg().getInt("oleadas-base", 2)) + level(r);
    }

    // ------------------------------------------------------------------ aparecer

    private List<String> worlds() {
        List<String> w = new ArrayList<>(cfg().getStringList("mundos"));
        if (w.isEmpty()) {
            w.add(plugin.resources() != null ? plugin.resources().worldName() : "recursos");
            w.add(Bukkit.getWorlds().getFirst().getName());
        }
        return w;
    }

    private List<RiftRules.Center> centers() {
        List<RiftRules.Center> out = new ArrayList<>();
        for (Rift r : rifts.values()) {
            out.add(new RiftRules.Center(r.center.getWorld().getName(), r.center.getBlockX(), r.center.getBlockZ()));
        }
        return out;
    }

    /** Cada pocos minutos: si hay menos de las que tocan, busca un sitio (carga el chunk sin frenar el servidor). */
    private void trySpawn() {
        int max = (int) Math.round(cfg().getInt("maximo-activas", 3) * plugin.events().multiplier("grietas"));   // T5.3: Noche de Grietas
        if (!enabled() || searching || rifts.size() >= max || Bukkit.getOnlinePlayers().isEmpty()) {
            return;
        }
        List<String> ws = worlds();
        World w = Bukkit.getWorld(ws.get(ThreadLocalRandom.current().nextInt(ws.size())));
        if (w == null) {
            return;
        }
        int border = (int) Math.min(cfg().getInt("radio-busqueda", 3000), w.getWorldBorder().getSize() / 2 - radius() - 16);
        if (border < 600) {
            return;
        }
        int x = ThreadLocalRandom.current().nextInt(-border, border + 1);
        int z = ThreadLocalRandom.current().nextInt(-border, border + 1);
        searching = true;
        w.getChunkAtAsync(x >> 4, z >> 4).whenComplete((chunk, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            searching = false;
            if (err == null && chunk != null) {
                place(w, x, z, false, null);
            }
        }));
    }

    /** T5.7: dónde hay Grietas activas (para el mapa web). */
    List<Location> activeCenters() {
        List<Location> out = new ArrayList<>();
        for (Rift r : rifts.values()) {
            out.add(r.center.clone());
        }
        return out;
    }

    /** T5.3: un intento extra (Noche de Grietas). */
    void tryExtra() {
        trySpawn();
    }

    /** Valida y crea. force: un admin la pide (igual se valida). */
    private boolean place(World w, int x, int z, boolean force, CommandSender who) {
        Block ground = w.getHighestBlockAt(x, z);
        boolean solid = ground.getType().isSolid() && ground.getType() != Material.ICE && !ground.isLiquid()
                && ground.getY() > w.getMinHeight() + 5;
        Location spawn = plugin.spawn();
        int r = radius();
        boolean city = false;
        boolean claim = false;
        for (int[] d : new int[][]{{0, 0}, {r, r}, {-r, r}, {r, -r}, {-r, -r}}) {
            int px = x + d[0];
            int pz = z + d[1];
            if (plugin.cityLands() != null && plugin.cityLands().index().reservedAt(w.getName(), px, pz) != null) {
                city = true;
            }
            if (plugin.gp() != null && plugin.gp().ready() && plugin.gp().claimAt(new Location(w, px, ground.getY(), pz)) != null) {
                claim = true;
            }
        }
        boolean sameWorldSpawn = spawn.getWorld() != null && spawn.getWorld().equals(w);
        RiftRules.Spot s = RiftRules.check(w.getName(), x, z, worlds(), (int) (w.getWorldBorder().getSize() / 2),
                sameWorldSpawn ? spawn.getBlockX() : Integer.MAX_VALUE / 4, sameWorldSpawn ? spawn.getBlockZ() : Integer.MAX_VALUE / 4,
                cfg().getInt("distancia-spawn", 500), city, claim, solid, centers(), cfg().getInt("separacion", 300));
        if (s != RiftRules.Spot.OK) {
            if (who != null) {
                plugin.send(who, "rift-bad-spot", "reason", s.name().toLowerCase(Locale.ROOT));
            }
            return false;
        }
        Rift rift = new Rift(nextId++, ground.getLocation().add(0.5, 1, 0.5), System.currentTimeMillis(), 1);
        rifts.put(rift.id, rift);
        spawnHeart(rift);
        rift.nextWave = 0;
        String where = w.getName() + " " + (x / 100 * 100) + ", " + (z / 100 * 100);
        for (Player p : Bukkit.getOnlinePlayers()) {
            plugin.send(p, "rift-opened", "where", where);
        }
        plugin.getLogger().info("Grieta #" + rift.id + " abierta en " + w.getName() + " " + x + ", " + z + (force ? " (admin)" : "") + ".");
        return true;
    }

    private void tag(Entity e, Rift r) {
        e.getPersistentDataContainer().set(key, PersistentDataType.INTEGER, r.id);
    }

    private Integer riftOf(Entity e) {
        return e.getPersistentDataContainer().get(key, PersistentDataType.INTEGER);
    }

    private void spawnHeart(Rift r) {
        World w = r.center.getWorld();
        Shulker heart = w.spawn(r.center, Shulker.class, s -> {
            s.setAI(false);
            s.setPersistent(true);
            s.setRemoveWhenFarAway(false);
            s.customName(Botanic.MM.deserialize("<dark_purple><bold>Corazón de la Grieta"));
            s.setCustomNameVisible(true);
            AttributeInstance hp = s.getAttribute(Attribute.MAX_HEALTH);
            if (hp != null) {
                hp.setBaseValue(Math.min(1024, cfg().getDouble("vida-corazon", 120) * (1 + 0.5 * (level(r) - 1))));
                s.setHealth(hp.getValue());
            }
            tag(s, r);
        });
        r.heart = heart.getUniqueId();
        if (plugin.models() != null) {
            plugin.models().attach(heart, cfg().getString("modelo-corazon", "corazon_marchitez"));
        }
    }

    // ------------------------------------------------------------------ cada 2 s

    private void tick() {
        long now = System.currentTimeMillis();
        int r2 = radius() * radius();
        for (Rift r : List.copyOf(rifts.values())) {
            World w = r.center.getWorld();
            if (w == null) {
                close(r, false);
                continue;
            }
            // partículas de marchitez en el borde y el centro
            for (int i = 0; i < 12; i++) {
                double a = ThreadLocalRandom.current().nextDouble(Math.PI * 2);
                double d = ThreadLocalRandom.current().nextDouble(radius());
                w.spawnParticle(Particle.ASH, r.center.clone().add(Math.cos(a) * d, 0.5, Math.sin(a) * d), 3, 0.3, 0.3, 0.3, 0);
            }
            w.spawnParticle(Particle.SCULK_SOUL, r.center.clone().add(0, 1, 0), 2, 0.4, 0.4, 0.4, 0.01);
            List<Player> near = new ArrayList<>();
            for (Player p : w.getPlayers()) {
                if (p.getLocation().distanceSquared(r.center) <= r2 * 2.25) {
                    near.add(p);
                }
            }
            r.mobs.removeIf(id -> {
                Entity e = Bukkit.getEntity(id);
                return e == null || e.isDead();
            });
            Entity heart = r.heart == null ? null : Bukkit.getEntity(r.heart);
            if (heart == null && r.heart != null && w.isChunkLoaded(r.center.getBlockX() >> 4, r.center.getBlockZ() >> 4)) {
                spawnHeart(r);   // se perdió (chunk o comando): vuelve
            }
            if (!near.isEmpty() && r.wavesDone < waves(r) && r.mobs.isEmpty() && now >= r.nextWave) {
                wave(r, near.size());
                r.wavesDone++;
                r.nextWave = now + 8_000L;
            }
            updateBar(r, near);
        }
    }

    private static final EntityType[] WAVE = {EntityType.ZOMBIE, EntityType.SKELETON, EntityType.SPIDER, EntityType.HUSK, EntityType.STRAY};

    private void wave(Rift r, int players) {
        int lvl = level(r);
        int n = RiftRules.waveSize(cfg().getInt("mobs-por-oleada", 3), lvl, players, cfg().getInt("mobs-maximo", 12));
        World w = r.center.getWorld();
        for (int i = 0; i < n; i++) {
            double a = ThreadLocalRandom.current().nextDouble(Math.PI * 2);
            double d = 4 + ThreadLocalRandom.current().nextDouble(Math.max(1, radius() - 6));
            int x = (int) Math.floor(r.center.getX() + Math.cos(a) * d);
            int z = (int) Math.floor(r.center.getZ() + Math.sin(a) * d);
            if (!w.isChunkLoaded(x >> 4, z >> 4)) {
                continue;
            }
            Location at = w.getHighestBlockAt(x, z).getLocation().add(0.5, 1, 0.5);
            EntityType type = WAVE[Math.min(WAVE.length - 1, ThreadLocalRandom.current().nextInt(Math.min(WAVE.length, 2 + lvl)))];
            Entity e = w.spawn(at, type.getEntityClass(), en -> {
                tag(en, r);
                if (en instanceof LivingEntity le) {
                    le.setRemoveWhenFarAway(false);
                    equip(le, lvl);
                    le.customName(Botanic.MM.deserialize("<dark_purple>Marchito"));
                }
            });
            r.mobs.add(e.getUniqueId());
            if (plugin.models() != null && type == EntityType.ZOMBIE) {
                plugin.models().attach(e, cfg().getString("modelo-oleada", "brotespina"));
            }
        }
        w.playSound(r.center, Sound.ENTITY_WARDEN_EMERGE, 0.7f, 1.4f);
    }

    private static void equip(LivingEntity le, int lvl) {
        EntityEquipment eq = le.getEquipment();
        if (eq == null) {
            return;
        }
        Material helmet = lvl >= 4 ? Material.IRON_HELMET : lvl >= 2 ? Material.CHAINMAIL_HELMET : Material.LEATHER_HELMET;
        eq.setHelmet(new ItemStack(helmet));
        eq.setHelmetDropChance(0f);
        if (lvl >= 3) {
            eq.setChestplate(new ItemStack(Material.CHAINMAIL_CHESTPLATE));
            eq.setChestplateDropChance(0f);
        }
        if (le.getType() == EntityType.ZOMBIE || le.getType() == EntityType.HUSK) {
            eq.setItemInMainHand(new ItemStack(lvl >= 3 ? Material.IRON_SWORD : Material.STONE_SWORD));
            eq.setItemInMainHandDropChance(0f);
        }
    }

    private void updateBar(Rift r, List<Player> near) {
        int total = waves(r);
        boolean heartOpen = r.wavesDone >= total && r.mobs.isEmpty();
        Entity heart = r.heart == null ? null : Bukkit.getEntity(r.heart);
        float progress = 1f;
        if (heartOpen && heart instanceof LivingEntity le) {
            AttributeInstance hp = le.getAttribute(Attribute.MAX_HEALTH);
            progress = (float) Math.max(0, Math.min(1, le.getHealth() / (hp == null ? 20 : hp.getValue())));
        } else {
            progress = (float) Math.max(0, Math.min(1, 1 - (double) r.wavesDone / total));
        }
        r.bar.progress(progress);
        r.bar.name(Botanic.MM.deserialize(heartOpen ? "<dark_purple>Grieta nivel " + level(r) + " · <white>¡rompe el Corazón!"
                : "<dark_purple>Grieta nivel " + level(r) + " · <white>oleada " + Math.min(total, r.wavesDone) + "/" + total
                    + " <gray>(" + r.mobs.size() + " vivos)"));
        java.util.Set<UUID> now = new java.util.HashSet<>();
        for (Player p : near) {
            now.add(p.getUniqueId());
            if (r.viewers.add(p.getUniqueId())) {
                p.showBossBar(r.bar);
            }
        }
        for (UUID id : List.copyOf(r.viewers)) {
            if (!now.contains(id)) {
                r.viewers.remove(id);
                Player p = Bukkit.getPlayer(id);
                if (p != null) {
                    p.hideBossBar(r.bar);
                }
            }
        }
    }

    // ------------------------------------------------------------------ daño, muerte y premio

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        Integer id = riftOf(e.getEntity());
        if (id == null) {
            return;
        }
        Rift r = rifts.get(id);
        if (r == null) {
            return;
        }
        if (e.getEntity().getUniqueId().equals(r.heart) && (r.wavesDone < waves(r) || !r.mobs.isEmpty())) {
            e.setCancelled(true);   // el Corazón se abre al acabar las oleadas
            return;
        }
        if (e instanceof EntityDamageByEntityEvent by) {
            Entity d = by.getDamager();
            Player p = d instanceof Player pl ? pl : d instanceof Projectile pr && pr.getShooter() instanceof Player p2 ? p2 : null;
            if (p != null) {
                r.damage.merge(p.getUniqueId(), e.getFinalDamage(), Double::sum);
            }
        }
    }

    @EventHandler
    public void onDeath(EntityDeathEvent e) {
        Integer id = riftOf(e.getEntity());
        if (id == null) {
            return;
        }
        e.getDrops().clear();
        e.setDroppedExp(Math.min(e.getDroppedExp(), 5));
        Rift r = rifts.get(id);
        if (r == null) {
            return;
        }
        r.mobs.remove(e.getEntity().getUniqueId());
        if (e.getEntity().getUniqueId().equals(r.heart)) {
            reward(r);
            close(r, true);
        }
    }

    private void reward(Rift r) {
        int lvl = level(r);
        Map<UUID, Integer> parts = RiftRules.share(r.damage, cfg().getInt("premio.esencias-base", 12) * lvl,
                cfg().getDouble("premio.participacion-minima", 0.03));
        List<String> types = new ArrayList<>(List.of("piedra", "bosque", "mar", "cosecha", "sombra"));
        for (Map.Entry<UUID, Integer> e : parts.entrySet()) {
            Player p = Bukkit.getPlayer(e.getKey());
            if (p == null) {
                continue;
            }
            String ess = types.get(ThreadLocalRandom.current().nextInt(types.size()));
            plugin.items().giveEssence(p, ess, e.getValue(), "GRIETA");
            int dust = Math.max(1, cfg().getInt("premio.polvo-por-nivel", 1) * lvl * e.getValue() / Math.max(1, cfg().getInt("premio.esencias-base", 12) * lvl));
            plugin.items().giveEssence(p, "polvo", dust, "GRIETA");
            if (plugin.journal() != null && ThreadLocalRandom.current().nextDouble() < cfg().getDouble("premio.probabilidad-pagina", 0.25)) {
                ItemStack page = plugin.journal().randomPageItem(p);
                if (page != null) {
                    p.getInventory().addItem(page).values().forEach(left -> plugin.mailbox().send(p.getUniqueId(), left, "grieta"));
                }
            }
            plugin.progress().seasonPoints(p, 5 + lvl);
            if (plugin.pass() != null) {
                plugin.pass().xp(p, "grieta");   // T5.6
            }
            plugin.send(p, "rift-cleared", "level", String.valueOf(lvl), "amount", String.valueOf(e.getValue()), "essence", ess,
                    "dust", String.valueOf(dust));
        }
    }

    private void close(Rift r, boolean cleared) {
        rifts.remove(r.id);
        for (UUID id : r.mobs) {
            Entity e = Bukkit.getEntity(id);
            if (e != null) {
                e.remove();
            }
        }
        if (r.heart != null) {
            Entity h = Bukkit.getEntity(r.heart);
            if (h != null && !h.isDead()) {
                if (plugin.models() != null) {
                    plugin.models().detach(h);
                }
                h.remove();
            }
        }
        for (UUID id : r.viewers) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                p.hideBossBar(r.bar);
            }
        }
        if (cleared) {
            r.center.getWorld().playSound(r.center, Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 0.8f);
        }
    }

    /** Las grietas no se llenan de mobs normales: los naturales que salgan dentro se cancelan. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onNatural(CreatureSpawnEvent e) {
        if (e.getSpawnReason() != CreatureSpawnEvent.SpawnReason.NATURAL || !(e.getEntity() instanceof Mob) || rifts.isEmpty()) {
            return;
        }
        int r2 = radius() * radius();
        for (Rift r : rifts.values()) {
            if (r.center.getWorld().equals(e.getLocation().getWorld()) && r.center.distanceSquared(e.getLocation()) <= r2) {
                e.setCancelled(true);
                return;
            }
        }
    }

    // ------------------------------------------------------------------ /grietas

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length > 0 && args[0].equalsIgnoreCase("abrir") && sender.hasPermission(Commands.ADMIN)) {
            if (sender instanceof Player p) {
                Location l = p.getLocation();
                if (!place(l.getWorld(), l.getBlockX(), l.getBlockZ(), true, p)) {
                    return true;
                }
            } else {
                trySpawn();
            }
            plugin.send(sender, "rift-admin-opened");
            return true;
        }
        if (args.length > 0 && args[0].equalsIgnoreCase("cerrar") && sender.hasPermission(Commands.ADMIN)) {
            for (Rift r : List.copyOf(rifts.values())) {
                close(r, false);
            }
            plugin.send(sender, "rift-admin-closed");
            return true;
        }
        if (!(sender instanceof Player p)) {
            plugin.send(sender, "rift-count", "n", String.valueOf(rifts.size()));
            return true;
        }
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<dark_purple>Grietas de la Marchitez";
            }

            @Override
            List<String> text(Player viewer) {
                return List.of(rifts.isEmpty() ? "No hay grietas abiertas ahora mismo." : "Grietas abiertas: " + rifts.size()
                        + ". Si nadie las limpia, suben de nivel cada " + cfg().getLong("crecer-cada-minutos", 120) / 60 + " h.",
                        "Premio por daño hecho: esencias, Polvo Estelar y páginas de la Bitácora.");
            }

            @Override
            List<Button> buttons(Player viewer) {
                List<Button> out = new ArrayList<>();
                for (Rift r : rifts.values()) {
                    if (out.size() >= 7) {
                        break;
                    }
                    long min = (System.currentTimeMillis() - r.created) / 60_000L;
                    int x = r.center.getBlockX() / 10 * 10;
                    int z = r.center.getBlockZ() / 10 * 10;
                    out.add(new Button("<dark_purple>Grieta nivel " + level(r), Material.CRYING_OBSIDIAN,
                            List.of(r.center.getWorld().getName() + " · cerca de " + x + ", " + z, "Abierta hace " + min + " min"),
                            v -> plugin.send(v, "rift-where", "world", r.center.getWorld().getName(), "x", String.valueOf(x),
                                    "z", String.valueOf(z), "level", String.valueOf(level(r)))));
                }
                if (out.isEmpty()) {
                    out.add(new Button("<gray>Cerrar", Material.BARRIER, List.of(), v -> v.closeInventory()));
                }
                return out;
            }
        });
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        return args.length == 1 && sender.hasPermission(Commands.ADMIN) ? List.of("abrir", "cerrar") : List.of();
    }
}
