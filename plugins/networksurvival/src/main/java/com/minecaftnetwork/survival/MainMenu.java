package com.minecaftnetwork.survival;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Botanic Menus: /menu junta en un solo lugar los comandos del Survival. Los botones salen de config (menu.botones):
 * nombre, icono, comando (sin /) y descripción. Java: menú de cofre; Bedrock: formulario (MenuForms).
 * Cada botón ejecuta el comando como si lo escribiera el jugador, así que respeta sus permisos.
 */
final class MainMenu implements Listener, TabExecutor {

    record Button(String name, Material icon, String command, String description) {}

    private static final int[] SLOTS = {
            10, 11, 12, 13, 14, 15, 16,
            19, 20, 21, 22, 23, 24, 25,
            28, 29, 30, 31, 32, 33, 34};
    private static final int INFO_SLOT = 4;

    private final NetworkSurvival plugin;

    MainMenu(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    List<Button> buttons() {
        List<Button> out = new ArrayList<>();
        for (Map<?, ?> m : plugin.getConfig().getMapList("menu.botones")) {
            Object name = m.get("nombre");
            Object cmd = m.get("comando");
            if (name == null || cmd == null) {
                continue;
            }
            Material icon = m.get("icono") == null ? null : Material.matchMaterial(String.valueOf(m.get("icono")));
            if (icon == null || !icon.isItem() || icon.isAir()) {
                icon = Material.PAPER;
            }
            String command = String.valueOf(cmd);
            if (command.startsWith("/")) {
                command = command.substring(1);
            }
            Object desc = m.get("descripcion");
            out.add(new Button(String.valueOf(name), icon, command, desc == null ? "" : String.valueOf(desc)));
        }
        return out;
    }

    private static final class Holder implements InventoryHolder {
        final Map<Integer, Button> slots = new HashMap<>();
        Inventory inv;

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    void open(Player p) {
        if (plugin.isBedrock(p)) {
            MenuForms.list(plugin, this, p);
            return;
        }
        Holder h = new Holder();
        h.inv = Bukkit.createInventory(h, 45, Botanic.MM.deserialize("<dark_green>❀ Botanic Survival"));
        ItemStack pane = icon(Material.GREEN_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 0; i < 45; i++) {
            if (i < 9 || i >= 36 || i % 9 == 0 || i % 9 == 8) {
                h.inv.setItem(i, pane);
            }
        }
        h.inv.setItem(INFO_SLOT, icon(Material.GOLD_INGOT, "<gold>" + p.getName(),
                List.of("<gray>Dinero: <gold>" + plugin.shop().money(plugin.shop().balance(p)), "<gray>Elige a dónde ir.")));
        List<Button> list = buttons();
        for (int i = 0; i < list.size() && i < SLOTS.length; i++) {
            Button b = list.get(i);
            List<String> lore = new ArrayList<>();
            if (!b.description().isEmpty()) {
                for (String d : b.description().split("\\|")) {
                    lore.add("<gray>" + d.trim());
                }
            }
            if (plugin.spawnRules().spawnOnly(b.command())) {
                lore.add("<gold>⌂ Solo en el spawn, con los aldeanos");
            }
            lore.add("<dark_gray>/" + b.command());
            h.inv.setItem(SLOTS[i], icon(b.icon(), b.name(), lore));
            h.slots.put(SLOTS[i], b);
        }
        p.openInventory(h.inv);
    }

    private static ItemStack icon(Material m, String name, List<String> lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(Botanic.MM.deserialize(name).decoration(TextDecoration.ITALIC, false));
        List<Component> l = new ArrayList<>();
        for (String s : lore) {
            l.add(Botanic.MM.deserialize(s).decoration(TextDecoration.ITALIC, false));
        }
        meta.lore(l);
        meta.addItemFlags(ItemFlag.values());
        it.setItemMeta(meta);
        return it;
    }

    void run(Player p, Button b) {
        p.closeInventory();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!plugin.spawnRules().deny(p, b.command())) {
                p.performCommand(b.command());
            }
        });
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder(false) instanceof Holder h)) {
            return;
        }
        e.setCancelled(true);
        if (e.getWhoClicked() instanceof Player p && e.getClickedInventory() == e.getView().getTopInventory()) {
            Button b = h.slots.get(e.getRawSlot());
            if (b != null) {
                run(p, b);
            }
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder(false) instanceof Holder) {
            e.setCancelled(true);
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (sender instanceof Player p) {
            open(p);
        } else {
            plugin.send(sender, "only-players");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return List.of();
    }
}
