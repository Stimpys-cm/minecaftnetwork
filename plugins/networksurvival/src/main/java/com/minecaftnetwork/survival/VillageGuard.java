package com.minecaftnetwork.survival;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.data.Ageable;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Monster;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;

import java.util.EnumSet;
import java.util.Set;

/**
 * Zona segura del pueblo inicial: nadie construye ni rompe (salvo networksurvival.build), no hay PvP,
 * no aparecen monstruos, las explosiones y el fuego no lo dañan, y la granja comunal se cosecha y se replanta sola.
 * Se pueden usar mesas de trabajo, yunques, encantamientos, puertas y bancos; no se pueden abrir contenedores.
 */
final class VillageGuard implements Listener {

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
        return inside(l) && !p.hasPermission(BYPASS);
    }

    private void deny(Player p, Cancellable e) {
        e.setCancelled(true);
        p.sendActionBar(plugin.text("village-protected"));
    }

    // ------------------------------------------------------------------ bloques

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onBreak(BlockBreakEvent e) {
        Block b = e.getBlock();
        if (!denied(e.getPlayer(), b.getLocation())) {
            return;
        }
        // granja comunal: lo maduro se cosecha y se vuelve a plantar
        Village.Placed v = plugin.placedVillage();
        if (CROPS.contains(b.getType()) && v.inFarm(b.getX(), b.getZ()) && b.getBlockData() instanceof Ageable age) {
            e.setCancelled(true);
            if (age.getAge() >= age.getMaximumAge()) {
                ItemStack tool = e.getPlayer().getInventory().getItemInMainHand();
                for (ItemStack drop : b.getDrops(tool, e.getPlayer())) {
                    b.getWorld().dropItemNaturally(b.getLocation().add(0.5, 0.3, 0.5), drop);
                }
                age.setAge(0);
                b.setBlockData(age, false);
            } else {
                e.getPlayer().sendActionBar(plugin.text("village-not-ripe"));
            }
            return;
        }
        deny(e.getPlayer(), e);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onPlace(BlockPlaceEvent e) {
        if (denied(e.getPlayer(), e.getBlock().getLocation())) {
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
        if (!(remover instanceof Player p) || !p.hasPermission(BYPASS)) {
            e.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------ mundo

    @EventHandler(ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(b -> inside(b.getLocation()));
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(b -> inside(b.getLocation()));
    }

    @EventHandler(ignoreCancelled = true)
    public void onBurn(BlockBurnEvent e) {
        if (inside(e.getBlock().getLocation())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onIgnite(BlockIgniteEvent e) {
        if (inside(e.getBlock().getLocation()) && !(e.getPlayer() != null && e.getPlayer().hasPermission(BYPASS))) {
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
        if (e.getEntity() instanceof Monster && inside(e.getLocation())
                && e.getSpawnReason() != CreatureSpawnEvent.SpawnReason.SPAWNER_EGG
                && e.getSpawnReason() != CreatureSpawnEvent.SpawnReason.COMMAND
                && e.getSpawnReason() != CreatureSpawnEvent.SpawnReason.CUSTOM) {
            e.setCancelled(true);
        }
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
