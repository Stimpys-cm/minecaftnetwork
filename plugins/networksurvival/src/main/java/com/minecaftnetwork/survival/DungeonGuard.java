package com.minecaftnetwork.survival;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Hanging;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockFormEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.block.LeavesDecayEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;

/**
 * Protección completa del mundo de mazmorras (además de romper, poner y explosiones, que ya cuida {@link Dungeons}):
 * cubos, fuego, pistones, líquidos, endermen y similares, camas y anclas que explotan, cofres, puertas, botones,
 * marcos, cuadros y soportes de armadura, hojas, hielo, nieve y cultivos. Los administradores
 * (networksurvival.admin) pueden construir. Las piezas del puzle siguen funcionando: su clic lo maneja Dungeons.
 */
final class DungeonGuard implements Listener {

    private static final String ADMIN = "networksurvival.admin";
    private final Dungeons dungeons;

    DungeonGuard(Dungeons dungeons) {
        this.dungeons = dungeons;
    }

    private boolean in(World w) {
        return dungeons.isDungeonWorld(w);
    }

    private boolean guarded(Player p, World w) {
        return in(w) && (p == null || !p.hasPermission(ADMIN));
    }

    private void deny(Cancellable e, Player p, World w) {
        if (guarded(p, w)) {
            e.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------ jugadores

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBucket(PlayerBucketEmptyEvent e) {
        deny(e, e.getPlayer(), e.getBlock().getWorld());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent e) {
        deny(e, e.getPlayer(), e.getBlock().getWorld());
    }

    /** Cofres, puertas, palancas, botones, camas, anclas, yunques… y pisar cultivos. Las piezas del puzle no son de estos. */
    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEvent e) {
        Block b = e.getClickedBlock();
        if (b == null || !guarded(e.getPlayer(), b.getWorld())) {
            return;
        }
        if (e.getAction() == Action.PHYSICAL) {
            if (b.getType() == Material.FARMLAND || b.getType() == Material.TURTLE_EGG || b.getType() == Material.SNIFFER_EGG) {
                e.setCancelled(true);
            }
            return;
        }
        if (e.getAction() == Action.RIGHT_CLICK_BLOCK && b.getType().isInteractable()) {
            e.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
        }
        // encendedor, cargas de fuego, huesos y similares sobre bloques
        if (e.getAction() == Action.RIGHT_CLICK_BLOCK && e.getItem() != null) {
            Material m = e.getItem().getType();
            if (m == Material.FLINT_AND_STEEL || m == Material.FIRE_CHARGE || m == Material.BONE_MEAL
                    || m == Material.END_CRYSTAL || m == Material.ARMOR_STAND || m.name().endsWith("_BOAT")
                    || m.name().endsWith("_MINECART") || m.name().endsWith("_SPAWN_EGG")) {
                e.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
            }
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        Entity t = e.getRightClicked();
        if (!(t instanceof org.bukkit.entity.LivingEntity) || t instanceof org.bukkit.entity.ArmorStand) {
            deny(e, e.getPlayer(), t.getWorld());   // marcos, soportes de armadura, vagonetas…
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onArmorStand(PlayerArmorStandManipulateEvent e) {
        deny(e, e.getPlayer(), e.getRightClicked().getWorld());
    }

    /** Romper marcos, cuadros o soportes de armadura del decorado, y el PvP dentro de la mazmorra. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent e) {
        if (!in(e.getEntity().getWorld())) {
            return;
        }
        Player attacker = e.getDamager() instanceof Player p ? p
                : e.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Player p2 ? p2 : null;
        if (attacker == null) {
            return;
        }
        Entity t = e.getEntity();
        boolean decor = t instanceof Hanging || t instanceof org.bukkit.entity.ArmorStand || !(t instanceof org.bukkit.entity.LivingEntity);
        if ((decor && !attacker.hasPermission(ADMIN)) || t instanceof Player) {   // sin fuego amigo
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onHanging(HangingBreakEvent e) {
        if (in(e.getEntity().getWorld())) {
            Player p = e instanceof org.bukkit.event.hanging.HangingBreakByEntityEvent be && be.getRemover() instanceof Player rp ? rp : null;
            if (p == null || !p.hasPermission(ADMIN)) {
                e.setCancelled(true);
            }
        }
    }

    // ------------------------------------------------------------------ el mundo

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onIgnite(BlockIgniteEvent e) {
        deny(e, e.getPlayer(), e.getBlock().getWorld());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBurn(BlockBurnEvent e) {
        deny(e, null, e.getBlock().getWorld());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onSpread(BlockSpreadEvent e) {
        deny(e, null, e.getBlock().getWorld());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPistonOut(BlockPistonExtendEvent e) {
        deny(e, null, e.getBlock().getWorld());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPistonIn(BlockPistonRetractEvent e) {
        deny(e, null, e.getBlock().getWorld());
    }

    /** Agua y lava que se extienden (por si alguien con permiso deja una fuente). */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onFlow(BlockFromToEvent e) {
        deny(e, null, e.getBlock().getWorld());
    }

    /** Endermen que roban bloques, aldeanos y ovejas, wither, arena que cae (el jefe puede mover bloques si su código lo hace). */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onEntityBlock(EntityChangeBlockEvent e) {
        deny(e, e.getEntity() instanceof Player p ? p : null, e.getBlock().getWorld());
    }

    /** Camas y anclas de reaparición que explotan. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        if (in(e.getBlock().getWorld())) {
            e.blockList().clear();
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onLeaves(LeavesDecayEvent e) {
        deny(e, null, e.getBlock().getWorld());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onFade(BlockFadeEvent e) {
        deny(e, null, e.getBlock().getWorld());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onForm(BlockFormEvent e) {
        deny(e, null, e.getBlock().getWorld());
    }
}
