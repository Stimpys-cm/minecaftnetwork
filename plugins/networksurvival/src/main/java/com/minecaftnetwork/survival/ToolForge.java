package com.minecaftnetwork.survival;

import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.player.PlayerItemMendEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

/**
 * Forjador (T2.5): cada herramienta Botanic lleva un UUID en su PDC y una fila en {@code tool_registry} (dueño, nivel,
 * desgaste). Sin Reparación (Mending): no repara con XP ni se le puede poner en el yunque; el desgaste se arregla
 * pagando con /reparar (cofre en Java, formulario en Bedrock).
 */
final class ToolForge implements Listener, TabExecutor {

    private final NetworkSurvival plugin;
    private final NamespacedKey uuidKey;

    ToolForge(NetworkSurvival plugin) {
        this.plugin = plugin;
        this.uuidKey = new NamespacedKey(plugin, "tool_uuid");
    }

    private AsyncDb db() {
        return plugin.dataLayer() == null ? null : plugin.dataLayer().db();
    }

    // ------------------------------------------------------------------ registro

    UUID idOf(ItemStack it) {
        if (it == null || !it.hasItemMeta()) {
            return null;
        }
        String s = it.getItemMeta().getPersistentDataContainer().get(uuidKey, PersistentDataType.STRING);
        try {
            return s == null ? null : UUID.fromString(s);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Pone UUID a la herramienta de la mano si no tiene, y la anota (o actualiza) en el registro. */
    void register(Player p, ItemStack hand) {
        String type = plugin.tools().idOf(hand);
        if (type == null) {
            return;
        }
        UUID id = idOf(hand);
        if (id == null) {
            id = UUID.randomUUID();
            ItemMeta meta = hand.getItemMeta();
            meta.getPersistentDataContainer().set(uuidKey, PersistentDataType.STRING, id.toString());
            hand.setItemMeta(meta);
            p.getInventory().setItemInMainHand(hand);
        }
        int tier = plugin.tools().levelOf(hand);
        int wear = hand.getItemMeta() instanceof Damageable d ? d.getDamage() : 0;
        Integer uses = hand.getItemMeta().getPersistentDataContainer().get(new NamespacedKey(plugin, "tool_uses"), PersistentDataType.INTEGER);
        AsyncDb db = db();
        if (db == null) {
            return;
        }
        UUID tool = id;
        UUID owner = p.getUniqueId();
        long now = System.currentTimeMillis();
        db.query(c -> {
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO tool_registry (tool_id, owner, tool_type, tier, wear, uses_left, created_at, last_seen_holder) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?) ON DUPLICATE KEY UPDATE tier = VALUES(tier), wear = VALUES(wear), "
                    + "uses_left = VALUES(uses_left), last_seen_holder = VALUES(last_seen_holder)")) {
                ps.setBytes(1, EconomyStore.bytes(tool));
                ps.setBytes(2, EconomyStore.bytes(owner));
                ps.setString(3, type.toUpperCase(Locale.ROOT));
                ps.setInt(4, tier);
                ps.setInt(5, Math.max(0, wear));
                if (uses == null) {
                    ps.setNull(6, java.sql.Types.INTEGER);
                } else {
                    ps.setInt(6, uses);
                }
                ps.setTimestamp(7, new Timestamp(now));
                ps.setBytes(8, EconomyStore.bytes(owner));
                return ps.executeUpdate();
            }
        }).exceptionally(e -> {
            plugin.getLogger().warning("Herramientas: no se pudo anotar " + tool + ": " + AsyncDb.unwrap(e).getMessage());
            return 0;
        });
    }

    /** La primera vez que se usa una herramienta sin UUID (las de antes de T2.5) se registra. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        ItemStack hand = e.getPlayer().getInventory().getItemInMainHand();
        if (plugin.tools().idOf(hand) != null && idOf(hand) == null) {
            register(e.getPlayer(), hand);
        }
    }

    // ------------------------------------------------------------------ sin Mending

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMend(PlayerItemMendEvent e) {
        if (plugin.tools().idOf(e.getItem()) != null) {
            e.setCancelled(true);   // la XP va al jugador, no a la herramienta
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onAnvil(PrepareAnvilEvent e) {
        ItemStack result = e.getResult();
        if (result != null && plugin.tools().idOf(result) != null && result.containsEnchantment(Enchantment.MENDING)) {
            e.setResult(null);
        }
    }

    // ------------------------------------------------------------------ /reparar

    private double cost(int tier, int damage) {
        var c = plugin.getConfig();
        Map<Integer, Double> base = new HashMap<>();
        for (int t = 1; t <= 3; t++) {
            base.put(t, c.getDouble("reparacion.costo-base.nivel-" + t, t == 3 ? 1000 : t == 2 ? 500 : 200));
        }
        return ToolRules.repairCost(tier, damage, base, c.getDouble("reparacion.costo-por-1000-desgaste", 400),
                c.getDouble("reparacion.costo-maximo", 3000));
    }

    void open(Player p) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        String type = plugin.tools().idOf(hand);
        if (type == null || "varita".equals(type)) {
            plugin.send(p, "repair-hold-tool");
            return;
        }
        int damage = hand.getItemMeta() instanceof Damageable d ? d.getDamage() : 0;
        int max = hand.getType().getMaxDurability();
        int tier = plugin.tools().levelOf(hand);
        double base = cost(tier, damage);
        // T3.5: el Taller de la ciudad abarata la reparación a sus ciudadanos
        double factor = (plugin.cityUpkeep() == null ? 1.0 : plugin.cityUpkeep().repairFactor(p))
                * (plugin.nations() == null ? 1.0 : plugin.nations().repairFactor(p));   // T5.4: Forja Ancestral
        double price = Math.round(base * factor * 100) / 100.0;
        if (damage <= 0) {
            plugin.send(p, "repair-not-needed");
            return;
        }
        String name = Botanic.MM.stripTags(plugin.tools().name(type)) + " " + Tools.roman(tier);
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<dark_green>Forjador";
            }

            @Override
            List<String> text(Player viewer) {
                return List.of(name, "Desgaste: " + damage + " de " + max + ".", "Reparar cuesta " + plugin.shop().money(price) + ".");
            }

            @Override
            List<Button> buttons(Player viewer) {
                return List.of(new Button("<green>Reparar por " + plugin.shop().money(price), Material.ANVIL, List.of("Queda como nueva."),
                                pl -> repair(pl, hand.clone(), price)),
                        new Button("<gray>Cancelar", Material.ARROW, List.of(), pl -> { }));
            }
        });
    }

    /** Repara si sigue teniendo la misma herramienta en la mano, con el mismo desgaste. */
    private void repair(Player p, ItemStack expected, double price) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (!hand.isSimilar(expected)) {
            plugin.send(p, "repair-hold-tool");
            return;
        }
        if (!plugin.shop().withdraw(p, price, "herramienta-reparacion", plugin.tools().idOf(hand))) {
            plugin.send(p, "shop-no-money", "price", plugin.shop().money(price), "balance", plugin.shop().money(plugin.shop().balance(p)));
            return;
        }
        ItemMeta meta = hand.getItemMeta();
        if (meta instanceof Damageable d) {
            d.setDamage(0);
        }
        meta.removeEnchant(Enchantment.MENDING);
        hand.setItemMeta(meta);
        p.getInventory().setItemInMainHand(hand);
        register(p, hand);
        p.playSound(p.getLocation(), Sound.BLOCK_ANVIL_USE, 0.8f, 1.1f);
        plugin.send(p, "repair-done", "precio", plugin.shop().money(price));
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] args) {
        if (!(s instanceof Player p)) {
            plugin.send(s, "only-players");
            return true;
        }
        open(p);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] args) {
        return List.of();
    }
}
