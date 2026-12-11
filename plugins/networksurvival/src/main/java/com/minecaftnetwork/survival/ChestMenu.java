package com.minecaftnetwork.survival;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

/** Versión Java de un {@link Menu}: cofre de 27 huecos con su propio holder. Cancela todo clic y arrastre. */
final class ChestMenu implements Listener {

    /** Huecos de la fila del medio según cuántos botones hay (centrados). */
    private static final int[][] LAYOUT = {
            {}, {13}, {12, 14}, {11, 13, 15}, {10, 12, 14, 16}, {11, 12, 13, 14, 15},
            {10, 11, 12, 14, 15, 16}, {10, 11, 12, 13, 14, 15, 16}};
    private static final int INFO_SLOT = 4;
    private static final int CLOSE_SLOT = 22;

    private static final class Holder implements InventoryHolder {
        private Inventory inv;
        private final Map<Integer, Menu.Button> slots = new HashMap<>();

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    private final NetworkSurvival plugin;

    ChestMenu(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    void show(Player p, Menu menu) {
        Holder h = new Holder();
        h.inv = Bukkit.createInventory(h, 27, Botanic.MM.deserialize(menu.title()));
        ItemStack pane = NpcMenu.icon(Material.GREEN_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 0; i < 27; i++) {
            h.inv.setItem(i, pane);
        }
        List<String> text = menu.text(p);
        if (!text.isEmpty()) {
            List<String> info = new ArrayList<>();
            text.forEach(t -> info.add("<gray>" + t));
            h.inv.setItem(INFO_SLOT, NpcMenu.icon(Material.BOOK, menu.title(), info));
        }
        List<Menu.Button> buttons = menu.buttons(p);
        int[] slots = LAYOUT[Math.min(buttons.size(), LAYOUT.length - 1)];
        for (int i = 0; i < slots.length; i++) {
            Menu.Button b = buttons.get(i);
            List<String> lore = new ArrayList<>();
            b.description().forEach(d -> lore.add("<gray>" + d));
            lore.add("");
            lore.add("<yellow>▸ Clic para elegir");
            h.inv.setItem(slots[i], NpcMenu.icon(b.icon(), b.label(), lore));
            h.slots.put(slots[i], b);
        }
        h.inv.setItem(CLOSE_SLOT, NpcMenu.icon(Material.BARRIER, "<red>Cerrar", List.of()));
        p.openInventory(h.inv);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder(false) instanceof Holder h)) {
            return;
        }
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p) || e.getClickedInventory() != e.getView().getTopInventory()) {
            return;
        }
        if (e.getRawSlot() == CLOSE_SLOT) {
            p.closeInventory();
            return;
        }
        Menu.Button b = h.slots.get(e.getRawSlot());
        if (b != null) {
            p.closeInventory();
            // fuera del evento del inventario
            Bukkit.getScheduler().runTask(plugin, () -> b.action().accept(p));
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder(false) instanceof Holder) {
            e.setCancelled(true);
        }
    }
}
