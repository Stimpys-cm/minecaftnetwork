package com.minecaftnetwork.survival;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.minecart.StorageMinecart;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.world.LootGenerateEvent;
import org.bukkit.inventory.InventoryHolder;

/**
 * Ventajas del Explorador (T2.6): dinero al abrir por primera vez un cofre de estructura (los que tienen tabla de
 * botín: el juego solo la genera una vez) y más daño a los jefes. Las demás vocaciones dan su bonus en Shop,
 * MobRewards, Items y Progress.
 */
final class VocationEffects implements Listener {

    private final NetworkSurvival plugin;

    VocationEffects(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLoot(LootGenerateEvent e) {
        if (e.isPlugin() || !(e.getEntity() instanceof Player p) || !plugin.progress().isVocation(p, "explorador")) {
            return;
        }
        InventoryHolder holder = e.getInventoryHolder();
        if (!(holder instanceof org.bukkit.block.Container) && !(holder instanceof StorageMinecart)) {
            return;
        }
        List<Integer> range = plugin.getConfig().getIntegerList("profesiones.explorador.pago-cofre-estructura");
        int min = range.isEmpty() ? 50 : range.get(0);
        int max = range.size() < 2 ? min : Math.max(min, range.get(1));
        int amount = min + ThreadLocalRandom.current().nextInt(max - min + 1);
        if (amount <= 0) {
            return;
        }
        double paid = plugin.shop().pay(p, amount, "explorador-cofre", e.getLootTable().getKey().getKey());
        if (paid > 0) {
            plugin.send(p, "vocation-explorer-chest", "money", plugin.shop().money(paid));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBossDamage(EntityDamageByEntityEvent e) {
        if (plugin.bosses() == null || !plugin.bosses().isBoss(e.getEntity())) {
            return;
        }
        Entity d = e.getDamager();
        Player p = d instanceof Player pl ? pl : d instanceof Projectile pr && pr.getShooter() instanceof Player p2 ? p2 : null;
        if (p == null || !plugin.progress().isVocation(p, "explorador")) {
            return;
        }
        double bonus = Math.max(0, Math.min(1, plugin.getConfig().getDouble("profesiones.explorador.bonus-dano-jefes", 0.10)));
        e.setDamage(e.getDamage() * (1 + bonus));
    }
}
