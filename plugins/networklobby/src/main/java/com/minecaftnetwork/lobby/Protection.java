package com.minecaftnetwork.lobby;

import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.block.LeavesDecayEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.weather.WeatherChangeEvent;

/** Nadie rompe, coloca, recibe daño ni pasa hambre en el lobby (salvo en modo construcción). */
public final class Protection implements Listener {

    private final NetworkLobby plugin;

    public Protection(NetworkLobby plugin) {
        this.plugin = plugin;
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (!plugin.isBuilder(e.getPlayer())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (!plugin.isBuilder(e.getPlayer())) {
            e.setCancelled(true);
        }
    }

    /** Puertas, cofres, palancas, macetas... solo en modo construcción. Las placas (parkour, launch pads) sí. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getClickedBlock() == null || plugin.isBuilder(e.getPlayer())) {
            return;
        }
        Material type = e.getClickedBlock().getType();
        if (e.getAction() == Action.PHYSICAL) {
            if (type == Material.FARMLAND || type == Material.TURTLE_EGG || type == Material.SNIFFER_EGG) {
                e.setCancelled(true);
            }
            return;
        }
        if (e.getAction() == Action.RIGHT_CLICK_BLOCK && type.isInteractable() && !Tag.PRESSURE_PLATES.isTagged(type)) {
            e.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
        }
    }

    @EventHandler
    public void onEntityInteract(PlayerInteractEntityEvent e) {
        Entity clicked = e.getRightClicked();
        if (plugin.isBuilder(e.getPlayer()) || plugin.npcs().isNpc(clicked)) {
            return;
        }
        if (!(clicked instanceof Player)) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onArmorStand(PlayerArmorStandManipulateEvent e) {
        if (!plugin.isBuilder(e.getPlayer())) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onHanging(HangingBreakEvent e) {
        if (e.getCause() != HangingBreakEvent.RemoveCause.ENTITY) {
            e.setCancelled(true);
        } else if (e instanceof org.bukkit.event.hanging.HangingBreakByEntityEvent be
                && !(be.getRemover() instanceof Player pl && plugin.isBuilder(pl))) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player || plugin.npcs().isNpc(e.getEntity())) {
            e.setCancelled(true);
            if (e.getEntity() instanceof Player p && e.getCause() == EntityDamageEvent.DamageCause.VOID) {
                plugin.rescue(p);
            }
        }
    }

    @EventHandler
    public void onHunger(FoodLevelChangeEvent e) {
        e.setCancelled(true);
        e.getEntity().setFoodLevel(20);
    }

    @EventHandler
    public void onPickup(EntityPickupItemEvent e) {
        if (!(e.getEntity() instanceof Player p && plugin.isBuilder(p))) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onSpawn(CreatureSpawnEvent e) {
        switch (e.getSpawnReason()) {
            case CUSTOM, COMMAND, SPAWNER_EGG, DEFAULT -> { }
            default -> e.setCancelled(true);
        }
    }

    @EventHandler
    public void onWeather(WeatherChangeEvent e) {
        if (e.toWeatherState()) {
            e.setCancelled(true);
        }
    }

    // El mapa no cambia solo: hojas, fuego, hielo, coral, líquidos y bloques que caen.
    @EventHandler
    public void onDecay(LeavesDecayEvent e) {
        e.setCancelled(true);
    }

    @EventHandler
    public void onBurn(BlockBurnEvent e) {
        e.setCancelled(true);
    }

    @EventHandler
    public void onIgnite(BlockIgniteEvent e) {
        if (e.getCause() != BlockIgniteEvent.IgniteCause.FLINT_AND_STEEL) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onFade(BlockFadeEvent e) {
        e.setCancelled(true);
    }

    @EventHandler
    public void onSpread(BlockSpreadEvent e) {
        e.setCancelled(true);
    }

    @EventHandler
    public void onFlow(BlockFromToEvent e) {
        // El agua y la lava del mapa (cascadas) son decorativas: no se expanden ni se secan.
        e.setCancelled(true);
    }

    @EventHandler
    public void onFluidLevel(org.bukkit.event.block.FluidLevelChangeEvent e) {
        e.setCancelled(true);
    }

    @EventHandler
    public void onEntityBlock(EntityChangeBlockEvent e) {
        if (!(e.getEntity() instanceof Player)) {
            e.setCancelled(true);
        }
    }
}
