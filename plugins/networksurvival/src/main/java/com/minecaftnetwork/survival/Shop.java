package com.minecaftnetwork.survival;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.RegisteredServiceProvider;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Tienda de minerales del Mercado: comprar y vender por dinero del Survival (EssentialsX vía Vault).
 * Java: menú de cofre (clic izquierdo compra, derecho vende, con Shift x16 / todo).
 * Bedrock: formularios nativos (ShopForms, solo si Floodgate está instalado).
 * También: /vender mano|todo y dinero por matar monstruos (con límite por hora).
 */
final class Shop implements Listener {

    static final String NPC_TAG = "mcn_shop";
    private static final MiniMessage MM = Botanic.MM;

    record Entry(Material material, String name, double buy, double sell) {}

    private final NetworkSurvival plugin;
    private final Map<Material, Entry> entries = new LinkedHashMap<>();
    private final Map<UUID, double[]> mobEarnings = new HashMap<>();   // [ganado esta hora, hora]
    private Economy economy;

    Shop(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    void load() {
        entries.clear();
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("shop.items");
        if (s == null) {
            return;
        }
        for (String k : s.getKeys(false)) {
            Material m = Material.matchMaterial(k);
            if (m == null || !m.isItem()) {
                plugin.getLogger().warning("shop.items: objeto no válido " + k);
                continue;
            }
            entries.put(m, new Entry(m, s.getString(k + ".name", k), s.getDouble(k + ".buy", 0), s.getDouble(k + ".sell", 0)));
        }
    }

    List<Entry> entries() {
        return new ArrayList<>(entries.values());
    }

    /** Busca por id de Minecraft (diamond, raw_iron...) o por el nombre en español (sin importar mayúsculas). */
    Entry find(String text) {
        Material m = Material.matchMaterial(text);
        if (m != null && entries.containsKey(m)) {
            return entries.get(m);
        }
        String t = text.replace('_', ' ').toLowerCase(java.util.Locale.ROOT);
        for (Entry e : entries.values()) {
            if (e.name().toLowerCase(java.util.Locale.ROOT).equals(t)) {
                return e;
            }
        }
        return null;
    }

    /** Ids para autocompletar. */
    List<String> ids() {
        List<String> out = new ArrayList<>();
        for (Material m : entries.keySet()) {
            out.add(m.getKey().getKey());
        }
        return out;
    }

    /** Lista de precios en el chat. */
    void prices(org.bukkit.command.CommandSender to) {
        to.sendMessage(MM.deserialize("<dark_green><bold>Precios del Mercado</bold></dark_green> <dark_gray>(compra · venta)"));
        for (Entry e : entries.values()) {
            to.sendMessage(MM.deserialize("<dark_gray>• <white>" + e.name() + " <dark_gray>(" + e.material().getKey().getKey() + ")  "
                    + (e.buy() > 0 ? "<gold>" + money(e.buy()) : "<dark_gray>-") + " <dark_gray>· "
                    + (e.sell() > 0 ? "<green>" + money(e.sell()) : "<dark_gray>-")));
        }
    }

    /** Cambia o agrega un precio y lo guarda en config.yml. */
    void setPrice(Material m, double buy, double sell) {
        String base = "shop.items." + m.getKey().getKey();
        if (!plugin.getConfig().isSet(base + ".name")) {
            plugin.getConfig().set(base + ".name", m.getKey().getKey().replace('_', ' '));
        }
        plugin.getConfig().set(base + ".buy", buy);
        plugin.getConfig().set(base + ".sell", sell);
        plugin.saveConfig();
        load();
    }

    boolean remove(Material m) {
        String base = "shop.items." + m.getKey().getKey();
        if (!plugin.getConfig().isSet(base)) {
            return false;
        }
        plugin.getConfig().set(base, null);
        plugin.saveConfig();
        load();
        return true;
    }

    boolean hasEconomy() {
        return eco() != null;
    }

    /** Botanic Economy si está activa (T1.1); si no, null y se usa Vault como antes. */
    private EconomyService own() {
        EconomyService e = plugin.economy();
        return e != null && e.active() ? e : null;
    }

    String economyName() {
        Economy e = eco();
        return e == null ? "ninguna" : e.getName();
    }

    private Economy eco() {
        EconomyService own = own();
        if (own != null) {
            return own.vault();   // siempre la propia, aunque antes se haya guardado la de EssentialsX
        }
        if (economy == null) {
            try {
                RegisteredServiceProvider<Economy> rsp = Bukkit.getServicesManager().getRegistration(Economy.class);
                if (rsp != null) {
                    economy = rsp.getProvider();
                }
            } catch (NoClassDefFoundError ignored) {
                // sin Vault/VaultUnlocked no hay economía
            }
        }
        return economy;
    }

    /** Cobra al jugador si tiene suficiente, y lo anota en el registro de economía. */
    boolean withdraw(Player p, double amount, String type, String detail) {
        EconomyService own = own();
        if (own != null) {
            long cents = EconomyService.cents(amount);
            boolean ok = cents > 0 && own.withdraw(p.getUniqueId(), cents, reason(type), detail) == Accounts.Result.OK;
            if (ok) {
                plugin.ledger().log(p, type, -amount, detail);
            }
            return ok;
        }
        Economy e = eco();
        boolean ok = e != null && e.has(p, amount) && e.withdrawPlayer(p, amount).transactionSuccess();
        if (ok) {
            plugin.ledger().log(p, type, -amount, detail);
        }
        return ok;
    }

    /** Paga a un jugador aunque no esté conectado (subastas, tiendas). */
    boolean payOffline(org.bukkit.OfflinePlayer p, double amount, String type, String detail) {
        EconomyService own = own();
        if (own != null) {
            long cents = EconomyService.cents(amount);
            own.ensureAccount(p.getUniqueId());
            if (cents > 0 && own.deposit(p.getUniqueId(), cents, reason(type), detail) == Accounts.Result.OK) {
                plugin.ledger().log(p.getUniqueId(), p.getName(), type, amount, detail);
                return true;
            }
            return false;
        }
        Economy e = eco();
        if (e != null && amount > 0 && e.depositPlayer(p, amount).transactionSuccess()) {
            plugin.ledger().log(p.getUniqueId(), p.getName(), type, amount, detail);
            return true;
        }
        return false;
    }

    /** Paga dinero del servidor (recompensas). Sin economía no hace nada. */
    void pay(Player p, double amount, String type, String detail) {
        EconomyService own = own();
        if (own != null) {
            long cents = EconomyService.cents(amount);
            if (cents > 0 && own.deposit(p.getUniqueId(), cents, reason(type), detail) == Accounts.Result.OK) {
                plugin.ledger().log(p, type, amount, detail);
            }
            return;
        }
        Economy e = eco();
        if (e != null && amount > 0 && e.depositPlayer(p, amount).transactionSuccess()) {
            plugin.ledger().log(p, type, amount, detail);
        }
    }

    /** Motivo del ledger: "subasta-venta" → "SUBASTA_VENTA". */
    private static String reason(String type) {
        return type == null ? "SURVIVAL" : type.toUpperCase(java.util.Locale.ROOT).replace('-', '_').replace(' ', '_');
    }

    String money(double v) {
        EconomyService own = own();
        if (own != null) {
            return own.format(EconomyService.cents(v));
        }
        Economy e = eco();
        return e == null ? "$" + Math.round(v) : e.format(v);
    }

    double balance(Player p) {
        EconomyService own = own();
        if (own != null) {
            return EconomyService.dollars(own.balance(p.getUniqueId()));
        }
        Economy e = eco();
        return e == null ? 0 : e.getBalance(p);
    }

    private boolean ready(Player p) {
        if (eco() == null) {
            plugin.send(p, "shop-no-economy");
            return false;
        }
        return true;
    }

    // ------------------------------------------------------------------ comprar y vender

    /** Objetos simples (sin nombre ni encantamientos) de ese material en el inventario. */
    static int count(Player p, Material m) {
        int n = 0;
        for (ItemStack it : p.getInventory().getStorageContents()) {
            if (it != null && it.getType() == m && it.isSimilar(new ItemStack(m))) {
                n += it.getAmount();
            }
        }
        return n;
    }

    void buy(Player p, Entry e, int amount) {
        if (!ready(p) || amount <= 0) {
            return;
        }
        if (e.buy() <= 0) {
            plugin.send(p, "shop-not-for-sale", "item", e.name());
            return;
        }
        double cost = e.buy() * amount;
        if (!eco().has(p, cost)) {
            plugin.send(p, "shop-no-money", "price", money(cost), "balance", money(balance(p)));
            return;
        }
        if (!eco().withdrawPlayer(p, cost).transactionSuccess()) {
            plugin.send(p, "shop-no-money", "price", money(cost), "balance", money(balance(p)));
            return;
        }
        int left = 0;
        for (ItemStack rest : p.getInventory().addItem(splitStacks(e.material(), amount)).values()) {
            left += rest.getAmount();
        }
        if (left > 0) {
            eco().depositPlayer(p, e.buy() * left);   // no cabía: se devuelve lo que no se entregó
            plugin.send(p, "shop-full");
        }
        int got = amount - left;
        plugin.ledger().log(p, "tienda-compra", -e.buy() * got, got + " " + e.material().getKey().getKey());
        if (got > 0) {
            plugin.send(p, "shop-bought", "amount", String.valueOf(got), "item", e.name(), "price", money(e.buy() * got));
        }
    }

    private static ItemStack[] splitStacks(Material m, int amount) {
        List<ItemStack> out = new ArrayList<>();
        int max = m.getMaxStackSize();
        while (amount > 0) {
            int n = Math.min(max, amount);
            out.add(new ItemStack(m, n));
            amount -= n;
        }
        return out.toArray(ItemStack[]::new);
    }

    /** Vende hasta amount unidades (Integer.MAX_VALUE = todas). Devuelve lo cobrado. */
    double sell(Player p, Entry e, int amount, boolean quiet) {
        if (!ready(p) || e.sell() <= 0) {
            if (!quiet && e.sell() <= 0) {
                plugin.send(p, "shop-not-bought", "item", e.name());
            }
            return 0;
        }
        int have = count(p, e.material());
        int want = Math.min(have, amount);
        if (want <= 0) {
            if (!quiet) {
                plugin.send(p, "shop-none", "item", e.name());
            }
            return 0;
        }
        // T1.2: tramos por lo ganado hoy, tope diario y precio dinámico del ítem
        double unit = e.sell() * plugin.events().multiplier("venta") * plugin.progress().moneyBonus(p, "minero");
        MarketPricing.Quote q = plugin.market().quote(p, e.material(), unit, want);
        int n = q.units();
        if (n <= 0) {
            if (!quiet) {
                plugin.send(p, "shop-daily-cap", "tope", money(EconomyService.dollars(plugin.market().pricing().hardCap())));
            }
            return 0;
        }
        int left = n;
        ItemStack[] contents = p.getInventory().getStorageContents();
        for (int i = 0; i < contents.length && left > 0; i++) {
            ItemStack it = contents[i];
            if (it != null && it.getType() == e.material() && it.isSimilar(new ItemStack(e.material()))) {
                int take = Math.min(left, it.getAmount());
                it.setAmount(it.getAmount() - take);
                contents[i] = it.getAmount() <= 0 ? null : it;
                left -= take;
            }
        }
        p.getInventory().setStorageContents(contents);
        double pay = EconomyService.dollars(q.netCents());
        pay(p, pay, "tienda-venta", n + " " + e.material().getKey().getKey());
        plugin.market().record(p, e, q);
        plugin.fun().sold(p, pay);
        if (!quiet) {
            plugin.send(p, "shop-sold", "amount", String.valueOf(n), "item", e.name(), "price", money(pay));
            if (n < want) {
                plugin.send(p, "shop-sold-partial", "amount", String.valueOf(want - n), "item", e.name());
            }
            marketStatus(p);
        }
        return pay;
    }

    /**
     * Vende lo que se compra en el Mercado desde un inventario (cofre o barril, con la varita de venta).
     * Devuelve {dinero cobrado, objetos vendidos}.
     */
    double[] sellFrom(Player p, org.bukkit.inventory.Inventory inv, String detail) {
        if (!ready(p)) {
            return new double[]{0, 0};
        }
        ItemStack[] contents = inv.getContents();
        // cuántas unidades vendibles hay de cada ítem
        Map<Entry, Integer> have = new LinkedHashMap<>();
        for (ItemStack it : contents) {
            Entry e = it == null ? null : entries.get(it.getType());
            if (e != null && e.sell() > 0 && it.isSimilar(new ItemStack(e.material()))) {
                have.merge(e, it.getAmount(), Integer::sum);
            }
        }
        double bonus = plugin.events().multiplier("venta") * plugin.progress().moneyBonus(p, "minero");
        long cents = 0;
        int n = 0;
        for (Map.Entry<Entry, Integer> h : have.entrySet()) {
            Entry e = h.getKey();
            MarketPricing.Quote q = plugin.market().quote(p, e.material(), e.sell() * bonus, h.getValue());
            if (q.units() <= 0) {
                continue;
            }
            // T1.2: solo se sacan las unidades que el Comerciante compra (tope diario)
            int left = q.units();
            for (int i = 0; i < contents.length && left > 0; i++) {
                ItemStack it = contents[i];
                if (it != null && it.getType() == e.material() && it.isSimilar(new ItemStack(e.material()))) {
                    int take = Math.min(left, it.getAmount());
                    it.setAmount(it.getAmount() - take);
                    contents[i] = it.getAmount() <= 0 ? null : it;
                    left -= take;
                }
            }
            plugin.market().record(p, e, q);
            cents += q.netCents();
            n += q.units();
        }
        if (n == 0) {
            if (!have.isEmpty()) {
                plugin.send(p, "shop-daily-cap", "tope", money(EconomyService.dollars(plugin.market().pricing().hardCap())));
            }
            return new double[]{0, 0};
        }
        inv.setContents(contents);
        double pay = EconomyService.dollars(cents);
        pay(p, pay, "tienda-venta", n + " objetos (" + detail + ")");
        plugin.fun().sold(p, pay);
        return new double[]{pay, n};
    }

    void sellAll(Player p) {
        if (!ready(p)) {
            return;
        }
        double total = 0;
        int kinds = 0;
        for (Entry e : entries.values()) {
            double got = sell(p, e, Integer.MAX_VALUE, true);
            if (got > 0) {
                total += got;
                kinds++;
            }
        }
        if (kinds == 0) {
            if (plugin.market().earnedToday(p.getUniqueId()) >= plugin.market().pricing().hardCap()) {
                plugin.send(p, "shop-daily-cap", "tope", money(EconomyService.dollars(plugin.market().pricing().hardCap())));
            } else {
                plugin.send(p, "shop-nothing");
            }
        } else {
            plugin.send(p, "shop-sold-all", "price", money(total), "balance", money(balance(p)));
            marketStatus(p);
        }
    }

    /** "Hoy llevas $X de $12,000 vendiendo (tramo al 50 %)." */
    void marketStatus(Player p) {
        Market m = plugin.market();
        long earned = m.earnedToday(p.getUniqueId());
        plugin.send(p, "shop-market-status", "ganado", money(EconomyService.dollars(earned)),
                "tope", money(EconomyService.dollars(m.pricing().hardCap())),
                "tramo", Math.round(m.pricing().tierMult(earned) * 100) + " %");
    }

    void sellHand(Player p) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        Entry e = entries.get(hand.getType());
        if (e == null || e.sell() <= 0) {
            plugin.send(p, "shop-hand-no");
            return;
        }
        sell(p, e, Integer.MAX_VALUE, false);
    }

