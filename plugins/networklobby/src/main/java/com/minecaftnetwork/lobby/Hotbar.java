package com.minecaftnetwork.lobby;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Ítems de la hotbar, selector en cofre (Java) y ocultar jugadores. */
public final class Hotbar implements Listener {

    public static final String SELECTOR = "selector";
    public static final String VISIBILITY = "visibility";
    public static final String PARKOUR = "parkour";
    public static final String PROFILE = "profile";
    public static final String COSMETICS = "cosmetics";
    public static final String GADGET = "gadget";
    public static final String PVP = "pvp";
    public static final String PK_CHECKPOINT = "pk_checkpoint";
    public static final String PK_RESTART = "pk_restart";
    public static final String PK_LEAVE = "pk_leave";

    private final NetworkLobby plugin;
    private final NamespacedKey key;
    private final Set<UUID> hiding = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Long> cooldown = new HashMap<>();
    private final Map<UUID, Long> menuCooldown = new HashMap<>();

    public Hotbar(NetworkLobby plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "item");
    }

    /** Menú de cofre del selector. */
    static final class SelectorHolder implements InventoryHolder {
        final Map<Integer, Mode> slots = new HashMap<>();
        Inventory inventory;

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    ItemStack item(Material mat, String id, String name, List<String> lore) {
        ItemStack it = new ItemStack(mat);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(Msg.item(name));
        if (lore != null) {
            meta.lore(Msg.lore(lore));
        }
        meta.getPersistentDataContainer().set(key, PersistentDataType.STRING, id);
        it.setItemMeta(meta);
        return it;
    }

    String idOf(ItemStack it) {
        if (it == null || !it.hasItemMeta()) {
            return null;
        }
        return it.getItemMeta().getPersistentDataContainer().get(key, PersistentDataType.STRING);
    }

    public void giveLobbyItems(Player p) {
        var inv = p.getInventory();
        inv.clear();
        inv.setItem(0, item(Material.COMPASS, SELECTOR, Msg.raw("selector-item"),
                plugin.getConfig().getStringList("messages.selector-lore")));
        inv.setItem(1, profileItem(p));
        inv.setItem(4, item(Material.FEATHER, PARKOUR, Msg.raw("parkour-item"), null));
        inv.setItem(7, item(Material.ENDER_CHEST, COSMETICS, Msg.raw("cosmetics-item"),
                plugin.getConfig().getStringList("messages.cosmetics-lore")));
        boolean hidden = hiding.contains(p.getUniqueId());
        inv.setItem(8, item(hidden ? Material.GRAY_DYE : Material.LIME_DYE, VISIBILITY,
                Msg.raw(hidden ? "visibility-off" : "visibility-on"), null));
        if (plugin.pvp().enabled()) {
            ItemStack sword = item(Material.IRON_SWORD, PVP, Msg.raw("pvp-item"),
                    plugin.getConfig().getStringList("messages.pvp-lore"));
            ItemMeta sm = sword.getItemMeta();
            sm.setUnbreakable(true);
            sm.addItemFlags(org.bukkit.inventory.ItemFlag.HIDE_UNBREAKABLE, org.bukkit.inventory.ItemFlag.HIDE_ATTRIBUTES);
            sword.setItemMeta(sm);
            inv.setItem(plugin.pvp().slot(), sword);
        }
        giveGadget(p);
        plugin.cosmetics().applyHat(p);
        inv.setHeldItemSlot(0);
    }

    /** Casilla 3: el gadget elegido (o nada). */
    public void giveGadget(Player p) {
        if (plugin.isBuilder(p) || plugin.parkour().isRunning(p)) {
            return;
        }
        Cosmetics.Item g = plugin.cosmetics().active(p, Cosmetics.Category.GADGET);
        if (g == null) {
            p.getInventory().setItem(2, null);
            return;
        }
        ItemStack it = item(g.icon(), GADGET, g.name() + " <gray>(clic derecho)", List.of("<gray>" + g.description()));
        ItemMeta meta = it.getItemMeta();
        meta.setUnbreakable(true);
        meta.addItemFlags(org.bukkit.inventory.ItemFlag.HIDE_UNBREAKABLE, org.bukkit.inventory.ItemFlag.HIDE_ATTRIBUTES);
        it.setItemMeta(meta);
        p.getInventory().setItem(2, it);
    }

    private ItemStack profileItem(Player p) {
        ItemStack it = item(Material.PLAYER_HEAD, PROFILE, Msg.raw("profile-item"),
                plugin.getConfig().getStringList("messages.profile-lore"));
        org.bukkit.inventory.meta.SkullMeta meta = (org.bukkit.inventory.meta.SkullMeta) it.getItemMeta();
        meta.setOwningPlayer(p);
        it.setItemMeta(meta);
        return it;
    }

    public boolean isHiding(Player p) {
        return hiding.contains(p.getUniqueId());
    }

    public void giveParkourItems(Player p) {
        var inv = p.getInventory();
        inv.clear();
        inv.setItem(3, item(Material.HEAVY_WEIGHTED_PRESSURE_PLATE, PK_CHECKPOINT, Msg.raw("parkour-checkpoint-item"), null));
        inv.setItem(4, item(Material.CLOCK, PK_RESTART, Msg.raw("parkour-restart-item"), null));
        inv.setItem(5, item(Material.BARRIER, PK_LEAVE, Msg.raw("parkour-leave-item"), null));
        inv.setHeldItemSlot(4);
    }

    private boolean menuSpam(Player p) {
        long now = System.currentTimeMillis();
        Long last = menuCooldown.put(p.getUniqueId(), now);
        return last != null && now - last < 200;
    }

    private boolean spam(Player p) {
        long now = System.currentTimeMillis();
        Long last = cooldown.get(p.getUniqueId());
        if (last != null && now - last < 600) {
            return true;
        }
        cooldown.put(p.getUniqueId(), now);
        return false;
    }

    public void openSelector(Player p) {
        List<Mode> modes = plugin.modes();
        if (plugin.floodgate() && BedrockForms.isBedrock(p.getUniqueId())) {
            BedrockForms.selector(plugin, p, modes);
            return;
        }
        SelectorHolder holder = new SelectorHolder();
        int rows = Math.max(1, Math.min(6, plugin.getConfig().getInt("selector.rows", 3)));
        Inventory inv = Bukkit.createInventory(holder, rows * 9,
                Msg.MM.deserialize(plugin.getConfig().getString("selector.title", "Selector")));
        holder.inventory = inv;
        ItemStack glass = item(Material.BLACK_STAINED_GLASS_PANE, "glass", " ", null);
        for (int i = 0; i < inv.getSize(); i++) {
            inv.setItem(i, glass);
        }
        for (Mode m : modes) {
            if (m.slot() < 0 || m.slot() >= inv.getSize()) {
                continue;
            }
            List<String> lore = new java.util.ArrayList<>(m.description());
            lore.add("");
            if (Boolean.FALSE.equals(plugin.link().online(m.server()))) {
                lore.add(Msg.raw("npc-offline"));
            } else {
                lore.add(Msg.raw("players").replace("<count>", String.valueOf(plugin.link().count(m.server()))));
                lore.add(Msg.raw("click-to-play"));
            }
            inv.setItem(m.slot(), item(m.icon(), "mode:" + m.id(), m.name(), lore));
            holder.slots.put(m.slot(), m);
        }
        p.openInventory(inv);
        p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.6f, 1.2f);
    }

    public void toggleVisibility(Player p) {
        boolean nowHidden = !hiding.remove(p.getUniqueId());
        if (nowHidden) {
            hiding.add(p.getUniqueId());
        }
        for (Player other : Bukkit.getOnlinePlayers()) {
            if (other.equals(p)) {
                continue;
            }
            if (nowHidden && !other.hasPermission("networklobby.alwaysvisible")) {
                p.hidePlayer(plugin, other);
            } else {
                p.showPlayer(plugin, other);
            }
        }
        Msg.send(p, nowHidden ? "visibility-hidden" : "visibility-shown");
        p.getInventory().setItem(8, item(nowHidden ? Material.GRAY_DYE : Material.LIME_DYE, VISIBILITY,
                Msg.raw(nowHidden ? "visibility-off" : "visibility-on"), null));
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.6f, nowHidden ? 0.8f : 1.6f);
        plugin.pets().refreshVisibility(p);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player joined = e.getPlayer();
        for (UUID id : hiding) {
            Player viewer = Bukkit.getPlayer(id);
            if (viewer != null && !joined.hasPermission("networklobby.alwaysvisible")) {
                viewer.hidePlayer(plugin, joined);
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        hiding.remove(e.getPlayer().getUniqueId());
        cooldown.remove(e.getPlayer().getUniqueId());
        menuCooldown.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onUse(PlayerInteractEvent e) {
        if (AuthGate.locked(e.getPlayer())) {
            return;
        }
        if (e.getHand() != EquipmentSlot.HAND || e.getAction() == Action.PHYSICAL) {
            return;
        }
        String id = idOf(e.getItem());
        if (id == null) {
            return;
        }
        Player p = e.getPlayer();
        if (GADGET.equals(id) && plugin.gadgets().usesVanillaItem(p)) {
            // El gancho es una caña: se deja lanzar y recoger normalmente.
            e.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
            return;
        }
        e.setCancelled(true);
        if (PVP.equals(id) || (!GADGET.equals(id) && spam(p))) {
            return;
        }
        switch (id) {
            case SELECTOR -> openSelector(p);
            case VISIBILITY -> toggleVisibility(p);
            case PARKOUR -> plugin.parkour().teleportToStart(p);
            case PROFILE -> plugin.menus().openProfile(p);
            case COSMETICS -> plugin.menus().openCosmetics(p);
            case PK_CHECKPOINT -> plugin.parkour().toCheckpoint(p);
            case PK_RESTART -> plugin.parkour().restart(p);
            case PK_LEAVE -> plugin.parkour().leave(p, true);
            case GADGET -> plugin.gadgets().use(p);
            default -> { }
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) {
            return;
        }
        if (e.getView().getTopInventory().getHolder() instanceof Menu menu) {
            e.setCancelled(true);
            if (e.getClickedInventory() == e.getView().getTopInventory() && !menuSpam(p)) {
                menu.click(p, e.getSlot());
            }
            return;
        }
        if (e.getView().getTopInventory().getHolder() instanceof SelectorHolder holder) {
            e.setCancelled(true);
            if (e.getClickedInventory() == e.getView().getTopInventory()) {
                Mode m = holder.slots.get(e.getSlot());
                if (m != null) {
                    p.closeInventory();
                    plugin.join(p, m);
                }
            }
            return;
        }
        if (!plugin.isBuilder(p)) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getWhoClicked() instanceof Player p && !plugin.isBuilder(p)) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent e) {
        if (!plugin.isBuilder(e.getPlayer())) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onSwap(PlayerSwapHandItemsEvent e) {
        if (!plugin.isBuilder(e.getPlayer())) {
            e.setCancelled(true);
        }
    }
}
