package com.minecaftnetwork.survival;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;

/**
 * Ranuras de accesorios (T2.6). Los accesorios ya no funcionan desde el inventario: se ponen en una de las
 * {@code accesorios.maximo-activos} ranuras (máx. 6) del menú /accesorios y se guardan en la tabla {@code accessories}.
 * Poner uno lo saca del inventario; quitarlo lo devuelve (o al buzón si no cabe). Sin MariaDB sigue el modo viejo
 * (desde el inventario), para no dejar a nadie sin sus efectos.
 */
final class AccessorySlots implements Listener {

    private final NetworkSurvival plugin;
    /** jugador → ranura → id del accesorio. Solo jugadores conectados y ya cargados. */
    private final Map<UUID, TreeMap<Integer, String>> slots = new ConcurrentHashMap<>();
    private final Set<UUID> busy = new HashSet<>();

    AccessorySlots(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    private AsyncDb db() {
        return plugin.dataLayer() == null ? null : plugin.dataLayer().db();
    }

    /** ¿Se usan las ranuras? (hace falta MariaDB). */
    boolean enabled() {
        return db() != null;
    }

    int count() {
        return Math.max(1, Math.min(6, plugin.getConfig().getInt("accesorios.maximo-activos", 3)));
    }

    void start() {
        Bukkit.getOnlinePlayers().forEach(p -> load(p.getUniqueId()));
    }

    /** Accesorios puestos, en orden de ranura (vacío mientras carga). */
    Set<String> equipped(Player p) {
        Map<Integer, String> m = slots.get(p.getUniqueId());
        if (m == null) {
            return Set.of();
        }
        Set<String> out = new LinkedHashSet<>();
        m.forEach((slot, id) -> {
            if (slot < count()) {
                out.add(id);
            }
        });
        return out;
    }

    // ------------------------------------------------------------------ cargar

    private void load(UUID id) {
        AsyncDb db = db();
        if (db == null) {
            return;
        }
        db.onMain(db.query(c -> {
            TreeMap<Integer, String> out = new TreeMap<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT slot, accessory FROM accessories WHERE uuid = ?")) {
                ps.setBytes(1, EconomyStore.bytes(id));
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.put(rs.getInt(1), rs.getString(2));
                    }
                }
            }
            return out;
        }), map -> {
            Player p = Bukkit.getPlayer(id);
            if (p == null) {
                return;
            }
            slots.put(id, map);
            if (map.size() < count() && carried(p).stream().anyMatch(a -> !map.containsValue(a))) {
                plugin.send(p, "accessory-slots-hint");
            }
        }, "accesorios de " + id);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        load(e.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        slots.remove(e.getPlayer().getUniqueId());
    }

    /** Accesorios (ids distintos) que lleva en el inventario. */
    private List<String> carried(Player p) {
        Set<String> out = new LinkedHashSet<>();
        for (ItemStack it : p.getInventory().getContents()) {
            String a = plugin.items().accessoryOf(it);
            if (a != null) {
                out.add(a);
            }
        }
        return new ArrayList<>(out);
    }

    // ------------------------------------------------------------------ poner y quitar

    void equip(Player p, int slot, String id) {
        UUID uid = p.getUniqueId();
        TreeMap<Integer, String> mine = slots.get(uid);
        if (!enabled() || mine == null || slot < 0 || slot >= count() || mine.containsKey(slot) || mine.containsValue(id)) {
            plugin.send(p, "accessory-slot-cannot");
            return;
        }
        if (!busy.add(uid)) {
            return;
        }
        ItemStack taken = takeOne(p, id);
        if (taken == null) {
            busy.remove(uid);
            plugin.send(p, "accessory-slot-cannot");
            return;
        }
        mine.put(slot, id);   // en memoria ya, para que no se pueda poner dos veces
        db().query(c -> {
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO accessories (uuid, slot, accessory) VALUES (?, ?, ?)")) {
                ps.setBytes(1, EconomyStore.bytes(uid));
                ps.setInt(2, slot);
                ps.setString(3, id);
                return ps.executeUpdate();
            }
        }).whenComplete((n, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            busy.remove(uid);
            if (err != null) {
                mine.remove(slot, id);
                giveBack(uid, taken, "accesorio-no-guardado");
                plugin.getLogger().warning("Accesorios: no se pudo guardar " + id + " de " + p.getName() + ": " + AsyncDb.unwrap(err).getMessage());
                if (p.isOnline()) {
                    plugin.send(p, "accessory-slot-cannot");
                }
                return;
            }
            if (p.isOnline()) {
                p.playSound(p.getLocation(), Sound.ITEM_ARMOR_EQUIP_GOLD, 1f, 1.2f);
                plugin.send(p, "accessory-equipped", "accessory", Botanic.MM.stripTags(plugin.items().accessoryName(id)),
                        "slot", String.valueOf(slot + 1));
            }
        }));
    }

    void unequip(Player p, int slot) {
        UUID uid = p.getUniqueId();
        TreeMap<Integer, String> mine = slots.get(uid);
        String id = mine == null ? null : mine.get(slot);
        if (!enabled() || id == null || !busy.add(uid)) {
            return;
        }
        db().query(c -> {
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM accessories WHERE uuid = ? AND slot = ? AND accessory = ?")) {
                ps.setBytes(1, EconomyStore.bytes(uid));
                ps.setInt(2, slot);
                ps.setString(3, id);
                return ps.executeUpdate();
            }
        }).whenComplete((n, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            busy.remove(uid);
            if (err != null || n == null || n != 1) {
                if (err != null) {
                    plugin.getLogger().warning("Accesorios: no se pudo quitar " + id + " de " + p.getName() + ": " + AsyncDb.unwrap(err).getMessage());
                }
                if (p.isOnline()) {
                    plugin.send(p, "accessory-slot-cannot");
                }
                return;
            }
            mine.remove(slot, id);
            giveBack(uid, plugin.items().accessory(id), "accesorio-quitado");
            if (p.isOnline()) {
                plugin.send(p, "accessory-unequipped", "accessory", Botanic.MM.stripTags(plugin.items().accessoryName(id)));
            }
        }));
    }

    private ItemStack takeOne(Player p, String id) {
        ItemStack[] contents = p.getInventory().getContents();
        for (int i = 0; i < contents.length; i++) {
            ItemStack it = contents[i];
            if (id.equals(plugin.items().accessoryOf(it))) {
                ItemStack one = it.clone();
                one.setAmount(1);
                it.setAmount(it.getAmount() - 1);
                p.getInventory().setItem(i, it.getAmount() <= 0 ? null : it);
                return one;
            }
        }
        return null;
    }

    private void giveBack(UUID uid, ItemStack item, String source) {
        Player p = Bukkit.getPlayer(uid);
        if (p == null) {
            plugin.mailbox().send(uid, item, source);
            return;
        }
        p.getInventory().addItem(item).values().forEach(left -> {
            plugin.mailbox().send(uid, left, source);
            plugin.send(p, "accessory-to-mailbox");
        });
    }

    // ------------------------------------------------------------------ menús

    void open(Player p) {
        if (!enabled()) {
            plugin.items().openCraft(p);   // sin MariaDB: el menú de siempre
            return;
        }
        if (!slots.containsKey(p.getUniqueId())) {
            load(p.getUniqueId());   // por si entró antes de que MariaDB estuviera lista
            plugin.send(p, "accessory-loading");
            return;
        }
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<dark_green>Tus accesorios";
            }

            @Override
            List<String> text(Player viewer) {
                return List.of("Pon hasta " + count() + " accesorios en tus ranuras para tener sus efectos.",
                        "Toca una ranura vacía para poner uno que lleves; toca una llena para quitarlo.");
            }

            @Override
            List<Button> buttons(Player viewer) {
                List<Button> out = new ArrayList<>();
                Map<Integer, String> mine = slots.getOrDefault(viewer.getUniqueId(), new TreeMap<>());
                for (int i = 0; i < count(); i++) {
                    int slot = i;
                    String id = mine.get(i);
                    if (id == null) {
                        out.add(new Button("<gray>Ranura " + (i + 1) + ": <white>vacía", Material.GRAY_STAINED_GLASS_PANE,
                                List.of("Toca para poner un accesorio"), v -> choose(v, slot)));
                    } else {
                        out.add(new Button("<green>Ranura " + (i + 1) + ": <white>" + Botanic.MM.stripTags(plugin.items().accessoryName(id)),
                                Items.ACCESSORY_BASE, List.of("Toca para quitarlo (vuelve a tu inventario)"), v -> unequip(v, slot)));
                    }
                }
                out.add(new Button("<light_purple>Fabricar accesorios", Material.ANVIL,
                        List.of("Con el Joyero, en el spawn"), v -> {
                            if (!plugin.spawnRules().deny(v, "accesorios fabricar")) {
                                plugin.items().openCraft(v);
                            }
                        }));
                return out;
            }
        });
    }

    /** Elegir qué accesorio del inventario va en la ranura. */
    private void choose(Player p, int slot) {
        Map<Integer, String> mine = slots.getOrDefault(p.getUniqueId(), new TreeMap<>());
        List<String> options = new ArrayList<>();
        for (String id : carried(p)) {
            if (!mine.containsValue(id)) {
                options.add(id);
            }
        }
        if (options.isEmpty()) {
            plugin.send(p, "accessory-none-carried");
            return;
        }
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<dark_green>Ranura " + (slot + 1);
            }

            @Override
            List<String> text(Player viewer) {
                return List.of("Elige el accesorio que quieres poner.");
            }

            @Override
            List<Button> buttons(Player viewer) {
                List<Button> out = new ArrayList<>();
                for (int i = 0; i < options.size() && i < 7; i++) {
                    String id = options.get(i);
                    out.add(new Button("<white>" + Botanic.MM.stripTags(plugin.items().accessoryName(id)), Items.ACCESSORY_BASE,
                            List.of("Toca para ponerlo"), v -> equip(v, slot, id)));
                }
                return out;
            }
        });
    }
}
