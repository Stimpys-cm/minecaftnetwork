package com.minecaftnetwork.survival;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Ageable;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Animals;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.block.BlockGrowEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

/**
 * Efectos de los talentos de nivel 10 (T2.3). Veta está en {@link Progress} (usa el doble botín). Todos son de
 * utilidad, ninguno sube el daño ni el dinero.
 */
final class TalentEffects implements Listener {

    private final NetworkSurvival plugin;
    private final java.util.Map<org.bukkit.Location, Long> brushing = new java.util.HashMap<>();
    private BukkitTask task;

    TalentEffects(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    private boolean has(Player p, String id) {
        return plugin.talents() != null && plugin.talents().has(p, id);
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
    }

    /** Cada 2 s: Topo (Prisa I bajo Y=0) y Pastor (las crías cercanas crecen 15 % más rápido). */
    private void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (has(p, "topo") && p.getWorld().getEnvironment() == World.Environment.NORMAL && p.getLocation().getY() < 0) {
                p.addPotionEffect(new PotionEffect(PotionEffectType.HASTE, 60, 0, true, false, true));
            }
            if (has(p, "pastor")) {
                for (Entity e : p.getNearbyEntities(12, 6, 12)) {
                    if (e instanceof Animals a && !a.isAdult()) {
                        a.setAge(Math.min(0, a.getAge() + 6));   // 40 ticks × 15 %
                    }
                }
            }
        }
    }

    private static boolean isLog(Material m) {
        String id = m.getKey().getKey();
        return id.endsWith("_log") || id.endsWith("_wood");
    }

    /** Leñador ágil: los troncos caen directo al inventario. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDrop(BlockDropItemEvent e) {
        Player p = e.getPlayer();
        if (!isLog(e.getBlockState().getType()) || !has(p, "lenador-agil")) {
            return;
        }
        for (var it = e.getItems().iterator(); it.hasNext(); ) {
            Item item = it.next();
            var left = p.getInventory().addItem(item.getItemStack());
            if (left.isEmpty()) {
                it.remove();
            } else {
                item.setItemStack(left.values().iterator().next());
            }
        }
    }

    /** Reforestador: al cortar la base de un árbol natural se planta su brote. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Block b = e.getBlock();
        Player p = e.getPlayer();
        if (!b.getType().getKey().getKey().endsWith("_log") || !has(p, "reforestador")
                || plugin.placedBlocks().isPlaced(b)) {
            return;
        }
        Material below = b.getRelative(0, -1, 0).getType();
        if (below != Material.DIRT && below != Material.GRASS_BLOCK && below != Material.PODZOL && below != Material.COARSE_DIRT
                && below != Material.ROOTED_DIRT && below != Material.MUD && below != Material.MOSS_BLOCK) {
            return;
        }
        String name = b.getType().getKey().getKey().replace("stripped_", "").replace("_log", "");
        Material sapling = "mangrove".equals(name) ? Material.MANGROVE_PROPAGULE
                : Material.matchMaterial(name.toUpperCase(Locale.ROOT) + "_SAPLING");
        if (sapling == null) {
            return;
        }
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (b.getType().isAir()) {
                b.setType(sapling);
            }
        });
    }

    /** Mano verde: 10 % de probabilidad de un paso extra de crecimiento cerca del jugador. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGrow(BlockGrowEvent e) {
        if (!(e.getNewState().getBlockData() instanceof Ageable) || ThreadLocalRandom.current().nextDouble() >= 0.10) {
            return;
        }
        Block b = e.getBlock();
        boolean near = false;
        for (Player p : b.getWorld().getPlayers()) {
            if (p.getLocation().distanceSquared(b.getLocation()) <= 64 && has(p, "mano-verde")) {
                near = true;
                break;
            }
        }
        if (!near) {
            return;
        }
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (b.getBlockData() instanceof Ageable a && a.getAge() < a.getMaximumAge()) {
                a.setAge(a.getAge() + 1);
                b.setBlockData(a);
            }
        });
    }

    /** Paciencia (−20 % de espera) y Cazatesoros (a veces un tesoro en vez de un pez). */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFish(PlayerFishEvent e) {
        Player p = e.getPlayer();
        if (e.getState() == PlayerFishEvent.State.FISHING && has(p, "paciencia")) {
            var hook = e.getHook();
            hook.setMinWaitTime((int) (hook.getMinWaitTime() * 0.8));
            hook.setMaxWaitTime((int) (hook.getMaxWaitTime() * 0.8));
        } else if (e.getState() == PlayerFishEvent.State.CAUGHT_FISH && has(p, "cazatesoros") && e.getCaught() instanceof Item item) {
            Material m = item.getItemStack().getType();
            boolean fish = m == Material.COD || m == Material.SALMON || m == Material.TROPICAL_FISH || m == Material.PUFFERFISH;
            if (fish && ThreadLocalRandom.current().nextDouble() < plugin.getConfig().getDouble("talentos.cazatesoros-probabilidad", 0.12)) {
                List<String> list = plugin.getConfig().getStringList("talentos.tesoros");
                Material t = list.isEmpty() ? null : Material.matchMaterial(list.get(ThreadLocalRandom.current().nextInt(list.size())));
                if (t != null) {
                    item.setItemStack(new ItemStack(t));
                }
            }
        }
    }

    /** Guardián: el escudo se recupera 20 % antes después de que un hacha lo desactiva. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (e.getEntity() instanceof Player p && p.isBlocking() && has(p, "guardian")) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                int cd = p.getCooldown(Material.SHIELD);
                if (cd > 0) {
                    p.setCooldown(Material.SHIELD, (int) (cd * 0.8));
                }
            });
        }
    }

    /**
     * Arqueólogo: +50 % de botín al cepillar bloques sospechosos. Paper no tiene evento de cepillado: se recuerda el
     * bloque que el jugador empieza a cepillar y, si de ahí sale un objeto en los próximos 15 s, 50 % de sacar otro igual.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onBrush(org.bukkit.event.player.PlayerInteractEvent e) {
        Block b = e.getClickedBlock();
        if (b == null || e.getItem() == null || e.getItem().getType() != Material.BRUSH || !has(e.getPlayer(), "arqueologo")
                || (b.getType() != Material.SUSPICIOUS_SAND && b.getType() != Material.SUSPICIOUS_GRAVEL)) {
            return;
        }
        brushing.put(b.getLocation(), System.currentTimeMillis() + 15_000);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onItemSpawn(org.bukkit.event.entity.ItemSpawnEvent e) {
        if (brushing.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        brushing.values().removeIf(until -> until < now);
        org.bukkit.Location at = e.getLocation();
        for (var it = brushing.keySet().iterator(); it.hasNext(); ) {
            org.bukkit.Location l = it.next();
            if (l.getWorld().equals(at.getWorld()) && l.clone().add(0.5, 0.5, 0.5).distanceSquared(at) <= 2.25) {
                it.remove();   // un objeto por cepillado (y el duplicado no vuelve a contar)
                if (ThreadLocalRandom.current().nextDouble() < 0.5) {
                    at.getWorld().dropItem(at, e.getEntity().getItemStack().clone());
                }
                return;
            }
        }
    }

    /** Arquero: 30 % de recuperar la flecha que acierta. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onArrow(ProjectileHitEvent e) {
        if (e.getEntity() instanceof Arrow a && e.getHitEntity() != null && a.getShooter() instanceof Player p
                && a.getPickupStatus() == AbstractArrow.PickupStatus.ALLOWED && has(p, "arquero")
                && ThreadLocalRandom.current().nextDouble() < 0.30) {
            p.getInventory().addItem(new ItemStack(Material.ARROW));
        }
    }
}
