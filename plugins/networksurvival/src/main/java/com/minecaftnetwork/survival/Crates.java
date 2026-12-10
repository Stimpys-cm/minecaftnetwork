package com.minecaftnetwork.survival;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitRunnable;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * Cajas con llaves (/cajas). Las llaves no son objetos (no se pueden duplicar ni perder): se guardan con el
 * jugador. Se ganan con la recompensa diaria, haciendo todas las misiones del día o las da un admin.
 * Abrir una caja gasta una llave, muestra una ruleta corta en pantalla y da un premio al azar según su peso.
 */
final class Crates implements Listener {

    private static final MiniMessage MM = Botanic.MM;

    record Prize(String name, int weight, double money, List<String> items, Map<String, Integer> keys) {}

    record Crate(String id, String name, Material icon, List<Prize> prizes, int totalWeight) {}

    private final NetworkSurvival plugin;
    private final Map<String, Crate> crates = new LinkedHashMap<>();
    private final Set<UUID> opening = new HashSet<>();
    private final Random random = new Random();

    Crates(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    void load() {
        crates.clear();
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("cajas");
        if (s == null) {
            return;
        }
        for (String id : s.getKeys(false)) {
            ConfigurationSection c = s.getConfigurationSection(id);
            if (c == null) {
                continue;
            }
            List<Prize> prizes = new ArrayList<>();
            int total = 0;
            for (Map<?, ?> m : c.getMapList("premios")) {
                int w = m.get("peso") instanceof Number n ? n.intValue() : 1;
                double money = m.get("dinero") instanceof Number n ? n.doubleValue() : 0;
                List<String> items = new ArrayList<>();
                if (m.get("objetos") instanceof List<?> l) {
                    l.forEach(o -> items.add(String.valueOf(o)));
                }
                for (String it : items) {
                    Material mat = Material.matchMaterial(it.trim().split("\\s+")[0]);
                    if (mat == null || !mat.isItem()) {
                        plugin.getLogger().warning("cajas." + id + ": objeto no válido " + it);
                    }
                }
                Map<String, Integer> keys = new HashMap<>();
                if (m.get("llaves") instanceof Map<?, ?> km) {
                    km.forEach((k, v) -> keys.put(String.valueOf(k), v instanceof Number n ? n.intValue() : 1));
                }
                String name = m.get("nombre") != null ? String.valueOf(m.get("nombre")) : "Premio";
                if (w > 0) {
                    prizes.add(new Prize(name, w, money, items, keys));
                    total += w;
                }
            }
            if (prizes.isEmpty()) {
                plugin.getLogger().warning("cajas." + id + ": no tiene premios");
                continue;
            }
            Material icon = Material.matchMaterial(c.getString("icono", "chest"));
            crates.put(id, new Crate(id, c.getString("nombre", id), icon == null ? Material.CHEST : icon, prizes, total));
        }
    }

    List<Crate> all() {
        return new ArrayList<>(crates.values());
    }

    Crate get(String id) {
        return crates.get(id);
    }

    int keys(UUID p, String crate) {
        return plugin.fun().data(p).keys.getOrDefault(crate, 0);
    }

    /** Da llaves (recompensas y /ns llave). Devuelve false si la caja no existe. */
    boolean giveKeys(UUID p, String crate, int n) {
        if (!crates.containsKey(crate) || n == 0) {
            return false;
        }
        PlayerStore.Data d = plugin.fun().data(p);
        d.keys.merge(crate, n, Integer::sum);
        if (d.keys.get(crate) <= 0) {
            d.keys.remove(crate);
        }
        plugin.fun().changed();
        Player online = Bukkit.getPlayer(p);
        if (online != null && n > 0) {
            plugin.send(online, "crate-key", "count", String.valueOf(n), "crate", crates.get(crate).name());
        }
        return true;
    }

    /** Gasta una llave y abre la caja con una ruleta de ~2 segundos. */
    void open(Player p, String id) {
        Crate c = crates.get(id);
        if (c == null) {
            return;
        }
        if (opening.contains(p.getUniqueId())) {
            return;
        }
        if (keys(p.getUniqueId(), id) <= 0) {
            plugin.send(p, "crate-no-key", "crate", c.name());
            return;
        }
        giveKeys(p.getUniqueId(), id, -1);
        Prize prize = roll(c);
        PlayerStore.Data d = plugin.fun().data(p.getUniqueId());
        d.cratesOpened++;
        plugin.fun().changed();
        opening.add(p.getUniqueId());
        p.closeInventory();
        // el premio se entrega ya (si se desconecta durante la ruleta no pierde nada); la ruleta es solo el show
        give(p, prize);
        new BukkitRunnable() {
            int step = 0;

            @Override
            public void run() {
                if (!p.isOnline()) {
                    opening.remove(p.getUniqueId());
                    cancel();
                    return;
                }
                if (step < 12) {
                    Prize show = step == 11 ? prize : c.prizes().get(random.nextInt(c.prizes().size()));
                    p.showTitle(Title.title(MM.deserialize(c.name()), MM.deserialize("<yellow>" + show.name()),
                            Title.Times.times(Duration.ZERO, Duration.ofMillis(800), Duration.ofMillis(300))));
                    p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.6f, 0.8f + step * 0.08f);
                    step++;
                    return;
                }
                announce(p, c, prize);
                opening.remove(p.getUniqueId());
                cancel();
            }
        }.runTaskTimer(plugin, 0L, 3L);
    }

