package com.minecaftnetwork.survival;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.ItemDespawnEvent;
import org.bukkit.event.entity.ItemMergeEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Botanic Cash: dinero en efectivo de verdad (monedas y billetes como objetos).
 *
 * <p>El dinero vive en tres lugares:
 * <ul>
 *   <li><b>Efectivo</b>: monedas y billetes en el inventario. Se dan en la mano, se tiran al suelo, se guardan en
 *       cofres, caen en la tumba al morir (y en PvP cualquiera la abre) y se queman en lava.</li>
 *   <li><b>Tarjeta</b>: el saldo digital de siempre (/dinero). Paga tiendas, /pagar (transferencia) y QuickShop.</li>
 *   <li><b>Banco</b>: ahorros con interés (/banco).</li>
 * </ul>
 * El efectivo sale y entra por un <b>cajero</b>: el Banquero (o cerca de él), cualquier punto del pueblo, o los
 * cajeros automáticos que el staff pone en un bloque (/efectivo cajero poner). Fuera del pueblo el cajero cobra
 * comisión. Hay un límite diario de retiro, como en un banco real.
 *
 * <p>Sacar o depositar efectivo no crea ni destruye dinero: es un movimiento TRANSFER del ledger (motivo EFECTIVO_*).
 * Lo que está en la calle se cuenta en botanic_cash (emitido − depositado − destruido) y entra en la masa monetaria
 * del Índice Botánico. Solo hay pesos enteros: los centavos se quedan en la tarjeta.
 */
final class Cash implements Listener, TabExecutor {

    /** Denominaciones de mayor a menor. Hasta $10 son monedas, desde $20 billetes. */
    static final int[] DENOMINATIONS = {1000, 500, 200, 100, 50, 20, 10, 5, 2, 1};
    static final Material BILL_BASE = Material.PAPER;
    static final Material COIN_BASE = Material.GOLD_NUGGET;
    private static final int STACK = 99;

    private final NetworkSurvival plugin;
    private final NamespacedKey key;
    private final NamespacedKey dayKey;
    private final NamespacedKey outKey;
    private final NamespacedKey displayKey;
    private final DecimalFormat format = new DecimalFormat("#,##0", DecimalFormatSymbols.getInstance(Locale.US));
    private final Map<String, UUID> displays = new HashMap<>();
    private BukkitTask task;

