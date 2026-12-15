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
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.sql.Connection;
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
 * /subasta abre el mercado para comprar; /subasta mias para ver y quitar lo tuyo; lo que no se vende o no cabe va al
 * buzón (/buzon o /subasta recoger). El vendedor cobra al momento aunque no esté conectado (menos una comisión).
 * T1.6: la tabla {@code auctions} de MariaDB manda. Comprar, quitar y caducar son {@code UPDATE ... WHERE
 * status='ACTIVE'}: solo uno gana, y el objeto se entrega después del COMMIT. Sin capa de datos, las subastas cierran.
 * La primera vez se importan las ventas y lo "por recoger" del sistema anterior (botanic_auctions o subastas.yml),
 * que se dejan como estaban. Java: menú de cofre con confirmación. Bedrock: formularios (AuctionForms).
 */
final class Auctions implements Listener {

    private static final MiniMessage MM = Botanic.MM;

    static final class Listing {
        final UUID id;
        final long dbId;
        final UUID seller;
        final String sellerName;
        final ItemStack item;
        final double price;
        final long expires;

        Listing(UUID id, long dbId, UUID seller, String sellerName, ItemStack item, double price, long expires) {
            this.id = id;
            this.dbId = dbId;
            this.seller = seller;
            this.sellerName = sellerName;
            this.item = item;
            this.price = price;
            this.expires = expires;
        }
    }

    private final NetworkSurvival plugin;
    private final File file;
    private final File marker;
    private final Map<UUID, Listing> listings = new LinkedHashMap<>();
    private final java.util.Set<UUID> busy = new java.util.HashSet<>();
    private boolean open;
    private BukkitTask task;

