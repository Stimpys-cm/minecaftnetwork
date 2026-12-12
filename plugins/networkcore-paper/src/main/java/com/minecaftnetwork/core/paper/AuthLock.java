package com.minecaftnetwork.core.paper;

import io.papermc.paper.event.player.AsyncChatEvent;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerToggleFlightEvent;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Jugadores que todavía no iniciaron sesión en la network (/login o /register en el proxy).
 * El proxy avisa por el canal mcn:auth ("lock" / "unlock"); mientras tanto el jugador queda quieto, a ciegas,
 * sin chat, sin comandos, sin abrir menús ni tocar nada. Los clientes no pueden mandar este canal: el proxy lo filtra.
 * Otros plugins (NetworkLobby) pueden mirar el metadato {@value #METADATA}.
 */
public final class AuthLock implements Listener, PluginMessageListener {

    public static final String CHANNEL = "mcn:auth";
    public static final String METADATA = "mcn-auth-locked";

    private final JavaPlugin plugin;
    private final Set<UUID> locked = ConcurrentHashMap.newKeySet();

    public AuthLock(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        if (!CHANNEL.equals(channel)) {
            return;
        }
        String action;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(message))) {
            action = in.readUTF();
        } catch (IOException e) {
            return;
        }
        if ("lock".equals(action)) {
            lock(player);
        } else if ("unlock".equals(action)) {
            unlock(player);
        }
    }

    public boolean isLocked(Player p) {
        return locked.contains(p.getUniqueId());
    }

    private void lock(Player p) {
        if (!locked.add(p.getUniqueId())) {
            return;
        }
        p.setMetadata(METADATA, new FixedMetadataValue(plugin, true));
        p.closeInventory();
        p.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, PotionEffect.INFINITE_DURATION, 0, false, false, false));
    }

    private void unlock(Player p) {
        if (!locked.remove(p.getUniqueId())) {
            return;
        }
        p.removeMetadata(METADATA, plugin);
        clearBlindness(p);
    }

    /** Solo quita la ceguera infinita que pone este bloqueo (no la de pociones normales). */
    private static void clearBlindness(Player p) {
        PotionEffect e = p.getPotionEffect(PotionEffectType.BLINDNESS);
        if (e != null && e.isInfinite()) {
            p.removePotionEffect(PotionEffectType.BLINDNESS);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent e) {
        // Si el servidor se cerró con alguien bloqueado, la ceguera quedó guardada: se limpia al entrar.
        if (!isLocked(e.getPlayer())) {
            clearBlindness(e.getPlayer());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        if (locked.remove(p.getUniqueId())) {
            p.removeMetadata(METADATA, plugin);
            clearBlindness(p);
        }
    }

    // ------------------------------------------------------------------ bloqueos

    private boolean block(Player p, Cancellable event) {
        if (isLocked(p)) {
            event.setCancelled(true);
            return true;
        }
        return false;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onMove(PlayerMoveEvent e) {
        if (isLocked(e.getPlayer()) && e.hasChangedPosition()) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent e) {
        block(e.getPlayer(), e);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        block(e.getPlayer(), e);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteract(PlayerInteractEvent e) {
        block(e.getPlayer(), e);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        block(e.getPlayer(), e);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onAttack(PrePlayerAttackEntityEvent e) {
        block(e.getPlayer(), e);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onOpen(InventoryOpenEvent e) {
        if (e.getPlayer() instanceof Player p) {
            block(p, e);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(InventoryClickEvent e) {
        if (e.getWhoClicked() instanceof Player p) {
            block(p, e);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrop(PlayerDropItemEvent e) {
        block(e.getPlayer(), e);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onSwap(PlayerSwapHandItemsEvent e) {
        block(e.getPlayer(), e);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onFlight(PlayerToggleFlightEvent e) {
        block(e.getPlayer(), e);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPickup(EntityPickupItemEvent e) {
        if (e.getEntity() instanceof Player p) {
            block(p, e);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p) {
            block(p, e);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDamageOther(EntityDamageByEntityEvent e) {
        if (e.getDamager() instanceof Player p) {
            block(p, e);
        }
    }
}