    Cash(NetworkSurvival plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "cash");
        this.dayKey = new NamespacedKey(plugin, "cash_day");
        this.outKey = new NamespacedKey(plugin, "cash_out");
        this.displayKey = new NamespacedKey(plugin, "cajero");
    }

    boolean enabled() {
        return plugin.getConfig().getBoolean("efectivo.activado", true) && plugin.shop().hasEconomy();
    }

    void start() {
        migrateConfig();
        plugin.db().write("tabla del efectivo", c -> {
            try (Statement st = c.createStatement()) {
                st.executeUpdate("""
                        CREATE TABLE IF NOT EXISTS botanic_cash (
                          id TINYINT NOT NULL PRIMARY KEY,
                          emitted BIGINT NOT NULL DEFAULT 0,
                          redeemed BIGINT NOT NULL DEFAULT 0,
                          destroyed BIGINT NOT NULL DEFAULT 0
                        ) CHARACTER SET utf8mb4""");
                st.executeUpdate("INSERT IGNORE INTO botanic_cash (id) VALUES (1)");
            }
            return null;
        });
        stop();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tickDisplays, 60L, 100L);
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        for (UUID id : displays.values()) {
            Entity e = Bukkit.getEntity(id);
            if (e != null) {
                e.remove();
            }
        }
        displays.clear();
    }

    // ------------------------------------------------------------------ objetos

    static boolean isCoin(int value) {
        return value <= 10;
    }

    private static String denominationName(int value) {
        return (isCoin(value) ? "Moneda de $" : "Billete de $") + new DecimalFormat("#,##0",
                DecimalFormatSymbols.getInstance(Locale.US)).format(value);
    }

    private static String color(int value) {
        return switch (value) {
            case 1000 -> "<#C9A4FF>";
            case 500 -> "<#7FB2FF>";
            case 200 -> "<#7BD88F>";
            case 100 -> "<#FF8A7A>";
            case 50 -> "<#FF9AD5>";
            case 20 -> "<#7FE0D0>";
            case 10 -> "<#F2D35B>";
            default -> "<#D9D9D9>";
        };
    }

    private static Component line(String mini) {
        return Botanic.MM.deserialize(mini).decoration(TextDecoration.ITALIC, false);
    }

    /** Monedas o billetes de un valor. */
    ItemStack note(int value, int amount) {
        ItemStack it = new ItemStack(isCoin(value) ? COIN_BASE : BILL_BASE, Math.max(1, Math.min(STACK, amount)));
        ItemMeta meta = it.getItemMeta();
        meta.displayName(line(color(value) + "<bold>" + denominationName(value)));
        meta.lore(List.of(
                line("<gray>Efectivo · Banco de Botanic"),
                line(""),
                line("<dark_gray>Agáchate y dale clic derecho a un"),
                line("<dark_gray>jugador para dárselo, o /efectivo dar."),
                line("<dark_gray>Se deposita en el cajero o con el Banquero.")));
        meta.setMaxStackSize(STACK);
        meta.getPersistentDataContainer().set(key, PersistentDataType.INTEGER, value);
        Items.model(meta, (isCoin(value) ? "moneda_" : "billete_") + value);
        it.setItemMeta(meta);
        return it;
    }

    /** Valor de UNA moneda o billete (0 si no es efectivo). */
    int valueOf(ItemStack it) {
        if (it == null || (it.getType() != BILL_BASE && it.getType() != COIN_BASE) || !it.hasItemMeta()) {
            return 0;
        }
        Integer v = it.getItemMeta().getPersistentDataContainer().get(key, PersistentDataType.INTEGER);
        if (v == null) {
            return 0;
        }
        for (int d : DENOMINATIONS) {
            if (d == v) {
                return v;
            }
        }
        return 0;   // valor que no existe: billete falso
    }

    boolean isCash(ItemStack it) {
        return valueOf(it) > 0;
    }

    /** Cuántos de cada denominación (de mayor a menor) para pagar {@code pesos} con las menos piezas. */
    static int[] breakdown(long pesos) {
        int[] out = new int[DENOMINATIONS.length];
        long rest = Math.max(0, pesos);
        for (int i = 0; i < DENOMINATIONS.length; i++) {
            long n = rest / DENOMINATIONS[i];
            out[i] = (int) Math.min(Integer.MAX_VALUE, n);
            rest -= n * DENOMINATIONS[i];
        }
        return out;
    }

    /** Efectivo en el inventario (bolsillos, mano secundaria), en pesos. */
    long carried(Player p) {
        long total = 0;
        PlayerInventory inv = p.getInventory();
        for (ItemStack it : inv.getStorageContents()) {
            total += (long) valueOf(it) * (it == null ? 0 : it.getAmount());
        }
        ItemStack off = inv.getItemInOffHand();
        total += (long) valueOf(off) * off.getAmount();
        return total;
    }

    /** Cuántas piezas de cada denominación lleva. */
    private int[] counts(Player p) {
        int[] out = new int[DENOMINATIONS.length];
        PlayerInventory inv = p.getInventory();
        List<ItemStack> all = new ArrayList<>(List.of(inv.getStorageContents()));
        all.add(inv.getItemInOffHand());
        for (ItemStack it : all) {
            int v = valueOf(it);
            if (v > 0) {
                out[index(v)] += it.getAmount();
            }
        }
        return out;
    }

    private static int index(int value) {
        for (int i = 0; i < DENOMINATIONS.length; i++) {
            if (DENOMINATIONS[i] == value) {
                return i;
            }
        }
        return -1;
    }

    /** Quita del inventario esas piezas exactas. */
    private void remove(Player p, int[] take) {
        int[] left = take.clone();
        PlayerInventory inv = p.getInventory();
        ItemStack[] storage = inv.getStorageContents();
        for (int s = 0; s < storage.length; s++) {
            ItemStack it = storage[s];
            int v = valueOf(it);
            if (v <= 0 || left[index(v)] <= 0) {
                continue;
            }
            int i = index(v);
            int n = Math.min(left[i], it.getAmount());
            left[i] -= n;
            if (n >= it.getAmount()) {
                storage[s] = null;
            } else {
                it.setAmount(it.getAmount() - n);
            }
        }
        inv.setStorageContents(storage);
        ItemStack off = inv.getItemInOffHand();
        int v = valueOf(off);
        if (v > 0 && left[index(v)] > 0) {
            int i = index(v);
            int n = Math.min(left[i], off.getAmount());
            left[i] -= n;
            if (n >= off.getAmount()) {
                inv.setItemInOffHand(null);
            } else {
                off.setAmount(off.getAmount() - n);
                inv.setItemInOffHand(off);
            }
        }
    }

    /** Le da efectivo al jugador con las menos piezas; lo que no cabe cae a sus pies. */
    void give(Player p, long pesos) {
        int[] n = breakdown(pesos);
        for (int i = 0; i < n.length; i++) {
            int left = n[i];
            while (left > 0) {
                int amount = Math.min(STACK, left);
                left -= amount;
                for (ItemStack rest : p.getInventory().addItem(note(DENOMINATIONS[i], amount)).values()) {
                    p.getWorld().dropItem(p.getLocation(), rest, d -> d.setOwner(p.getUniqueId()));
                }
            }
        }
    }

    /**
     * Saca {@code pesos} del efectivo que lleva el jugador. Si no tiene el cambio justo usa un billete más grande y
     * le devuelve el cambio. false (sin tocar nada) si no le alcanza.
     */
    boolean take(Player p, long pesos) {
        if (pesos <= 0) {
            return true;
        }
        int[] have = counts(p);
        long total = 0;
        for (int i = 0; i < have.length; i++) {
            total += (long) have[i] * DENOMINATIONS[i];
        }
        if (total < pesos) {
            return false;
        }
        int[] use = new int[have.length];
        long rest = pesos;
        for (int i = 0; i < have.length; i++) {
            long n = Math.min(have[i], rest / DENOMINATIONS[i]);
            use[i] = (int) n;
            rest -= n * DENOMINATIONS[i];
        }
        if (rest == 0) {
            remove(p, use);
            return true;
        }
        // falta poco: un billete más (el más chico que alcance) y se da cambio
        for (int i = have.length - 1; i >= 0; i--) {
            if (have[i] - use[i] > 0 && DENOMINATIONS[i] >= rest) {
                use[i]++;
                remove(p, use);
                give(p, DENOMINATIONS[i] - rest);
                return true;
            }
        }
        // no hay una pieza que cubra lo que falta: se cambia todo
        remove(p, have);
        give(p, total - pesos);
        return true;
    }

    String money(long pesos) {
        return "$" + format.format(pesos);
    }

    // ------------------------------------------------------------------ cajeros

    /** ¿Puede usar un cajero aquí? Pueblo, cerca de un Banquero o cerca de un cajero automático. El staff siempre. */
    boolean atAtm(Player p) {
        return p.hasPermission(Commands.ADMIN) || inTown(p) || nearBanker(p) || nearAtm(p) != null;
    }

    private boolean inTown(Player p) {
        Village.Placed v = plugin.placedVillage();
        return v != null && v.contains(p.getLocation());
    }

    private boolean nearBanker(Player p) {
        if (plugin.npcs() == null) {
            return false;
        }
        double r = plugin.getConfig().getDouble("efectivo.radio-cajero", 6);
        List<String> ids = plugin.getConfig().getStringList("efectivo.npcs-cajero");
        for (Entity e : p.getNearbyEntities(r, r, r)) {
            String id = plugin.npcs().idOf(e);
            if (id != null && (ids.isEmpty() ? id.equals("banquero") : ids.contains(id))) {
                return true;
            }
        }
        return false;
    }

    private static String atmKey(Block b) {
        return b.getWorld().getName() + "," + b.getX() + "," + b.getY() + "," + b.getZ();
    }

    private Location atmLocation(String k) {
        String[] parts = k.split(",");
        if (parts.length != 4) {
            return null;
        }
        World w = Bukkit.getWorld(parts[0]);
        try {
            return w == null ? null : new Location(w, Integer.parseInt(parts[1]), Integer.parseInt(parts[2]), Integer.parseInt(parts[3]));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** El cajero automático más cercano a menos de radio-cajero bloques, o null. */
    private String nearAtm(Player p) {
        double r = plugin.getConfig().getDouble("efectivo.radio-cajero", 6);
        for (String k : plugin.getConfig().getStringList("efectivo.cajeros")) {
            Location l = atmLocation(k);
            if (l != null && l.getWorld().equals(p.getWorld()) && l.clone().add(0.5, 0.5, 0.5).distanceSquared(p.getLocation()) <= r * r) {
                return k;
            }
        }
        return null;
    }

    /** Comisión (en pesos) de este cajero: los del pueblo y el Banquero no cobran. */
    private long fee(Player p, long pesos) {
        if (inTown(p) || nearBanker(p) || p.hasPermission(Commands.ADMIN)) {
            return 0;
        }
        double pct = plugin.getConfig().getDouble("efectivo.comision-cajero-fuera", 2.0);
        return pct <= 0 ? 0 : Math.max(1, (long) Math.ceil(pesos * pct / 100.0));
    }

    private long today() {
        String z = plugin.getConfig().getString("diario.zona-horaria", "");
        try {
            return LocalDate.now(z == null || z.isBlank() ? java.time.ZoneId.systemDefault() : java.time.ZoneId.of(z)).toEpochDay();
        } catch (RuntimeException e) {
            return LocalDate.now().toEpochDay();
        }
    }

    /** Lo que ya sacó hoy del cajero. */
    private long withdrawnToday(Player p) {
        PersistentDataContainer pdc = p.getPersistentDataContainer();
        Long day = pdc.get(dayKey, PersistentDataType.LONG);
        Long out = pdc.get(outKey, PersistentDataType.LONG);
        return day != null && day == today() && out != null ? out : 0;
    }

    private void addWithdrawn(Player p, long pesos) {
        PersistentDataContainer pdc = p.getPersistentDataContainer();
        pdc.set(outKey, PersistentDataType.LONG, withdrawnToday(p) + pesos);
        pdc.set(dayKey, PersistentDataType.LONG, today());
    }

    // ------------------------------------------------------------------ operaciones

    /** Saca efectivo de la tarjeta. */
    void withdraw(Player p, long pesos) {
        if (!checkAtm(p)) {
            return;
        }
        long max = plugin.getConfig().getLong("efectivo.retiro-maximo", 10_000);
        if (pesos <= 0 || (max > 0 && pesos > max)) {
            plugin.send(p, "cash-invalid", "maximo", money(max));
            return;
        }
        long limit = plugin.getConfig().getLong("efectivo.limite-diario", 25_000);
        long done = withdrawnToday(p);
        if (limit > 0 && !p.hasPermission(Commands.ADMIN) && done + pesos > limit) {
            plugin.send(p, "cash-daily-limit", "limite", money(limit), "queda", money(Math.max(0, limit - done)));
            return;
        }
        long fee = fee(p, pesos);
        double card = plugin.shop().balance(p);
        if (card + 1e-9 < pesos + fee) {
            plugin.send(p, "cash-no-card", "dinero", money(pesos + fee), "tarjeta", plugin.shop().money(card));
            return;
        }
        if (!plugin.shop().withdraw(p, pesos, "efectivo-sacar", "cajero")) {
            plugin.send(p, "cash-no-card", "dinero", money(pesos + fee), "tarjeta", plugin.shop().money(card));
            return;
        }
        if (fee > 0 && !plugin.shop().withdraw(p, fee, "cajero-comision", "")) {
            fee = 0;   // no debería pasar: ya se revisó el saldo
        }
        give(p, pesos);
        addWithdrawn(p, pesos);
        record(pesos, 0, 0);
        p.playSound(p.getLocation(), Sound.ITEM_BOOK_PAGE_TURN, 1f, 1.4f);
        plugin.send(p, fee > 0 ? "cash-withdrawn-fee" : "cash-withdrawn", "dinero", money(pesos), "comision", money(fee),
                "tarjeta", plugin.shop().money(plugin.shop().balance(p)));
    }

    /** Deposita efectivo a la tarjeta ({@code pesos} &lt;= 0 = todo). */
    void deposit(Player p, long pesos) {
        if (!checkAtm(p)) {
            return;
        }
        long have = carried(p);
        long amount = pesos <= 0 ? have : pesos;
        if (amount <= 0 || have < amount) {
            plugin.send(p, "cash-not-enough", "dinero", money(amount), "efectivo", money(have));
            return;
        }
        if (!take(p, amount)) {
            plugin.send(p, "cash-not-enough", "dinero", money(amount), "efectivo", money(have));
            return;
        }
        if (!plugin.shop().payOffline(p, amount, "efectivo-depositar", "cajero")) {
            give(p, amount);   // se devuelve: la economía no respondió
            plugin.send(p, "bank-error");
            return;
        }
        record(0, amount, 0);
        p.playSound(p.getLocation(), Sound.BLOCK_CHAIN_PLACE, 1f, 1.2f);
        plugin.send(p, "cash-deposited", "dinero", money(amount), "tarjeta", plugin.shop().money(plugin.shop().balance(p)));
    }

    /** Cambia todo el efectivo por las menos piezas posibles. */
    void change(Player p) {
        if (!checkAtm(p)) {
            return;
        }
        long have = carried(p);
        if (have <= 0) {
            plugin.send(p, "cash-none");
            return;
        }
        remove(p, counts(p));
        give(p, have);
        plugin.send(p, "cash-changed", "dinero", money(have));
    }

    /** Da efectivo a otro jugador que está al lado. */
    void hand(Player from, Player to, long pesos) {
        double max = plugin.getConfig().getDouble("efectivo.distancia-dar", 4);
        if (to.equals(from) || !to.getWorld().equals(from.getWorld()) || to.getLocation().distanceSquared(from.getLocation()) > max * max) {
            plugin.send(from, "cash-too-far", "jugador", to.getName(), "bloques", String.valueOf((int) max));
            return;
        }
        if (plugin.antiAlt() != null && !plugin.antiAlt().canPay(from)) {
            return;   // cuentas nuevas: igual que /pagar
        }
        if (pesos <= 0 || !take(from, pesos)) {
            plugin.send(from, "cash-not-enough", "dinero", money(Math.max(0, pesos)), "efectivo", money(carried(from)));
            return;
        }
        give(to, pesos);
        from.playSound(from.getLocation(), Sound.ITEM_BUNDLE_DROP_CONTENTS, 1f, 1.3f);
        to.playSound(to.getLocation(), Sound.ITEM_BUNDLE_INSERT, 1f, 1.3f);
        plugin.send(from, "cash-gave", "jugador", to.getName(), "dinero", money(pesos));
        plugin.send(to, "cash-got", "jugador", from.getName(), "dinero", money(pesos));
        plugin.getLogger().info("Efectivo: " + from.getName() + " le dio " + money(pesos) + " a " + to.getName());
    }

    /**
     * Pago en efectivo cuando a la tarjeta no le alcanza (lo llama {@link Shop#withdraw}): deposita en la tarjeta
     * lo que falte, en pesos enteros, con el efectivo que lleva. true si lo cubrió.
     */
    boolean cover(Player p, double missing) {
        if (!enabled() || !plugin.getConfig().getBoolean("efectivo.pagar-con-efectivo", true) || !Bukkit.isPrimaryThread()) {
            return false;
        }
        long pesos = (long) Math.ceil(missing - 1e-9);
        if (pesos <= 0 || carried(p) < pesos || !take(p, pesos)) {
            return false;
        }
        if (!plugin.shop().payOffline(p, pesos, "efectivo-depositar", "pago en efectivo")) {
            give(p, pesos);
            return false;
        }
        record(0, pesos, 0);
        plugin.send(p, "cash-paid", "dinero", money(pesos));
        return true;
    }

    private boolean checkAtm(Player p) {
        if (!enabled()) {
            plugin.send(p, "cash-disabled");
            return false;
        }
        if (!atAtm(p)) {
            plugin.send(p, "cash-no-atm");
            return false;
        }
        return true;
    }

    /** Suma a los contadores del efectivo en la calle (botanic_cash). */
    private void record(long emitted, long redeemed, long destroyed) {
        if (!plugin.db().available()) {
            return;
        }
        plugin.db().write("contador del efectivo", c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE botanic_cash SET emitted = emitted + ?, redeemed = redeemed + ?, destroyed = destroyed + ? WHERE id = 1")) {
                ps.setLong(1, emitted);
                ps.setLong(2, redeemed);
                ps.setLong(3, destroyed);
                ps.executeUpdate();
            }
            return null;
        });
    }

    /** Efectivo en la calle, en centavos (para la masa monetaria del Índice Botánico). 0 si la tabla no existe. */
    static long outstandingCents(java.sql.Connection c) {
        try (Statement st = c.createStatement();
             java.sql.ResultSet rs = st.executeQuery("SELECT emitted - redeemed - destroyed FROM botanic_cash WHERE id = 1")) {
            return rs.next() ? Math.max(0, rs.getLong(1)) * 100 : 0;
        } catch (java.sql.SQLException e) {
            return 0;
        }
    }

    // ------------------------------------------------------------------ menú del cajero

    void openAtm(Player p) {
        if (!checkAtm(p)) {
            return;
        }
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<dark_green><bold>Cajero automático";
            }

            @Override
            List<String> text(Player viewer) {
                List<String> t = new ArrayList<>();
                t.add("Tarjeta: <gold>" + plugin.shop().money(plugin.shop().balance(viewer)));
                t.add("Efectivo: <gold>" + money(carried(viewer)));
                long limit = plugin.getConfig().getLong("efectivo.limite-diario", 25_000);
                if (limit > 0) {
                    t.add("Puedes sacar hoy: <white>" + money(Math.max(0, limit - withdrawnToday(viewer))));
                }
                long fee = fee(viewer, 100);
                if (fee > 0) {
                    t.add("<red>Este cajero cobra " + plugin.getConfig().getDouble("efectivo.comision-cajero-fuera", 2.0) + "% de comisión.");
                }
                return t;
            }

            @Override
            List<Button> buttons(Player viewer) {
                List<Button> b = new ArrayList<>();
                for (int v : new int[]{100, 500, 1000, 5000}) {
                    b.add(new Button("<green><bold>Sacar " + money(v), v >= 1000 ? Material.PAPER : Material.GOLD_NUGGET,
                            List.of("De tu tarjeta a billetes."), pl -> withdraw(pl, v)));
                }
                b.add(new Button("<yellow><bold>Otra cantidad", Material.WRITABLE_BOOK,
                        List.of("Escribe /efectivo sacar <cantidad>", "o /efectivo depositar <cantidad>."), pl -> {
                            pl.closeInventory();
                            plugin.send(pl, "cash-help");
                        }));
                b.add(new Button("<gold><bold>Depositar todo", Material.GOLD_BLOCK,
                        List.of("Todo tu efectivo a la tarjeta."), pl -> deposit(pl, 0)));
                b.add(new Button("<aqua><bold>Cambiar billetes", Material.EMERALD,
                        List.of("Junta tus monedas y billetes", "en las menos piezas posibles."), pl -> change(pl)));
                return b;
            }
        });
    }

    // ------------------------------------------------------------------ comandos

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] args) {
        if (cmd.getName().equalsIgnoreCase("cajero")) {
            if (s instanceof Player p) {
                openAtm(p);
            } else {
                plugin.send(s, "only-players");
            }
            return true;
        }
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        if (sub.equals("cajero") || sub.equals("admin")) {
            admin(s, args);
            return true;
        }
        if (!(s instanceof Player p)) {
            plugin.send(s, "only-players");
            return true;
        }
        if (!enabled()) {
            plugin.send(p, "cash-disabled");
            return true;
        }
        switch (sub) {
            case "sacar", "retirar" -> {
                long n = args.length >= 2 ? pesos(args[1]) : -1;
                if (n <= 0) {
                    plugin.send(p, "usage", "usage", "/efectivo sacar <cantidad>");
                } else {
                    withdraw(p, n);
                }
            }
            case "depositar", "guardar" -> {
                boolean all = args.length < 2 || args[1].equalsIgnoreCase("todo") || args[1].equalsIgnoreCase("all");
                long n = all ? 0 : pesos(args[1]);
                if (!all && n <= 0) {
                    plugin.send(p, "usage", "usage", "/efectivo depositar <cantidad|todo>");
                } else {
                    deposit(p, n);
                }
            }
            case "dar", "pagar" -> {
                if (args.length < 3) {
                    plugin.send(p, "usage", "usage", "/efectivo dar <jugador> <cantidad>");
                    return true;
                }
                Player to = Bukkit.getPlayerExact(args[1]);
                long n = pesos(args[2]);
                if (to == null) {
                    plugin.send(p, "pay-unknown", "jugador", args[1]);
                } else if (n <= 0) {
                    plugin.send(p, "usage", "usage", "/efectivo dar <jugador> <cantidad>");
                } else {
                    hand(p, to, n);
                }
            }
            case "cambiar" -> change(p);
            case "" , "contar" -> count(p);
            default -> plugin.send(p, "cash-help");
        }
        return true;
    }

    private void count(Player p) {
        int[] n = counts(p);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n.length; i++) {
            if (n[i] > 0) {
                sb.append(sb.isEmpty() ? "" : ", ").append(n[i]).append(" × ").append(money(DENOMINATIONS[i]));
            }
        }
        plugin.send(p, "cash-count", "efectivo", money(carried(p)), "piezas", sb.isEmpty() ? "nada" : sb.toString(),
                "tarjeta", plugin.shop().money(plugin.shop().balance(p)));
        plugin.send(p, "cash-help");
    }

    /** "1,500" o "$20" → pesos enteros; -1 si no es válido. */
    static long pesos(String text) {
        try {
            long v = Long.parseLong(text.replace("$", "").replace(",", "").trim());
            return v > 0 && v <= 100_000_000L ? v : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** /efectivo cajero poner|quitar|lista y /efectivo admin dar <jugador> <cantidad> (staff). */
    private void admin(CommandSender s, String[] args) {
        if (!s.hasPermission(Commands.ADMIN)) {
            plugin.send(s, "no-permission");
            return;
        }
        String what = args.length >= 2 ? args[1].toLowerCase(Locale.ROOT) : "";
        if (args[0].equalsIgnoreCase("admin")) {
            if (what.equals("dar") && args.length >= 4 && Bukkit.getPlayerExact(args[2]) != null && pesos(args[3]) > 0) {
                Player to = Bukkit.getPlayerExact(args[2]);
                long n = pesos(args[3]);
                give(to, n);
                record(n, 0, 0);
                plugin.ledger().log(to, "efectivo-admin", n, "por " + s.getName());
                s.sendMessage(Botanic.MM.deserialize("<green>Le diste " + money(n) + " en efectivo a " + to.getName() + "."));
            } else {
                plugin.send(s, "usage", "usage", "/efectivo admin dar <jugador> <cantidad>");
            }
            return;
        }
        List<String> atms = new ArrayList<>(plugin.getConfig().getStringList("efectivo.cajeros"));
        if (what.equals("lista")) {
            s.sendMessage(Botanic.MM.deserialize("<gold>Cajeros (" + atms.size() + "):</gold> <gray>" + String.join(" · ", atms)));
            return;
        }
        if (!(s instanceof Player p) || !(what.equals("poner") || what.equals("quitar"))) {
            plugin.send(s, "usage", "usage", "/efectivo cajero <poner|quitar|lista> (mirando un bloque)");
            return;
        }
        Block b = p.getTargetBlockExact(6);
        if (b == null || b.getType().isAir()) {
            plugin.send(p, "usage", "usage", "/efectivo cajero <poner|quitar|lista> (mirando un bloque)");
            return;
        }
        String k = atmKey(b);
        if (what.equals("poner")) {
            if (!atms.contains(k)) {
                atms.add(k);
            }
            p.sendMessage(Botanic.MM.deserialize("<green>Cajero automático puesto en " + k + ". Clic derecho al bloque para usarlo."));
        } else {
            atms.remove(k);
            UUID d = displays.remove(k);
            if (d != null && Bukkit.getEntity(d) != null) {
                Bukkit.getEntity(d).remove();
            }
            p.sendMessage(Botanic.MM.deserialize("<yellow>Cajero quitado de " + k + "."));
        }
        plugin.getConfig().set("efectivo.cajeros", atms);
        plugin.saveConfig();
        tickDisplays();
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] args) {
        List<String> out = new ArrayList<>();
        if (cmd.getName().equalsIgnoreCase("cajero")) {
            return out;
        }
        if (args.length == 1) {
            out.addAll(List.of("contar", "sacar", "depositar", "dar", "cambiar"));
            if (s.hasPermission(Commands.ADMIN)) {
                out.addAll(List.of("cajero", "admin"));
            }
        } else if (args.length == 2 && args[0].equalsIgnoreCase("dar")) {
            Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
        } else if (args.length == 2 && (args[0].equalsIgnoreCase("sacar") || args[0].equalsIgnoreCase("depositar"))) {
            out.addAll(List.of("100", "500", "1000"));
            if (args[0].equalsIgnoreCase("depositar")) {
                out.add("todo");
            }
        } else if (args.length == 3 && args[0].equalsIgnoreCase("dar")) {
            out.addAll(List.of("20", "100", "500"));
        } else if (args.length == 2 && args[0].equalsIgnoreCase("cajero")) {
            out.addAll(List.of("poner", "quitar", "lista"));
        }
        String last = args.length == 0 ? "" : args[args.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(o -> !o.toLowerCase(Locale.ROOT).startsWith(last));
        return out;
    }

    // ------------------------------------------------------------------ eventos

    /** Agachado + clic derecho a un jugador con efectivo en la mano: le das una pieza. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHand(PlayerInteractEntityEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || !(e.getRightClicked() instanceof Player to) || !e.getPlayer().isSneaking()) {
            return;
        }
        Player p = e.getPlayer();
        ItemStack held = p.getInventory().getItemInMainHand();
        int v = valueOf(held);
        if (v <= 0 || !enabled() || plugin.npcs() != null && plugin.npcs().idOf(to) != null) {
            return;
        }
        e.setCancelled(true);
        if (plugin.antiAlt() != null && !plugin.antiAlt().canPay(p)) {
            return;
        }
        ItemStack one = held.clone();
        one.setAmount(1);
        held.setAmount(held.getAmount() - 1);
        p.getInventory().setItemInMainHand(held.getAmount() <= 0 ? null : held);
        for (ItemStack rest : to.getInventory().addItem(one).values()) {
            to.getWorld().dropItem(to.getLocation(), rest, d -> d.setOwner(to.getUniqueId()));
        }
        p.playSound(p.getLocation(), Sound.ITEM_BUNDLE_DROP_CONTENTS, 0.8f, 1.4f);
        to.playSound(to.getLocation(), Sound.ITEM_BUNDLE_INSERT, 0.8f, 1.4f);
        plugin.send(p, "cash-gave", "jugador", to.getName(), "dinero", money(v));
        plugin.send(to, "cash-got", "jugador", p.getName(), "dinero", money(v));
    }

    /** Clic derecho a un cajero automático. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onAtmClick(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND || e.getClickedBlock() == null) {
            return;
        }
        if (!plugin.getConfig().getStringList("efectivo.cajeros").contains(atmKey(e.getClickedBlock()))) {
            return;
        }
        e.setCancelled(true);
        openAtm(e.getPlayer());
    }

    /** El efectivo en el suelo enseña cuánto vale. */
    @EventHandler(ignoreCancelled = true)
    public void onSpawn(ItemSpawnEvent e) {
        label(e.getEntity());
    }

    @EventHandler(ignoreCancelled = true)
    public void onMerge(ItemMergeEvent e) {
        if (isCash(e.getTarget().getItemStack())) {
            Item target = e.getTarget();
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (target.isValid()) {
                    label(target);
                }
            });
        }
    }

    private void label(Item item) {
        int v = valueOf(item.getItemStack());
        if (v <= 0) {
            return;
        }
        item.customName(line(color(v) + money((long) v * item.getItemStack().getAmount())));
        item.setCustomNameVisible(true);
    }

    /** Efectivo que se quema, explota o desaparece del suelo: deja de existir. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBurn(EntityDamageEvent e) {
        if (e.getEntity() instanceof Item item) {
            int v = valueOf(item.getItemStack());
            if (v > 0) {
                long lost = (long) v * item.getItemStack().getAmount();
                item.remove();
                record(0, 0, lost);
                plugin.getLogger().info("Efectivo destruido (" + e.getCause() + "): " + money(lost));
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDespawn(ItemDespawnEvent e) {
        int v = valueOf(e.getEntity().getItemStack());
        if (v > 0) {
            record(0, 0, (long) v * e.getEntity().getItemStack().getAmount());
        }
    }

    /** El efectivo no sirve para fabricar, ni se renombra, ni se le vende a los aldeanos. */
    @EventHandler
    public void onCraft(PrepareItemCraftEvent e) {
        for (ItemStack it : e.getInventory().getMatrix()) {
            if (isCash(it)) {
                e.getInventory().setResult(null);
                return;
            }
        }
    }

    @EventHandler
    public void onAnvil(PrepareAnvilEvent e) {
        if (isCash(e.getInventory().getFirstItem()) || isCash(e.getInventory().getSecondItem())) {
            e.setResult(null);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onTrade(InventoryClickEvent e) {
        InventoryType t = e.getInventory().getType();
        if (t != InventoryType.MERCHANT && t != InventoryType.CARTOGRAPHY && t != InventoryType.LOOM
                && t != InventoryType.STONECUTTER && t != InventoryType.CRAFTER) {
            return;
        }
        ItemStack moving = e.isShiftClick() ? e.getCurrentItem() : e.getCursor();
        if (e.getHotbarButton() >= 0) {
            moving = e.getWhoClicked().getInventory().getItem(e.getHotbarButton());
        }
        if (isCash(moving)) {
            e.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------ letrero de los cajeros

    private void tickDisplays() {
        List<String> atms = plugin.getConfig().getStringList("efectivo.cajeros");
        displays.keySet().removeIf(k -> {
            if (atms.contains(k)) {
                return false;
            }
            Entity e = Bukkit.getEntity(displays.get(k));
            if (e != null) {
                e.remove();
            }
            return true;
        });
        for (String k : atms) {
            Location l = atmLocation(k);
            if (l == null || !l.getWorld().isChunkLoaded(l.getBlockX() >> 4, l.getBlockZ() >> 4)) {
                continue;
            }
            UUID id = displays.get(k);
            Entity old = id == null ? null : Bukkit.getEntity(id);
            if (old != null && old.isValid()) {
                continue;
            }
            Location at = l.clone().add(0.5, 1.6, 0.5);
            TextDisplay d = l.getWorld().spawn(at, TextDisplay.class, t -> {
                t.text(Botanic.MM.deserialize("<dark_green><bold>⛃ Cajero automático</bold></dark_green>\n<gray>Clic derecho · efectivo"));
                t.setBillboard(Display.Billboard.CENTER);
                t.setPersistent(false);
                t.setViewRange(0.3f);
                t.getPersistentDataContainer().set(displayKey, PersistentDataType.STRING, k);
            });
            displays.put(k, d.getUniqueId());
        }
    }

    // ------------------------------------------------------------------ config de servidores que ya existen

    /**
     * Una sola vez (efectivo.version-config): el Banquero ofrece el cajero y los textos que hablaban del
     * "bolsillo" hablan ahora de la tarjeta. No toca lo demás que el dueño haya editado.
     */
    private void migrateConfig() {
        FileConfiguration c = plugin.getConfig();
        org.bukkit.configuration.Configuration d = c.getDefaults();
        int target = 1;
        if (d == null || c.getInt("efectivo.version-config", 0) >= target) {
            return;
        }
        List<String> changed = new ArrayList<>();
        String opts = "aldeanos-plaza.lista.banquero.opciones";
        List<Map<?, ?>> options = new ArrayList<>(c.getMapList(opts));
        boolean hasAtm = options.stream().anyMatch(m -> "cajero".equals(String.valueOf(m.get("comando"))));
        if (c.isSet(opts) && !hasAtm) {
            for (Map<?, ?> m : d.getMapList(opts)) {
                if ("cajero".equals(String.valueOf(m.get("comando")))) {
                    options.add(m);
                }
            }
            c.set(opts, options);
            changed.add(opts);
        }
        for (String k : List.of("messages.money-balance", "messages.bank-balance", "messages.bank-withdrawn", "messages.pay-sent",
                "messages.pay-received", "aldeanos-plaza.lista.banquero.texto")) {
            if (d.isSet(k)) {
                c.set(k, d.get(k));
                changed.add(k);
            }
        }
        // si el Banquero ya está puesto, su texto también vive en npcs.banquero
        if (c.isSet("npcs.banquero.texto") && d.isSet("aldeanos-plaza.lista.banquero.texto")) {
            c.set("npcs.banquero.texto", d.get("aldeanos-plaza.lista.banquero.texto"));
            changed.add("npcs.banquero.texto");
        }
        if (c.isSet("npcs.banquero.opciones")) {
            List<Map<?, ?>> placed = new ArrayList<>(c.getMapList("npcs.banquero.opciones"));
            if (placed.stream().noneMatch(m -> "cajero".equals(String.valueOf(m.get("comando"))))) {
                for (Map<?, ?> m : d.getMapList(opts)) {
                    if ("cajero".equals(String.valueOf(m.get("comando")))) {
                        placed.add(m);
                    }
                }
                c.set("npcs.banquero.opciones", placed);
                changed.add("npcs.banquero.opciones");
            }
        }
        c.set("efectivo.version-config", target);
        plugin.saveConfig();
        plugin.getLogger().info("Efectivo: config actualizada " + changed);
    }
}