    Auctions(NetworkSurvival plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "subastas.yml");
        this.marker = new File(plugin.getDataFolder(), "subastas-importadas.txt");
    }

    private AsyncDb db() {
        return plugin.dataLayer() == null ? null : plugin.dataLayer().db();
    }

    // ------------------------------------------------------------------ importar el sistema anterior (una vez)

    private static ItemStack decode(String s) {
        return ItemStack.deserializeBytes(Base64.getDecoder().decode(s));
    }

    /** Ventas y "por recoger" del sistema anterior: de MariaDB (botanic_*) o de subastas.yml, la copia más nueva. */
    private Legacy loadLegacy() {
        Legacy out = new Legacy(new ArrayList<>(), new HashMap<>());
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
                    apply(db.runSync(Auctions::readDb, 30), out);
                    return out;
                }
            } catch (SQLException e) {
                out.listings().clear();
                out.claims().clear();
                plugin.getLogger().severe("No se pudieron leer las subastas viejas de MariaDB (" + e.getMessage() + "); se usa subastas.yml.");
            }
        }
        if (y != null) {
            loadYaml(y, out);
        }
        return out;
    }

    private record Legacy(List<Listing> listings, Map<UUID, List<ItemStack>> claims) {}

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
        return new Snapshot(ls, cs);
    }

    private void apply(Snapshot s, Legacy out) {
        for (Row r : s.listings()) {
            try {
                out.listings().add(new Listing(UUID.fromString(r.id()), 0, UUID.fromString(r.seller()), r.sellerName(),
                        ItemStack.deserializeBytes(r.item()), r.price(), r.expires()));
            } catch (RuntimeException e) {
                plugin.getLogger().warning("MariaDB: venta " + r.id() + " dañada, se ignora (" + e.getMessage() + ")");
            }
        }
        for (Row r : s.claims()) {
            try {
                out.claims().computeIfAbsent(UUID.fromString(r.seller()), k -> new ArrayList<>()).add(ItemStack.deserializeBytes(r.item()));
            } catch (RuntimeException e) {
                plugin.getLogger().warning("MariaDB: objeto por recoger dañado de " + r.seller());
            }
        }
    }

    private void loadYaml(YamlConfiguration y, Legacy out) {
        ConfigurationSection l = y.getConfigurationSection("ventas");
        if (l != null) {
            for (String k : l.getKeys(false)) {
                try {
                    ConfigurationSection s = l.getConfigurationSection(k);
                    out.listings().add(new Listing(UUID.fromString(k), 0, UUID.fromString(s.getString("vendedor")), s.getString("nombre", "?"),
                            decode(s.getString("objeto")), s.getDouble("precio"), s.getLong("caduca")));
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
                out.claims().put(UUID.fromString(k), items);
            }
        }
    }

    /** Una venta o un objeto por recoger del sistema anterior. */
    private record Row(String id, String seller, String sellerName, byte[] item, double price, long expires) {}

    private record Snapshot(List<Row> listings, List<Row> claims) {}

    /** Copia lo viejo a {@code auctions} y {@code mailbox} en una transacción; el marcador se escribe después del COMMIT. */
    private void importLegacy(AsyncDb db) {
        Legacy old = loadLegacy();
        record NewRow(UUID seller, byte[] item, long price, long expires) {}
        record NewMail(UUID owner, byte[] item) {}
        List<NewRow> rows = new ArrayList<>();
        for (Listing x : old.listings()) {
            rows.add(new NewRow(x.seller, x.item.serializeAsBytes(), EconomyService.cents(x.price), x.expires));
        }
        List<NewMail> mails = new ArrayList<>();
        old.claims().forEach((owner, items) -> items.forEach(it -> mails.add(new NewMail(owner, it.serializeAsBytes()))));
        long now = System.currentTimeMillis();
        db.onMain(db.transaction(c -> {
            for (NewRow r : rows) {
                AuctionStore.insert(c, r.seller(), r.item(), r.price(), now, r.expires());
            }
            for (NewMail m : mails) {
                AuctionStore.mailItem(c, m.owner(), m.item(), "subasta", now);
            }
            return null;
        }), v -> {
            try {
                Files.writeString(marker.toPath(), "Subastas importadas el " + new java.util.Date(now) + ": " + rows.size()
                        + " ventas y " + mails.size() + " objetos por recoger.\nNo borres este archivo: evita importarlas dos veces.\n",
                        StandardCharsets.UTF_8);
            } catch (IOException e) {
                plugin.getLogger().severe("Subastas: se importaron pero no se pudo escribir " + marker.getName()
                        + "; créalo a mano para que no se importen otra vez: " + e.getMessage());
            }
            plugin.getLogger().info("Subastas: importadas " + rows.size() + " ventas y " + mails.size()
                    + " objetos por recoger a las tablas auctions y mailbox (lo viejo queda sin tocar).");
            loadActive(db);
            plugin.mailbox().start();
        }, "importar subastas");
    }

    private void loadActive(AsyncDb db) {
        db.onMain(db.query(AuctionStore::active), rows -> {
            listings.clear();
            for (AuctionStore.Row r : rows) {
                try {
                    String name = Bukkit.getOfflinePlayer(r.seller()).getName();
                    Listing x = new Listing(UUID.randomUUID(), r.id(), r.seller(), name == null ? "?" : name,
                            ItemStack.deserializeBytes(r.item()), EconomyService.dollars(r.price()), r.expiresAt());
                    listings.put(x.id, x);
                } catch (RuntimeException e) {
                    plugin.getLogger().warning("Subastas: la venta " + r.id() + " está dañada, se deja en la BD (" + e.getMessage() + ")");
                }
            }
            open = true;
            plugin.getLogger().info("Subastas: " + listings.size() + " ventas activas cargadas de MariaDB.");
        }, "cargar subastas");
    }

    void start() {
        stop();
        open = false;
        AsyncDb db = db();
        if (db == null) {
            plugin.getLogger().warning("Subastas cerradas: la capa de datos (MariaDB) no está disponible.");
            return;
        }
        if (!marker.exists()) {
            importLegacy(db);
        } else {
            loadActive(db);
        }
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::expire, 1200L, 1200L);
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    void shutdown() {
        stop();   // todo está en MariaDB al momento; no hay nada que volcar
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

    int claimCount(UUID id) {
        return plugin.mailbox().count(id);
    }

    private boolean closed(Player p) {
        if (!open || db() == null) {
            plugin.send(p, "auction-closed");
            return true;
        }
        if (busy.contains(p.getUniqueId())) {
            plugin.send(p, "auction-busy");
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ acciones

    /** /subasta vender <precio>: pone a la venta lo que tiene en la mano. */
    void sell(Player p, String priceText) {
        if (!plugin.shop().hasEconomy()) {
            plugin.send(p, "shop-no-economy");
            return;
        }
        if (closed(p)) {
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
        byte[] bytes = item.serializeAsBytes();
        long cents = EconomyService.cents(price);
        long now = System.currentTimeMillis();
        long expires = now + hours() * 3_600_000L;
        UUID seller = p.getUniqueId();
        busy.add(seller);
        db().query(c -> AuctionStore.insert(c, seller, bytes, cents, now, expires)).whenComplete((dbId, err) -> later(() -> {
            busy.remove(seller);
            if (err != null) {
                plugin.getLogger().warning("Subastas: no se pudo publicar la venta de " + p.getName() + ": " + AsyncDb.unwrap(err).getMessage());
                giveOrMail(p, item, "subasta-devuelta");
                plugin.send(p, "auction-closed");
                return;
            }
            Listing x = new Listing(UUID.randomUUID(), dbId, seller, p.getName(), item, EconomyService.dollars(cents), expires);
            listings.put(x.id, x);
            if (p.isOnline()) {
                plugin.send(p, "auction-listed", "item", name(item), "price", plugin.shop().money(x.price), "hours", String.valueOf(hours()));
            }
        }));
    }

    /**
     * Compra: se cobra en memoria, la fila pasa de ACTIVE a SOLD en MariaDB y solo después del COMMIT se entrega el
     * objeto y se paga al vendedor. Si otro llegó antes (0 filas), se devuelve el dinero.
     */
    void buy(Player p, UUID id) {
        if (closed(p)) {
            return;
        }
        Listing x = listings.get(id);
        if (x == null || x.expires <= System.currentTimeMillis()) {
            plugin.send(p, "auction-gone");
            return;
        }
        if (x.seller.equals(p.getUniqueId())) {
            plugin.send(p, "auction-own");
            return;
        }
        String ref = "subasta:" + x.dbId;
        if (!plugin.shop().withdraw(p, x.price, "subasta-compra", ref)) {
            plugin.send(p, "shop-no-money", "price", plugin.shop().money(x.price), "balance", plugin.shop().money(plugin.shop().balance(p)));
            return;
        }
        listings.remove(id);
        UUID buyer = p.getUniqueId();
        busy.add(buyer);
        db().query(c -> AuctionStore.buy(c, x.dbId, buyer, System.currentTimeMillis())).whenComplete((won, err) -> later(() -> {
            busy.remove(buyer);
            if (err != null || !won) {
                plugin.shop().payOffline(p, x.price, "subasta-reembolso", ref);
                if (err != null) {
                    plugin.getLogger().severe("Subastas: error al comprar la venta " + x.dbId + " (" + AsyncDb.unwrap(err).getMessage()
                            + "); se devolvió el dinero a " + p.getName() + ". Revisa su estado en la tabla auctions.");
                }
                if (p.isOnline()) {
                    plugin.send(p, "auction-gone");
                }
                return;
            }
            double payout = x.price * (1 - tax());
            plugin.shop().payOffline(Bukkit.getOfflinePlayer(x.seller), payout, "subasta-venta", ref);
            giveOrMail(p, x.item.clone(), "subasta-compra");
            if (p.isOnline()) {
                p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1f);
                plugin.send(p, "auction-bought", "item", name(x.item), "price", plugin.shop().money(x.price), "seller", x.sellerName);
            }
            Player seller = Bukkit.getPlayer(x.seller);
            if (seller != null) {
                plugin.send(seller, "auction-sold", "item", name(x.item), "buyer", p.getName(), "price", plugin.shop().money(payout));
            }
        }));
    }

    /** Quita una venta propia y devuelve el objeto. */
    void cancel(Player p, UUID id) {
        if (closed(p)) {
            return;
        }
        Listing x = listings.get(id);
        if (x == null || !x.seller.equals(p.getUniqueId())) {
            plugin.send(p, "auction-gone");
            return;
        }
        listings.remove(id);
        UUID seller = p.getUniqueId();
        busy.add(seller);
        db().query(c -> AuctionStore.cancel(c, x.dbId, seller, System.currentTimeMillis())).whenComplete((ok, err) -> later(() -> {
            busy.remove(seller);
            if (err != null) {
                listings.put(x.id, x);   // no cambió nada en la BD
                plugin.send(p, "auction-closed");
                return;
            }
            if (!ok) {
                plugin.send(p, "auction-gone");   // se vendió o caducó justo antes
                return;
            }
            giveOrMail(p, x.item.clone(), "subasta-quitada");
            if (p.isOnline()) {
                plugin.send(p, "auction-cancelled", "item", name(x.item));
            }
        }));
    }

    /** Recoge lo que caducó o no cabía (buzón). */
    void collect(Player p) {
        plugin.mailbox().claimAll(p);
    }

    private void giveOrMail(Player p, ItemStack it, String source) {
        if (!p.isOnline()) {
            plugin.mailbox().send(p.getUniqueId(), it, source);
            return;
        }
        for (ItemStack left : p.getInventory().addItem(it).values()) {
            plugin.mailbox().send(p.getUniqueId(), left, source);
            plugin.send(p, "auction-to-claims");
        }
    }

    /** Cada minuto: lo vencido pasa a EXPIRED y su objeto al buzón del vendedor, en una transacción. */
    private void expire() {
        AsyncDb db = db();
        if (!open || db == null) {
            return;
        }
        long now = System.currentTimeMillis();
        for (var it = listings.values().iterator(); it.hasNext(); ) {
            Listing x = it.next();
            if (x.expires > now) {
                continue;
            }
            it.remove();
            db.onMain(db.transaction(c -> AuctionStore.expire(c, x.dbId, now)), done -> {
                if (!done) {
                    return;
                }
                Player s = Bukkit.getPlayer(x.seller);
                if (s != null) {
                    plugin.send(s, "auction-expired", "item", name(x.item));
                    plugin.mailbox().reload(x.seller, false);
                }
            }, "caducar subasta " + x.dbId);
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
                        "<gray>Por recoger: <white>" + claimCount(p.getUniqueId()))));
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
        int n = claimCount(p.getUniqueId());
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
        if (plugin.isEnabled()) {
            Bukkit.getScheduler().runTask(plugin, r);
        }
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