    private Prize roll(Crate c) {
        int r = random.nextInt(c.totalWeight());
        for (Prize p : c.prizes()) {
            r -= p.weight();
            if (r < 0) {
                return p;
            }
        }
        return c.prizes().getLast();
    }

    private void give(Player p, Prize prize) {
        if (prize.money() > 0) {
            plugin.shop().pay(p, prize.money(), "caja", Botanic.MM.stripTags(prize.name()));
        }
        prize.keys().forEach((crate, n) -> giveKeys(p.getUniqueId(), crate, n));
        for (String it : prize.items()) {
            String[] a = it.trim().split("\\s+");
            Material m = Material.matchMaterial(a[0]);
            if (m == null || !m.isItem()) {
                continue;
            }
            int n = 1;
            if (a.length > 1) {
                try {
                    n = Math.max(1, Integer.parseInt(a[1]));
                } catch (NumberFormatException ignored) {
                    // cantidad 1
                }
            }
            for (ItemStack left : p.getInventory().addItem(new ItemStack(m, n)).values()) {
                p.getWorld().dropItemNaturally(p.getLocation(), left);
            }
        }
    }

    private void announce(Player p, Crate c, Prize prize) {
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1f);
        plugin.send(p, "crate-won", "crate", c.name(), "prize", prize.name());
        double chance = prize.weight() * 100.0 / c.totalWeight();
        if (chance <= plugin.getConfig().getDouble("cajas-anunciar-si-probabilidad-menor-que", 5)) {
            for (Player o : Bukkit.getOnlinePlayers()) {
                plugin.send(o, "crate-rare", "player", p.getName(), "prize", prize.name(), "crate", c.name());
            }
        }
    }

    // ------------------------------------------------------------------ menú (Java)

    static final class Menu implements InventoryHolder {
        final Map<Integer, String> slots = new HashMap<>();
        Inventory inv;

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    void menu(Player p) {
        if (plugin.isBedrock(p)) {
            CrateForms.list(plugin, this, p);
            return;
        }
        Menu m = new Menu();
        m.inv = Bukkit.createInventory(m, 27, MM.deserialize("<dark_green>Cajas"));
        ItemStack pane = item(Material.CYAN_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 0; i < 27; i++) {
            m.inv.setItem(i, pane);
        }
        int[] slots = {10, 12, 14, 16, 11, 13, 15};
        int k = 0;
        for (Crate c : crates.values()) {
            if (k >= slots.length) {
                break;
            }
            List<String> lore = new ArrayList<>();
            lore.add("<gray>Tus llaves: <yellow>" + keys(p.getUniqueId(), c.id()));
            lore.add("");
            lore.add("<gray>Puede tocar:");
            for (Prize pr : c.prizes()) {
                lore.add("<dark_gray>• <white>" + pr.name() + " <dark_gray>(" + String.format("%.1f", pr.weight() * 100.0 / c.totalWeight()) + "%)");
            }
            lore.add("");
            lore.add(keys(p.getUniqueId(), c.id()) > 0 ? "<green>Clic para abrir" : "<red>Necesitas una llave");
            m.inv.setItem(slots[k], item(c.icon(), c.name(), lore));
            m.slots.put(slots[k++], c.id());
        }
        m.inv.setItem(22, item(Material.TRIPWIRE_HOOK, "<yellow>¿Cómo consigo llaves?",
                List.of("<gray>Racha de 7 días con <yellow>/diario", "<gray>Hacer todas las <yellow>/misiones</yellow> del día",
                        "<gray>Eventos y premios del staff")));
        p.openInventory(m.inv);
    }

    private static ItemStack item(Material mat, String name, List<String> lore) {
        ItemStack it = new ItemStack(mat);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(MM.deserialize(name).decoration(TextDecoration.ITALIC, false));
        List<Component> l = new ArrayList<>();
        for (String s : lore) {
            l.add(MM.deserialize(s).decoration(TextDecoration.ITALIC, false));
        }
        meta.lore(l);
        it.setItemMeta(meta);
        return it;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder(false) instanceof Menu m)) {
            return;
        }
        e.setCancelled(true);
        if (e.getWhoClicked() instanceof Player p && e.getClickedInventory() == e.getView().getTopInventory()) {
            String id = m.slots.get(e.getRawSlot());
            if (id != null) {
                Bukkit.getScheduler().runTask(plugin, () -> open(p, id));
            }
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder(false) instanceof Menu) {
            e.setCancelled(true);
        }
    }
}
