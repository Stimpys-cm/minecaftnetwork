package com.minecaftnetwork.survival;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Base64;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Subastas entre jugadores (precio fijo): /subasta vender &lt;precio&gt; pone lo que tienes en la mano;
 * /subasta abre el mercado para comprar; /subasta mias para ver y quitar lo tuyo y recoger lo que no se vendió.
 * El vendedor cobra al momento aunque no esté conectado (menos una comisión). Lo que caduca vuelve al vendedor
 * (a "por recoger"). Botanic Economy: se guarda en MariaDB (botanic_auctions y botanic_auction_claims) y además en
 * plugins/NetworkSurvival/subastas.yml como copia local; al encender se carga la copia más nueva.
 * Java: menú de cofre con confirmación. Bedrock: formularios (AuctionForms).
 */
final class Auctions implements Listener {

    private static final MiniMessage MM = Botanic.MM;

    static final class Listing {
        final UUID id;
        final UUID seller;
        final String sellerName;
        final ItemStack item;
        final double price;
        final long expires;

        Listing(UUID id, UUID seller, String sellerName, ItemStack item, double price, long expires) {
            this.id = id;
            this.seller = seller;
            this.sellerName = sellerName;
            this.item = item;
            this.price = price;
            this.expires = expires;
        }
    }

    private final NetworkSurvival plugin;
    private final File file;
    private final Map<UUID, Listing> listings = new LinkedHashMap<>();
    private final Map<UUID, List<ItemStack>> claims = new HashMap<>();
    private boolean dirty;
    private BukkitTask task;