    // ------------------------------------------------------------------ menú de cofre (Java)

    private static final class Menu implements InventoryHolder {
        final Map<Integer, Entry> slots = new HashMap<>();
        Inventory inv;

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    private static final int SELL_ALL_SLOT = 49;
    private static final int INFO_SLOT = 4;

    void open(Player p) {
        if (plugin.isBedrock(p)) {
            ShopForms.list(plugin, this, p);
            return;
        }
        Menu menu = new Menu();
        menu.inv = Bukkit.createInventory(menu, 54, MM.deserialize("<dark_green>Mercado"));
        ItemStack pane = item(Material.GREEN_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 0; i < 54; i++) {
            if (i < 9 || i >= 45 || i % 9 == 0 || i % 9 == 8) {
                menu.inv.setItem(i, pane);
            }
        }
        int[] free = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25, 28, 29, 30, 31, 32, 33, 34, 37, 38, 39, 40, 41, 42, 43};
        int k = 0;
        for (Entry e : entries.values()) {
            if (k >= free.length) {
                break;
            }
            List<String> lore = new ArrayList<>();
            lore.add(e.buy() > 0 ? "<gray>Compra: <gold>" + money(e.buy()) + "</gold> <dark_gray>(clic izq. · Shift x16)"
                    : "<dark_gray>No se vende");
            lore.add(e.sell() > 0 ? "<gray>Vende: <green>" + money(e.sell()) + "</green> <dark_gray>(clic der. · Shift todo)"
                    : "<dark_gray>No se compra");
            lore.add("<gray>Tienes: <white>" + count(p, e.material()));
            menu.inv.setItem(free[k], item(e.material(), "<white>" + e.name(), lore));
            menu.slots.put(free[k], e);
            k++;
        }
        menu.inv.setItem(INFO_SLOT, item(Material.GOLD_INGOT, "<gold>Tu dinero: " + money(balance(p)),
                List.of("<gray>Vende minerales, cosechas, pescado", "<gray>y botín de monstruos. Herramientas: <white>/herramientas")));
        menu.inv.setItem(SELL_ALL_SLOT, item(Material.HOPPER, "<green><bold>Vender todo</bold>",
                List.of("<gray>Vende todo lo que compra el Mercado", "<gray>y tengas en el inventario.")));
        p.openInventory(menu.inv);
    }

