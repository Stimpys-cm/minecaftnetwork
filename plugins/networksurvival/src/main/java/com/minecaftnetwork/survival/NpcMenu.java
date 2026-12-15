package com.minecaftnetwork.survival;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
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
 * Botanic NPCs: menú de cada aldeano. Al tocarlo se abre una ventana con lo que hace (texto) y sus opciones
 * (cofre en Java, formulario en Bedrock). Nada va al chat. Cada opción ejecuta un comando como el jugador.
 *
 * <p>En config: texto (líneas) y opciones (lista de {nombre, icono, comando, descripcion}); en descripcion, "|"
 * separa líneas.
 */
final class NpcMenu implements Listener {

    record Option(String name, Material icon, String command, List<String> description) {}

    /** Huecos de la fila del medio según cuántas opciones hay (centradas). */
    private static final int[][] LAYOUT = {
            {}, {13}, {12, 14}, {11, 13, 15}, {10, 12, 14, 16}, {11, 12, 13, 14, 15},
            {10, 11, 12, 14, 15, 16}, {10, 11, 12, 13, 14, 15, 16}};
    private static final int INFO_SLOT = 4;
    private static final int CLOSE_SLOT = 22;

    private final NetworkSurvival plugin;

    NpcMenu(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    static boolean hasMenu(ConfigurationSection n) {
        return n != null && (n.isList("opciones") || n.isList("texto"));
    }

    static List<Option> options(ConfigurationSection n) {
        List<Option> out = new ArrayList<>();
        for (Map<?, ?> m : n.getMapList("opciones")) {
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
            List<String> desc = new ArrayList<>();
            Object d = m.get("descripcion");
            if (d != null) {
                for (String line : String.valueOf(d).split("\\|")) {
                    desc.add(line.trim());
                }
            }
            out.add(new Option(String.valueOf(name), icon, command, desc));
            if (out.size() >= 7) {
                break;
            }
        }
        return out;
    }

    private static final class Holder implements InventoryHolder {
        final Map<Integer, Option> slots = new HashMap<>();
        Inventory inv;

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    void open(Player p, ConfigurationSection n) {
        String name = n.getString("nombre", "Aldeano");
        List<String> text = n.getStringList("texto");
        List<Option> opts = options(n);
        p.playSound(p.getLocation(), org.bukkit.Sound.ENTITY_VILLAGER_AMBIENT, 0.6f, 1.1f);
        if (plugin.isBedrock(p)) {
            NpcForms.open(plugin, p, name, text, opts);
            return;
        }
        Holder h = new Holder();
        h.inv = Bukkit.createInventory(h, 27, Botanic.MM.deserialize(name));
        ItemStack pane = icon(Material.GREEN_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 0; i < 27; i++) {
            h.inv.setItem(i, pane);
        }
        List<String> info = new ArrayList<>();
        for (String t : text) {
            info.add("<gray>" + t);
        }
        info.add("");
        info.add("<gray>Tu dinero: <gold>" + plugin.shop().money(plugin.shop().balance(p)));
        h.inv.setItem(INFO_SLOT, icon(Material.BOOK, name, info));
        int[] slots = LAYOUT[Math.min(opts.size(), 7)];
        for (int i = 0; i < slots.length; i++) {
            Option o = opts.get(i);
            List<String> lore = new ArrayList<>();
            for (String d : o.description()) {
                lore.add("<gray>" + d);
            }
            lore.add("");
            lore.add("<yellow>▸ Clic para elegir");
            h.inv.setItem(slots[i], icon(o.icon(), o.name(), lore));
            h.slots.put(slots[i], o);
        }
        h.inv.setItem(CLOSE_SLOT, icon(Material.BARRIER, "<red>Cerrar", List.of()));
        p.openInventory(h.inv);
    }

    static ItemStack icon(Material m, String name, List<String> lore) {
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

    /** Ejecuta la opción en el siguiente tick (fuera del evento del inventario). */
    void run(Player p, Option o) {
        p.closeInventory();
        Bukkit.getScheduler().runTask(plugin, () -> p.performCommand(o.command()));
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
        Option o = h.slots.get(e.getRawSlot());
        if (o != null) {
            run(p, o);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder(false) instanceof Holder) {
            e.setCancelled(true);
        }
    }
}