    Auctions(NetworkSurvival plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "subastas.yml");
    }

    // ------------------------------------------------------------------ guardar y cargar

    private static String encode(ItemStack it) {
        return Base64.getEncoder().encodeToString(it.serializeAsBytes());
    }

    private static ItemStack decode(String s) {
        return ItemStack.deserializeBytes(Base64.getDecoder().decode(s));
    }

    void load() {
        listings.clear();
        claims.clear();
        YamlConfiguration y = null;
        long yamlAt = -1;
        if (file.exists()) {
            y = new YamlConfiguration();
            try {
                y.load(file);
                yamlAt = y.getLong("_guardado", 0);
            } catch (IOException | InvalidConfigurationException e) {
                plugin.getLogger().severe("No se pudo leer subastas.yml: " + e.getMessage());
                y = null;
            }
        }
        BotanicDb db = plugin.db();
        if (db.available()) {
            try {
                long dbAt = db.runSync(c -> BotanicDb.savedAt(c, "auctions_saved_at"), 15);
                if (dbAt >= 0 && dbAt >= yamlAt) {
                    apply(db.runSync(Auctions::readDb, 30));
                    plugin.getLogger().info("Subastas: " + listings.size() + " ventas cargadas de MariaDB.");
                    return;
                }
            } catch (SQLException e) {
                listings.clear();
                claims.clear();
                plugin.getLogger().severe("No se pudieron leer las subastas de MariaDB (" + e.getMessage() + "); se usa subastas.yml.");
            }
        }
        if (y != null) {
            loadYaml(y);
        }
        if (db.available()) {
            plugin.getLogger().info("Subastas: " + listings.size() + " ventas copiadas de subastas.yml a MariaDB.");
            save();
        }
    }

    /** Lee las tablas en el hilo de la base de datos; los objetos se rearman después en el hilo principal. */
    private static Snapshot readDb(Connection c) throws SQLException {
        List<Row> ls = new ArrayList<>();
        try (Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT id, seller, seller_name, item, price, expires FROM botanic_auctions")) {
            while (rs.next()) {
                ls.add(new Row(rs.getString(1), rs.getString(2), rs.getString(3), rs.getBytes(4), rs.getDouble(5), rs.getLong(6)));
            }
        }
        List<Row> cs = new ArrayList<>();
        try (Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT owner, item FROM botanic_auction_claims ORDER BY id")) {
            while (rs.next()) {
                cs.add(new Row(null, rs.getString(1), "", rs.getBytes(2), 0, 0));
            }
        }
        return new Snapshot(ls, cs, 0);
    }

    private void apply(Snapshot s) {
        for (Row r : s.listings()) {
            try {
                Listing x = new Listing(UUID.fromString(r.id()), UUID.fromString(r.seller()), r.sellerName(),
                        ItemStack.deserializeBytes(r.item()), r.price(), r.expires());
                listings.put(x.id, x);
            } catch (RuntimeException e) {
                plugin.getLogger().warning("MariaDB: venta " + r.id() + " dañada, se ignora (" + e.getMessage() + ")");
            }
        }
        for (Row r : s.claims()) {
            try {
                claims.computeIfAbsent(UUID.fromString(r.seller()), k -> new ArrayList<>()).add(ItemStack.deserializeBytes(r.item()));
            } catch (RuntimeException e) {
                plugin.getLogger().warning("MariaDB: objeto por recoger dañado de " + r.seller());
            }
        }
    }

    private void loadYaml(YamlConfiguration y) {
        ConfigurationSection l = y.getConfigurationSection("ventas");
        if (l != null) {
            for (String k : l.getKeys(false)) {
                try {
                    ConfigurationSection s = l.getConfigurationSection(k);
                    Listing x = new Listing(UUID.fromString(k), UUID.fromString(s.getString("vendedor")), s.getString("nombre", "?"),
                            decode(s.getString("objeto")), s.getDouble("precio"), s.getLong("caduca"));
                    listings.put(x.id, x);
                } catch (RuntimeException e) {
                    plugin.getLogger().warning("subastas.yml: venta " + k + " dañada, se ignora (" + e.getMessage() + ")");
                }
            }
        }
        ConfigurationSection c = y.getConfigurationSection("por-recoger");
        if (c != null) {
            for (String k : c.getKeys(false)) {
                List<ItemStack> items = new ArrayList<>();
                for (String s : c.getStringList(k)) {
                    try {
                        items.add(decode(s));
                    } catch (RuntimeException e) {
                        plugin.getLogger().warning("subastas.yml: objeto por recoger dañado de " + k);
                    }
                }
                claims.put(UUID.fromString(k), items);
            }
        }
    }

    private String serialize(long at) {
        YamlConfiguration y = new YamlConfiguration();
        y.set("_guardado", at);
        for (Listing x : listings.values()) {
            String k = "ventas." + x.id;
            y.set(k + ".vendedor", x.seller.toString());
            y.set(k + ".nombre", x.sellerName);
            y.set(k + ".objeto", encode(x.item));
            y.set(k + ".precio", x.price);
            y.set(k + ".caduca", x.expires);
        }
        for (Map.Entry<UUID, List<ItemStack>> e : claims.entrySet()) {
            if (!e.getValue().isEmpty()) {
                y.set("por-recoger." + e.getKey(), e.getValue().stream().map(Auctions::encode).toList());
            }
        }
        return y.saveToString();
    }

    private synchronized void write(String text) {
        try {
            File dir = file.getParentFile();
            if (!dir.exists() && !dir.mkdirs()) {
                throw new IOException("no se pudo crear " + dir);
            }
            File tmp = new File(dir, file.getName() + ".tmp");
            Files.writeString(tmp.toPath(), text, StandardCharsets.UTF_8);
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            plugin.getLogger().severe("No se pudo guardar subastas.yml: " + e.getMessage());
        }
    }

    /** Una venta o un objeto por recoger, ya convertido a bytes en el hilo principal. */
    private record Row(String id, String seller, String sellerName, byte[] item, double price, long expires) {}

    private record Snapshot(List<Row> listings, List<Row> claims, long at) {}

    private Snapshot snapshot(long at) {
        List<Row> ls = new ArrayList<>();
        for (Listing x : listings.values()) {
            String n = x.sellerName.length() > 32 ? x.sellerName.substring(0, 32) : x.sellerName;
            ls.add(new Row(x.id.toString(), x.seller.toString(), n, x.item.serializeAsBytes(), x.price, x.expires));
        }
        List<Row> cs = new ArrayList<>();
        for (Map.Entry<UUID, List<ItemStack>> e : claims.entrySet()) {
            for (ItemStack it : e.getValue()) {
                cs.add(new Row(null, e.getKey().toString(), "", it.serializeAsBytes(), 0, 0));
            }
        }
        return new Snapshot(ls, cs, at);
    }

    /** Reemplaza el contenido de las tablas por la foto actual, en una transacción (todo o nada). */
    private static Void writeDb(Connection c, Snapshot s) throws SQLException {
        return BotanicDb.transaction(c, conn -> {
            try (Statement st = conn.createStatement()) {
                st.executeUpdate("DELETE FROM botanic_auctions");
                st.executeUpdate("DELETE FROM botanic_auction_claims");
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO botanic_auctions (id, seller, seller_name, item, price, expires) VALUES (?, ?, ?, ?, ?, ?)")) {
                for (Row r : s.listings()) {
                    ps.setString(1, r.id());
                    ps.setString(2, r.seller());
                    ps.setString(3, r.sellerName());
                    ps.setBytes(4, r.item());
                    ps.setDouble(5, r.price());
                    ps.setLong(6, r.expires());
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            try (PreparedStatement ps = conn.prepareStatement("INSERT INTO botanic_auction_claims (owner, item) VALUES (?, ?)")) {
                for (Row r : s.claims()) {
                    ps.setString(1, r.seller());
                    ps.setBytes(2, r.item());
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            BotanicDb.setSavedAt(conn, "auctions_saved_at", s.at());
            return null;
        });
    }

    /**
     * Cada venta o compra se guarda enseguida (en otro hilo): un apagado no puede duplicar ni perder objetos.
     * MariaDB recibe las fotos en orden (un solo hilo), así que siempre queda la última.
     */
    private void save() {
        dirty = false;
        long at = System.currentTimeMillis();
        String text = serialize(at);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> write(text));
        if (plugin.db().available()) {
            Snapshot snap = snapshot(at);
            plugin.db().write("subastas", c -> writeDb(c, snap));
        }
    }

    void start() {
        load();
        stop();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::expire, 1200L, 1200L);
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    void shutdown() {
        stop();
        long at = System.currentTimeMillis();
        write(serialize(at));
        if (plugin.db().available()) {
            Snapshot snap = snapshot(at);
            try {
                plugin.db().runSync(c -> writeDb(c, snap), 15);
            } catch (SQLException e) {
                plugin.getLogger().severe("No se pudieron guardar las subastas en MariaDB al apagar (están en subastas.yml): "
                        + e.getMessage());
            }
        }
    }

    // ------------------------------------------------------------------ reglas

    private int maxListings() {
        return Math.max(1, plugin.getConfig().getInt("subastas.maximo-por-jugador", 5));
    }

    private double tax() {
        return Math.max(0, Math.min(50, plugin.getConfig().getDouble("subastas.comision", 5))) / 100.0;
    }

    private long hours() {
        return Math.max(1, plugin.getConfig().getInt("subastas.horas", 48));
    }

    List<Listing> active() {
        long now = System.currentTimeMillis();
        List<Listing> out = new ArrayList<>();
        for (Listing x : listings.values()) {
            if (x.expires > now) {
                out.add(x);
            }
        }
        out.sort(Comparator.comparingLong((Listing x) -> x.expires).reversed());
        return out;
    }

    List<Listing> of(UUID seller) {
        return listings.values().stream().filter(x -> x.seller.equals(seller)).toList();
    }

    List<ItemStack> claims(UUID id) {
        return claims.getOrDefault(id, List.of());
    }

    // ------------------------------------------------------------------ acciones

    /** /subasta vender <precio>: pone a la venta lo que tiene en la mano. */
    void sell(Player p, String priceText) {
        if (!plugin.shop().hasEconomy()) {
            plugin.send(p, "shop-no-economy");
            return;
        }
        double price;
        try {
            price = Double.parseDouble(priceText.replace(",", ".").replace("$", ""));
        } catch (NumberFormatException e) {
            plugin.send(p, "usage", "usage", "/subasta vender <precio>");
            return;
        }
        double max = plugin.getConfig().getDouble("subastas.precio-maximo", 10_000_000);
        if (!(price >= 1) || price > max || Double.isNaN(price)) {
            plugin.send(p, "auction-bad-price", "max", plugin.shop().money(max));
            return;
        }
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (hand.getType().isAir()) {
            plugin.send(p, "auction-empty-hand");
            return;
        }
        if (of(p.getUniqueId()).size() >= maxListings()) {
            plugin.send(p, "auction-limit", "max", String.valueOf(maxListings()));
            return;
        }
        ItemStack item = hand.clone();
        p.getInventory().setItemInMainHand(null);
        Listing x = new Listing(UUID.randomUUID(), p.getUniqueId(), p.getName(), item, Math.round(price * 100) / 100.0,
                System.currentTimeMillis() + hours() * 3_600_000L);
        listings.put(x.id, x);
        save();
        plugin.send(p, "auction-listed", "item", name(item), "price", plugin.shop().money(x.price), "hours", String.valueOf(hours()));
    }

    /** Compra: se comprueba todo otra vez (puede que otro la haya comprado un segundo antes). */
    void buy(Player p, UUID id) {
        Listing x = listings.get(id);
        if (x == null || x.expires <= System.currentTimeMillis()) {
            plugin.send(p, "auction-gone");
            return;
        }
        if (x.seller.equals(p.getUniqueId())) {
            plugin.send(p, "auction-own");
            return;
        }
        if (!plugin.shop().withdraw(p, x.price, "subasta-compra", name(x.item) + " de " + x.sellerName)) {
            plugin.send(p, "shop-no-money", "price", plugin.shop().money(x.price), "balance", plugin.shop().money(plugin.shop().balance(p)));
            return;
        }
        listings.remove(id);
        double payout = x.price * (1 - tax());
        plugin.shop().payOffline(Bukkit.getOfflinePlayer(x.seller), payout, "subasta-venta", name(x.item) + " a " + p.getName());
        giveOrClaim(p, x.item.clone());
        save();
        p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1f);
        plugin.send(p, "auction-bought", "item", name(x.item), "price", plugin.shop().money(x.price), "seller", x.sellerName);
        Player seller = Bukkit.getPlayer(x.seller);
        if (seller != null) {
            plugin.send(seller, "auction-sold", "item", name(x.item), "buyer", p.getName(), "price", plugin.shop().money(payout));
        }
    }

    /** Quita una venta propia y devuelve el objeto. */
    void cancel(Player p, UUID id) {
        Listing x = listings.get(id);
        if (x == null || !x.seller.equals(p.getUniqueId())) {
            plugin.send(p, "auction-gone");
            return;
        }
        listings.remove(id);
        giveOrClaim(p, x.item.clone());
        save();
        plugin.send(p, "auction-cancelled", "item", name(x.item));
    }

    /** Recoge lo que caducó o no cabía. */
    void collect(Player p) {
        List<ItemStack> list = claims.remove(p.getUniqueId());
        if (list == null || list.isEmpty()) {
            plugin.send(p, "auction-nothing");
            return;
        }
        List<ItemStack> left = new ArrayList<>();
        for (ItemStack it : list) {
            left.addAll(p.getInventory().addItem(it).values());
        }
        if (!left.isEmpty()) {
            claims.put(p.getUniqueId(), left);
            plugin.send(p, "auction-collect-full", "left", String.valueOf(left.size()));
        } else {
            plugin.send(p, "auction-collected", "count", String.valueOf(list.size()));
        }
        save();
    }

    private void giveOrClaim(Player p, ItemStack it) {
        for (ItemStack left : p.getInventory().addItem(it).values()) {
            claims.computeIfAbsent(p.getUniqueId(), k -> new ArrayList<>()).add(left);
            plugin.send(p, "auction-to-claims");
        }
    }

    private void expire() {
        long now = System.currentTimeMillis();
        boolean changed = false;
        for (var it = listings.values().iterator(); it.hasNext(); ) {
            Listing x = it.next();
            if (x.expires <= now) {
                it.remove();
                claims.computeIfAbsent(x.seller, k -> new ArrayList<>()).add(x.item);
                changed = true;
                Player s = Bukkit.getPlayer(x.seller);
                if (s != null) {
                    plugin.send(s, "auction-expired", "item", name(x.item));
                }
            }
        }
        if (changed || dirty) {
            save();
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        if (!claims(e.getPlayer().getUniqueId()).isEmpty()) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> plugin.send(e.getPlayer(), "auction-claims-waiting"), 80L);
        }
    }

    static String name(ItemStack it) {
        String base = it.getItemMeta() != null && it.getItemMeta().hasDisplayName()
                ? MM.serialize(it.getItemMeta().displayName()) : Fun.niceName(it.getType());
        return it.getAmount() + "× " + MM.stripTags(base);
    }

    String timeLeft(Listing x) {
        long m = Math.max(0, (x.expires - System.currentTimeMillis()) / 60_000);
        return m >= 60 ? (m / 60) + " h" : m + " min";
    }

    // ------------------------------------------------------------------ menús (Java)

    static final class Menu implements InventoryHolder {
        final String mode;   // "lista", "mias", "confirmar"
        final int page;
        final Map<Integer, UUID> slots = new HashMap<>();
        UUID confirm;
        Inventory inv;

        Menu(String mode, int page) {
            this.mode = mode;
            this.page = page;
        }

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    void open(Player p, int page) {
        if (plugin.isBedrock(p)) {
            AuctionForms.list(plugin, this, p);
            return;
        }
        List<Listing> all = active();
        int pages = Math.max(1, (all.size() + 44) / 45);
        page = Math.max(0, Math.min(page, pages - 1));
        Menu m = new Menu("lista", page);
        m.inv = Bukkit.createInventory(m, 54, MM.deserialize("<dark_green>Subastas <dark_gray>(" + (page + 1) + "/" + pages + ")"));
        for (int i = 0; i < 45 && page * 45 + i < all.size(); i++) {
            Listing x = all.get(page * 45 + i);
            m.inv.setItem(i, display(x, x.seller.equals(p.getUniqueId()) ? "<red>Es tuyo: clic para quitarlo" : "<green>Clic para comprar"));
            m.slots.put(i, x.id);
        }
        ItemStack pane = item(Material.PURPLE_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 45; i < 54; i++) {
            m.inv.setItem(i, pane);
        }
        if (page > 0) {
            m.inv.setItem(45, item(Material.ARROW, "<yellow>Página anterior", List.of()));
        }
        if (page < pages - 1) {
            m.inv.setItem(53, item(Material.ARROW, "<yellow>Página siguiente", List.of()));
        }
        m.inv.setItem(49, item(Material.CHEST, "<gold>Mis ventas y por recoger",
                List.of("<gray>Tus ventas: <white>" + of(p.getUniqueId()).size() + "/" + maxListings(),
                        "<gray>Por recoger: <white>" + claims(p.getUniqueId()).size())));
        m.inv.setItem(48, item(Material.GOLD_INGOT, "<gold>Tu dinero: " + plugin.shop().money(plugin.shop().balance(p)), List.of()));
        m.inv.setItem(50, item(Material.OAK_SIGN, "<yellow>¿Cómo vendo?",
                List.of("<gray>Ten el objeto en la mano y escribe", "<yellow>/subasta vender <precio>",
                        "<gray>Comisión: " + Math.round(tax() * 100) + "%. Dura " + hours() + " h.")));
        p.openInventory(m.inv);
    }

    void openMine(Player p) {
        if (plugin.isBedrock(p)) {
            AuctionForms.mine(plugin, this, p);
            return;
        }
        Menu m = new Menu("mias", 0);
        m.inv = Bukkit.createInventory(m, 54, MM.deserialize("<dark_green>Mis subastas"));
        int i = 0;
        for (Listing x : of(p.getUniqueId())) {
            m.inv.setItem(i, display(x, "<red>Clic para quitarla"));
            m.slots.put(i++, x.id);
        }
        ItemStack pane = item(Material.PURPLE_STAINED_GLASS_PANE, " ", List.of());
        for (int k = 45; k < 54; k++) {
            m.inv.setItem(k, pane);
        }
        int n = claims(p.getUniqueId()).size();
        m.inv.setItem(49, item(n > 0 ? Material.HOPPER : Material.BARRIER, n > 0 ? "<green>Recoger " + n + " objeto(s)" : "<gray>Nada por recoger",
                List.of("<gray>Lo que caducó o no te cupo.")));
        m.inv.setItem(45, item(Material.ARROW, "<yellow>Volver a las subastas", List.of()));
        p.openInventory(m.inv);
    }

    private void openConfirm(Player p, Listing x) {
        Menu m = new Menu("confirmar", 0);
        m.confirm = x.id;
        m.inv = Bukkit.createInventory(m, 27, MM.deserialize("<dark_green>¿Comprar?"));
        m.inv.setItem(13, display(x, ""));
        m.inv.setItem(11, item(Material.LIME_CONCRETE, "<green><bold>Comprar por " + plugin.shop().money(x.price), List.of()));
        m.inv.setItem(15, item(Material.RED_CONCRETE, "<red><bold>Cancelar", List.of()));
        p.openInventory(m.inv);
    }

    private ItemStack display(Listing x, String action) {
        ItemStack it = x.item.clone();
        ItemMeta meta = it.getItemMeta();
        List<Component> lore = meta.lore() == null ? new ArrayList<>() : new ArrayList<>(meta.lore());
        lore.add(Component.empty());
        lore.add(MM.deserialize("<gray>Precio: <gold>" + plugin.shop().money(x.price)).decoration(TextDecoration.ITALIC, false));
        lore.add(MM.deserialize("<gray>Vendedor: <white>" + MM.escapeTags(x.sellerName)).decoration(TextDecoration.ITALIC, false));
        lore.add(MM.deserialize("<gray>Termina en: <white>" + timeLeft(x)).decoration(TextDecoration.ITALIC, false));
        if (!action.isEmpty()) {
            lore.add(MM.deserialize(action).decoration(TextDecoration.ITALIC, false));
        }
        meta.lore(lore);
        it.setItemMeta(meta);
        return it;
    }

    private static ItemStack item(Material m, String name, List<String> lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(MM.deserialize(name).decoration(TextDecoration.ITALIC, false));
        meta.lore(lore.stream().map(s -> MM.deserialize(s).decoration(TextDecoration.ITALIC, false)).toList());
        it.setItemMeta(meta);
        return it;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder(false) instanceof Menu m)) {
            return;
        }
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p) || e.getClickedInventory() != e.getView().getTopInventory()) {
            return;
        }
        int slot = e.getRawSlot();
        switch (m.mode) {
            case "lista" -> {
                if (slot == 45 && m.page > 0) {
                    later(() -> open(p, m.page - 1));
                } else if (slot == 53) {
                    later(() -> open(p, m.page + 1));
                } else if (slot == 49) {
                    later(() -> openMine(p));
                } else if (m.slots.containsKey(slot)) {
                    Listing x = listings.get(m.slots.get(slot));
                    if (x == null) {
                        plugin.send(p, "auction-gone");
                        later(() -> open(p, m.page));
                    } else if (x.seller.equals(p.getUniqueId())) {
                        cancel(p, x.id);
                        later(() -> open(p, m.page));
                    } else {
                        later(() -> openConfirm(p, x));
                    }
                }
            }
            case "mias" -> {
                if (slot == 45) {
                    later(() -> open(p, 0));
                } else if (slot == 49) {
                    collect(p);
                    later(() -> openMine(p));
                } else if (m.slots.containsKey(slot)) {
                    cancel(p, m.slots.get(slot));
                    later(() -> openMine(p));
                }
            }
            case "confirmar" -> {
                if (slot == 11) {
                    buy(p, m.confirm);
                    later(() -> open(p, 0));
                } else if (slot == 15) {
                    later(() -> open(p, 0));
                }
            }
            default -> { }
        }
    }

    private void later(Runnable r) {
        Bukkit.getScheduler().runTask(plugin, r);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder(false) instanceof Menu) {
            e.setCancelled(true);
        }
    }

    /** Para el autocompletado y la ayuda. */
    static List<String> subcommands() {
        return List.of("vender", "mias", "recoger");
    }

    static String lower(String s) {
        return s.toLowerCase(Locale.ROOT);
    }
}