    private static ItemStack item(Material m, String name, List<String> lore) {
        ItemStack it = new ItemStack(m);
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
        if (!(e.getInventory().getHolder(false) instanceof Menu menu)) {
            return;
        }
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p) || e.getClickedInventory() != e.getView().getTopInventory()) {
            return;
        }
        int slot = e.getRawSlot();
        if (slot == SELL_ALL_SLOT) {
            sellAll(p);
            Bukkit.getScheduler().runTask(plugin, () -> open(p));
            return;
        }
        Entry entry = menu.slots.get(slot);
        if (entry == null) {
            return;
        }
        ClickType c = e.getClick();
        switch (c) {
            case LEFT -> buy(p, entry, 1);
            case SHIFT_LEFT -> buy(p, entry, 16);
            case RIGHT -> sell(p, entry, 1, false);
            case SHIFT_RIGHT -> sell(p, entry, Integer.MAX_VALUE, false);
            default -> {
                return;
            }
        }
        Bukkit.getScheduler().runTask(plugin, () -> open(p));
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder(false) instanceof Menu) {
            e.setCancelled(true);
        }
    }

    /** Clic al comerciante del Mercado: abre la tienda en vez de los tratos de aldeano. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onNpc(PlayerInteractEntityEvent e) {
        Entity t = e.getRightClicked();
        if (t.getScoreboardTags().contains(NPC_TAG)) {
            e.setCancelled(true);
            if (e.getHand() == org.bukkit.inventory.EquipmentSlot.HAND) {
                org.bukkit.configuration.ConfigurationSection m = plugin.getConfig().getConfigurationSection("menu-comerciante");
                if (NpcMenu.hasMenu(m)) {
                    plugin.npcMenu().open(e.getPlayer(), m);
                } else {
                    open(e.getPlayer());
                }
            }
        }
    }

    // ------------------------------------------------------------------ dinero por monstruos

    @EventHandler(ignoreCancelled = true)
    public void onKill(EntityDeathEvent e) {
        Player killer = e.getEntity().getKiller();
        if (killer == null || !(e.getEntity() instanceof org.bukkit.entity.Enemy) || eco() == null
                || plugin.antiAlt().earningPaused(killer)) {   // T1.3: AFK no gana
            return;
        }
        // los que salen de generadores no pagan (evita granjas de dinero)
        if (e.getEntity().fromMobSpawner()) {
            return;
        }
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("mob-rewards");
        if (s == null || !s.getBoolean("enabled", true)) {
            return;
        }
        String type = e.getEntity().getType().getKey().getKey();
        double reward = s.getDouble("mobs." + type, s.getDouble("default", 2));
        if (reward <= 0) {
            return;
        }
        double cap = s.getDouble("max-per-hour", 300);
        long hour = System.currentTimeMillis() / 3_600_000L;
        double[] st = mobEarnings.computeIfAbsent(killer.getUniqueId(), k -> new double[]{0, hour});
        if (st[1] != hour) {
            st[0] = 0;
            st[1] = hour;
        }
        if (st[0] >= cap) {
            return;
        }
        reward = Math.min(reward, cap - st[0]);
        st[0] += reward;
        reward *= plugin.events().multiplier("caza") * plugin.progress().moneyBonus(killer, "cazador");   // el evento de caza no cuenta para el límite por hora
        eco().depositPlayer(killer, reward);
        plugin.ledger().log(killer, "monstruo", reward, type);
        killer.sendActionBar(MM.deserialize("<gold>+" + money(reward) + " <gray>por el monstruo"));
    }

    void forget(UUID id) {
        mobEarnings.remove(id);
    }
}
