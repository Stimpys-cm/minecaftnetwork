package com.minecaftnetwork.survival;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Ageable;
import org.bukkit.block.data.Directional;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockFormEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.LeavesDecayEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.StructureGrowEvent;
import org.bukkit.inventory.ItemStack;

import java.lang.reflect.Method;
import java.util.EnumSet;
import java.util.Set;

/**
 * Zona segura del pueblo inicial: nadie construye ni rompe (salvo networksurvival.build), no hay PvP,
 * no aparecen ni atacan monstruos, las explosiones, el fuego, los pistones y el agua o lava de fuera no lo dañan,
 * nadie puede reclamar terreno encima (GriefPrevention) y la granja comunal se cosecha y se replanta sola.
 * Se pueden usar mesas de trabajo, yunques, encantamientos, puertas y bancos; no se pueden abrir contenedores.
 */
final class VillageGuard implements Listener, org.bukkit.command.TabExecutor {

    static final String BYPASS = "networksurvival.build";

    private static final Set<Material> CROPS = EnumSet.of(Material.WHEAT, Material.CARROTS, Material.POTATOES, Material.BEETROOTS);

    private final NetworkSurvival plugin;

    VillageGuard(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    private boolean inside(Location l) {
        Village.Placed p = plugin.placedVillage();
        return p != null && l != null && p.contains(l);
    }

    private boolean denied(Player p, Location l) {
        return inside(l) && !canBuild(p);
    }

    // ------------------------------------------------------------------ /buildaldea

    /** Quién tiene activado el modo construcción del pueblo. Nadie construye ahí sin activarlo, tampoco el staff. */
    private final java.util.Set<java.util.UUID> builders = new java.util.HashSet<>();

    boolean canBuild(Player p) {
        return builders.contains(p.getUniqueId()) && p.hasPermission(BYPASS);
    }

    @Override
    public boolean onCommand(org.bukkit.command.CommandSender s, org.bukkit.command.Command cmd, String label, String[] args) {
        if (!(s instanceof Player p)) {
            plugin.send(s, "only-players");
            return true;
        }
        if (!p.hasPermission(BYPASS)) {
            plugin.send(p, "no-permission");
            return true;
        }
        if (builders.remove(p.getUniqueId())) {
            plugin.send(p, "build-off");
        } else {
            builders.add(p.getUniqueId());
            plugin.send(p, "build-on");
        }
        return true;
    }

    @Override
    public java.util.List<String> onTabComplete(org.bukkit.command.CommandSender s, org.bukkit.command.Command c, String l, String[] a) {
        return java.util.List.of();
    }

    @EventHandler
    public void onQuit(org.bukkit.event.player.PlayerQuitEvent e) {
        builders.remove(e.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ guardias

    private org.bukkit.scheduler.BukkitTask patrol;

    /**
     * Guardias del pueblo: cada segundo los monstruos que entran al pueblo (o se acercan a 4 bloques del seto) se
     * echan con humo y un golpe de gólem. Así no entra ninguno, ni de noche ni caminando desde fuera.
     */
    void startPatrol() {
        if (patrol != null) {
            patrol.cancel();
        }
        patrol = Bukkit.getScheduler().runTaskTimer(plugin, this::sweep, 40L, 20L);
        long every = Math.max(2, plugin.getConfig().getLong("granja.cada-segundos", 10)) * 20L;
        farmTask = Bukkit.getScheduler().runTaskTimer(plugin, this::growFarm, every, every);
    }

    private org.bukkit.scheduler.BukkitTask farmTask;

    void stopPatrol() {
        if (patrol != null) {
            patrol.cancel();
            patrol = null;
        }
        if (farmTask != null) {
            farmTask.cancel();
            farmTask = null;
        }
    }

    private void sweep() {
        Village.Placed v = plugin.placedVillage();
        org.bukkit.World w = v == null ? null : Bukkit.getWorld(v.world());
        if (w == null || !plugin.getConfig().getBoolean("guardias.activo", true)) {
            return;
        }
        double margin = plugin.getConfig().getDouble("guardias.margen", 4);
        double r = v.radius() + margin;
        Location c = new Location(w, v.cx() + 0.5, v.ground(), v.cz() + 0.5);
        for (Entity e : w.getNearbyEntities(c, r, 64, r, en -> en instanceof Enemy)) {
            if (e.getScoreboardTags().contains(Village.TAG)) {
                continue;
            }
            Location l = e.getLocation();
            double dx = l.getX() - c.getX(), dz = l.getZ() - c.getZ();
            if (dx * dx + dz * dz > r * r || l.getY() < v.ground() - 16) {
                continue;   // fuera del círculo o bajo tierra (cuevas debajo del pueblo)
            }
            w.spawnParticle(org.bukkit.Particle.LARGE_SMOKE, l.clone().add(0, 1, 0), 12, 0.3, 0.5, 0.3, 0.02);
            w.playSound(l, org.bukkit.Sound.ENTITY_IRON_GOLEM_ATTACK, 0.8f, 1f);
            e.remove();
        }
    }

    /** ¿Es un bloque del pozo de minerales de la mina pública? Ahí todos pueden picar y poner bloques. */
    private boolean inOre(Block b) {
        Village.Placed v = plugin.placedVillage();
        Mine.Box m = v == null ? null : v.mine();
        return m != null && b.getWorld().getName().equals(v.world()) && m.inOre(b.getX(), b.getY(), b.getZ());
    }

    private void deny(Player p, Cancellable e) {
        e.setCancelled(true);
        p.sendActionBar(plugin.text(p.hasPermission(BYPASS) ? "village-protected-staff" : "village-protected"));
    }

    // ------------------------------------------------------------------ bloques

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onBreak(BlockBreakEvent e) {
        Block b = e.getBlock();
        if (inOre(b)) {
            plugin.mine().mined();
            return;
        }
        if (!denied(e.getPlayer(), b.getLocation())) {
            return;
        }
        deny(e.getPlayer(), e);
    }

    /**
     * Granja comunal: romper un cultivo siempre lo cosecha y lo deja replantado, para todos (también con
     * /buildaldea activo) y aunque otro plugin haya cancelado la rotura antes.
     */
    @EventHandler(priority = EventPriority.LOW)
    public void onFarmBreak(BlockBreakEvent e) {
        if (farmCrop(e.getBlock())) {
            e.setCancelled(true);
            harvest(e.getPlayer(), e.getBlock());
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onFarmClick(PlayerInteractEvent e) {
        Block b = e.getClickedBlock();
        if (b == null || e.getAction() != Action.RIGHT_CLICK_BLOCK || !farmCrop(b)) {
            return;
        }
        // clic derecho a un cultivo de la granja: se cosecha igual que al romperlo (más cómodo, también en Bedrock)
        e.setCancelled(true);
        if (e.getHand() == org.bukkit.inventory.EquipmentSlot.HAND) {
            harvest(e.getPlayer(), b);
        }
    }

    // ------------------------------------------------------------------ granja comunal

    /** ¿Es un cultivo de la granja comunal? */
    private boolean farmCrop(Block b) {
        Village.Placed v = plugin.placedVillage();
        return v != null && CROPS.contains(b.getType()) && b.getWorld().getName().equals(v.world())
                && v.inFarm(b.getX(), b.getZ()) && b.getBlockData() instanceof Ageable;
    }

    /**
     * Cosecha un cultivo de la granja: si está maduro, lo que suelta va directo al inventario (lo que no cabe cae al
     * suelo) y el cultivo vuelve a la edad 0, o sea, queda replantado. Si no está maduro, se avisa cuánto le falta.
     */
    private void harvest(Player p, Block b) {
        if (!(b.getBlockData() instanceof Ageable age)) {
            return;
        }
        if (age.getAge() < age.getMaximumAge()) {
            int pct = age.getAge() * 100 / Math.max(1, age.getMaximumAge());
            p.sendActionBar(plugin.text("farm-not-ripe", "percent", String.valueOf(pct)));
            return;
        }
        ItemStack tool = p.getInventory().getItemInMainHand();
        for (ItemStack drop : b.getDrops(tool, p)) {
            for (ItemStack rest : p.getInventory().addItem(drop).values()) {
                b.getWorld().dropItemNaturally(b.getLocation().add(0.5, 0.3, 0.5), rest);
            }
        }
        age.setAge(0);
        b.setBlockData(age, false);
        b.getWorld().playSound(b.getLocation(), org.bukkit.Sound.ITEM_CROP_PLANT, 0.8f, 1f);
        b.getWorld().spawnParticle(org.bukkit.Particle.HAPPY_VILLAGER, b.getLocation().add(0.5, 0.5, 0.5), 4, 0.3, 0.2, 0.3, 0);
    }

    /**
     * La granja crece más rápido que un cultivo normal (si no, con varios jugadores siempre estaría verde): cada
     * granja.cada-segundos, cada cultivo sin madurar tiene granja.probabilidad de subir una etapa.
     */
    private void growFarm() {
        Village.Placed v = plugin.placedVillage();
        org.bukkit.World w = v == null ? null : Bukkit.getWorld(v.world());
        int[] f = v == null ? null : v.farm();
        if (w == null || f == null) {
            return;
        }
        double chance = plugin.getConfig().getDouble("granja.probabilidad", 0.35);
        java.util.concurrent.ThreadLocalRandom r = java.util.concurrent.ThreadLocalRandom.current();
        int ripe = 0, total = 0, planted = 0;
        boolean loaded = false;
        for (int x = v.cx() + f[0]; x <= v.cx() + f[2]; x++) {
            for (int z = v.cz() + f[1]; z <= v.cz() + f[3]; z++) {
                if (!w.isChunkLoaded(x >> 4, z >> 4)) {
                    continue;
                }
                loaded = true;
                for (int y = v.ground() - 1; y <= v.ground() + 2; y++) {
                    Block b = w.getBlockAt(x, y, z);
                    if (b.getType() == Material.FARMLAND) {
                        // tierra de cultivo vacía: se vuelve a sembrar (zanahorias al sur, papas al norte, trigo en medio)
                        Block above = b.getRelative(0, 1, 0);
                        if (above.getType().isAir()) {
                            int rz = z - v.cz();
                            Material crop = rz > f[3] - 4 ? Material.CARROTS : rz < f[1] + 3 ? Material.POTATOES : Material.WHEAT;
                            above.setType(crop, false);
                            if (firstFarmPass && above.getBlockData() instanceof Ageable a) {
                                a.setAge(a.getMaximumAge());   // al arrancar el servidor la granja ya está lista
                                above.setBlockData(a, false);
                            }
                            planted++;
                        }
                        continue;
                    }
                    if (CROPS.contains(b.getType()) && b.getBlockData() instanceof Ageable age) {
                        total++;
                        if (age.getAge() < age.getMaximumAge() && r.nextDouble() < chance) {
                            age.setAge(age.getAge() + 1);
                            b.setBlockData(age, false);
                        }
                        if (age.getAge() >= age.getMaximumAge()) {
                            ripe++;
                        }
                        break;
                    }
                }
            }
        }
        if (planted > 0 && firstFarmPass) {
            plugin.getLogger().info("Granja comunal: se sembraron " + planted + " cultivos que faltaban.");
        }
        if (loaded) {
            firstFarmPass = false;   // la primera vez que la granja está cargada, lo que falta se siembra ya maduro
        }
        // aviso en la barra de acción a quien está en la granja o al lado
        if (total > 0) {
            for (Player p : w.getPlayers()) {
                int px = p.getLocation().getBlockX() - v.cx(), pz = p.getLocation().getBlockZ() - v.cz();
                if (px >= f[0] - 4 && px <= f[2] + 4 && pz >= f[1] - 4 && pz <= f[3] + 4) {
                    p.sendActionBar(plugin.text("farm-status", "ripe", String.valueOf(ripe), "total", String.valueOf(total)));
                }
            }
        }
    }

    private boolean firstFarmPass = true;

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onPlace(BlockPlaceEvent e) {
        if (!inOre(e.getBlock()) && denied(e.getPlayer(), e.getBlock().getLocation())) {
            deny(e.getPlayer(), e);
        }
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onBucket(PlayerBucketEmptyEvent e) {
        if (denied(e.getPlayer(), e.getBlock().getLocation())) {
            deny(e.getPlayer(), e);
        }
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onBucket(PlayerBucketFillEvent e) {
        if (denied(e.getPlayer(), e.getBlock().getLocation())) {
            deny(e.getPlayer(), e);
        }
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        Block b = e.getClickedBlock();
        if (b == null || !denied(e.getPlayer(), b.getLocation())) {
            return;
        }
        Material m = b.getType();
        if (e.getAction() == Action.PHYSICAL) {
            // no pisotear la granja
            if (m == Material.FARMLAND) {
                e.setCancelled(true);
            }
            return;
        }
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        boolean container = b.getState(false) instanceof org.bukkit.inventory.InventoryHolder;
        boolean editable = m == Material.LECTERN || m == Material.CHISELED_BOOKSHELF || m == Material.DECORATED_POT
                || m == Material.COMPOSTER || m == Material.WATER_CAULDRON || m == Material.CAMPFIRE
                || Tag.FLOWER_POTS.isTagged(m) || m == Material.CAKE || Tag.ALL_SIGNS.isTagged(m)
                || m == Material.RESPAWN_ANCHOR || Tag.BEDS.isTagged(m) || Tag.TRAPDOORS.isTagged(m)
                || m == Material.NOTE_BLOCK || m == Material.REPEATER || m == Material.COMPARATOR;
        // objetos que cambian el pueblo sin colocar un bloque (fuego, harina de hueso, huevos, marcos)
        ItemStack hand = e.getItem();
        String item = hand == null ? "" : hand.getType().name();
        boolean changes = item.equals("BONE_MEAL") || item.equals("FLINT_AND_STEEL") || item.equals("FIRE_CHARGE")
                || item.endsWith("_SPAWN_EGG") || item.equals("ARMOR_STAND") || item.endsWith("ITEM_FRAME")
                || item.equals("PAINTING") || item.endsWith("_MINECART") || item.endsWith("_BOAT") || item.endsWith("_RAFT")
                || item.equals("END_CRYSTAL");
        if (container || editable || changes) {
            deny(e.getPlayer(), e);
        }
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        Entity t = e.getRightClicked();
        if ((t instanceof org.bukkit.entity.Hanging || t instanceof org.bukkit.entity.ArmorStand)
                && denied(e.getPlayer(), t.getLocation())) {
            deny(e.getPlayer(), e);
        }
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onArmorStand(PlayerArmorStandManipulateEvent e) {
        if (denied(e.getPlayer(), e.getRightClicked().getLocation())) {
            deny(e.getPlayer(), e);
        }
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onHangingBreak(HangingBreakByEntityEvent e) {
        if (!inside(e.getEntity().getLocation())) {
            return;
        }
        Entity remover = e.getRemover();
        if (remover instanceof Projectile pr && pr.getShooter() instanceof Entity shooter) {
            remover = shooter;
        }
        if (!(remover instanceof Player p) || !canBuild(p)) {
            e.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------ mundo

    @EventHandler(ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(b -> inside(b.getLocation()) && !inOre(b));
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(b -> inside(b.getLocation()) && !inOre(b));
    }

    @EventHandler(ignoreCancelled = true)
    public void onBurn(BlockBurnEvent e) {
        if (inside(e.getBlock().getLocation())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onIgnite(BlockIgniteEvent e) {
        if (inside(e.getBlock().getLocation()) && !(e.getPlayer() != null && canBuild(e.getPlayer()))) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onSpread(BlockSpreadEvent e) {
        if (e.getSource().getType() == Material.FIRE && inside(e.getBlock().getLocation())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onFlow(BlockFromToEvent e) {
        // lava o agua que viene de fuera no entra al pueblo
        if (inside(e.getToBlock().getLocation()) && !inside(e.getBlock().getLocation())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityChange(EntityChangeBlockEvent e) {
        // enderman, wither, ovejas no; los cultivos los pisotean jugadores y mobs
        if (!(e.getEntity() instanceof Player) && inside(e.getBlock().getLocation())
                && e.getEntityType() != org.bukkit.entity.EntityType.FALLING_BLOCK) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onSpawn(CreatureSpawnEvent e) {
        if (e.getEntity() instanceof Enemy && inside(e.getLocation())
                && e.getSpawnReason() != CreatureSpawnEvent.SpawnReason.SPAWNER_EGG
                && e.getSpawnReason() != CreatureSpawnEvent.SpawnReason.COMMAND
                && e.getSpawnReason() != CreatureSpawnEvent.SpawnReason.CUSTOM) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent e) {
        if (inside(e.getBlock().getLocation())) {
            return;
        }
        BlockFace f = e.getDirection();
        for (Block b : e.getBlocks()) {
            if (inside(b.getLocation()) || inside(b.getRelative(f).getLocation())) {
                e.setCancelled(true);
                return;
            }
        }
        if (inside(e.getBlock().getRelative(f).getLocation())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent e) {
        if (!inside(e.getBlock().getLocation()) && e.getBlocks().stream().anyMatch(b -> inside(b.getLocation()))) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDispense(BlockDispenseEvent e) {
        if (e.getBlock().getBlockData() instanceof Directional d && !inside(e.getBlock().getLocation())
                && inside(e.getBlock().getRelative(d.getFacing()).getLocation())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onGrow(StructureGrowEvent e) {
        if (!inside(e.getLocation())) {
            e.getBlocks().removeIf(b -> inside(b.getLocation()));
        }
    }

    /** Hojas, hielo, nieve y tierra de cultivo del pueblo no cambian solas. */
    @EventHandler(ignoreCancelled = true)
    public void onDecay(LeavesDecayEvent e) {
        if (inside(e.getBlock().getLocation())) {
            e.setCancelled(true);
        }
    }

    /** Los yunques del pueblo (Herrería) no se gastan con el uso. */
    @EventHandler(ignoreCancelled = true)
    public void onAnvil(com.destroystokyo.paper.event.block.AnvilDamagedEvent e) {
        org.bukkit.Location l = e.getInventory().getLocation();
        if (l != null && inside(l)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onFade(BlockFadeEvent e) {
        if (inside(e.getBlock().getLocation())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onForm(BlockFormEvent e) {
        if (inside(e.getBlock().getLocation())) {
            e.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------ monstruos que entran desde fuera

    @EventHandler(ignoreCancelled = true)
    public void onTarget(EntityTargetLivingEntityEvent e) {
        if (e.getEntity() instanceof Enemy && e.getTarget() instanceof Player p && inside(p.getLocation())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onMobHit(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof Player victim) || !inside(victim.getLocation())) {
            return;
        }
        Entity d = e.getDamager();
        if (d instanceof Projectile pr && pr.getShooter() instanceof Entity shooter) {
            d = shooter;
        }
        if (d instanceof Enemy) {
            e.setCancelled(true);
        }
    }

    /**
     * Mientras se construye el pueblo nadie recibe daño (asfixia, caídas por bloques que cambian).
     * En la mina no hay daño por caída: el pozo es hondo y se pica hacia abajo.
     */
    @EventHandler(ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) {
            return;
        }
        if (plugin.villageBuilding()) {
            e.setCancelled(true);
            return;
        }
        Village.Placed v = plugin.placedVillage();
        Location l = p.getLocation();
        if (e.getCause() == EntityDamageEvent.DamageCause.FALL && v != null && l.getWorld().getName().equals(v.world())
                && v.inMine(l.getBlockX(), l.getBlockY(), l.getBlockZ())) {
            e.setCancelled(true);
        }
    }

    /** El comerciante del Mercado no se convierte en bruja con un rayo ni cambia de ninguna forma. */
    @EventHandler(ignoreCancelled = true)
    public void onTransform(org.bukkit.event.entity.EntityTransformEvent e) {
        if (e.getEntity().getScoreboardTags().contains(Village.TAG)) {
            e.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------ terrenos de GriefPrevention

    /**
     * Nadie puede reclamar terreno que toque el pueblo. Se engancha a los eventos de GriefPrevention por nombre,
     * así el plugin funciona igual si GriefPrevention no está instalado.
     */
    @SuppressWarnings("unchecked")
    void hookGriefPrevention() {
        if (!Bukkit.getPluginManager().isPluginEnabled("GriefPrevention")) {
            return;
        }
        ClassLoader gp = Bukkit.getPluginManager().getPlugin("GriefPrevention").getClass().getClassLoader();
        hook(gp, "me.ryanhamshire.GriefPrevention.events.ClaimCreatedEvent", "getClaim", "getCreator");
        hook(gp, "me.ryanhamshire.GriefPrevention.events.ClaimChangeEvent", "getTo", null);
    }

    @SuppressWarnings("unchecked")
    private void hook(ClassLoader loader, String className, String claimGetter, String whoGetter) {
        try {
            Class<? extends Event> type = (Class<? extends Event>) Class.forName(className, true, loader);
            Method getClaim = type.getMethod(claimGetter);
            Method getWho = whoGetter == null ? null : type.getMethod(whoGetter);
            Bukkit.getPluginManager().registerEvent(type, this, EventPriority.HIGH, (listener, event) -> {
                if (!type.isInstance(event) || !(event instanceof Cancellable c) || c.isCancelled()) {
                    return;
                }
                try {
                    Object claim = getClaim.invoke(event);
                    Location a = (Location) claim.getClass().getMethod("getLesserBoundaryCorner").invoke(claim);
                    Location b = (Location) claim.getClass().getMethod("getGreaterBoundaryCorner").invoke(claim);
                    Object who = getWho == null ? null : getWho.invoke(event);
                    Player p = who instanceof Player pl ? pl : null;
                    if (p != null && canBuild(p)) {
                        return;
                    }
                    if (plugin.resources() != null && plugin.resources().isResourceWorld(a.getWorld())) {
                        c.setCancelled(true);
                        if (p != null) {
                            p.sendMessage(plugin.text("resources-no-claim"));
                        }
                        return;
                    }
                    if (touchesVillage(a, b)) {
                        c.setCancelled(true);
                        if (p != null) {
                            p.sendMessage(plugin.text("village-no-claim"));
                        }
                    }
                } catch (ReflectiveOperationException ex) {
                    plugin.getLogger().warning("No se pudo revisar un terreno de GriefPrevention: " + ex);
                }
            }, plugin, true);
        } catch (ReflectiveOperationException | ClassCastException ex) {
            plugin.getLogger().warning("GriefPrevention sin " + className + ": no se bloquean terrenos en el pueblo.");
        }
    }

    /** ¿El rectángulo del terreno toca el círculo del pueblo (con 8 bloques de margen)? */
    private boolean touchesVillage(Location a, Location b) {
        Village.Placed v = plugin.placedVillage();
        if (v == null || a.getWorld() == null || !a.getWorld().getName().equals(v.world())) {
            return false;
        }
        double cx = v.cx() + 0.5, cz = v.cz() + 0.5, r = v.radius() + 8;
        double nx = Math.max(Math.min(a.getX(), b.getX()), Math.min(cx, Math.max(a.getX(), b.getX()) + 1));
        double nz = Math.max(Math.min(a.getZ(), b.getZ()), Math.min(cz, Math.max(a.getZ(), b.getZ()) + 1));
        return (nx - cx) * (nx - cx) + (nz - cz) * (nz - cz) <= r * r;
    }

    // ------------------------------------------------------------------ PvP

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onPvp(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof Player victim)) {
            return;
        }
        Entity d = e.getDamager();
        if (d instanceof Projectile pr && pr.getShooter() instanceof Entity shooter) {
            d = shooter;
        }
        if (d instanceof Player attacker && !attacker.equals(victim)
                && (inside(victim.getLocation()) || inside(attacker.getLocation()))) {
            e.setCancelled(true);
            attacker.sendActionBar(plugin.text("village-no-pvp"));
        }
    }
}
