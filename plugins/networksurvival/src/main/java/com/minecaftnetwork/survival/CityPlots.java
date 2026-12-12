package com.minecaftnetwork.survival;

import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.BlockState;
import org.bukkit.block.Container;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * T3.4: parcelas de las ciudades nuevas ({@code /ciudad parcela ...}). El gobierno (CREAR_PARCELA) marca dos esquinas y
 * crea la parcela en venta o en alquiler; los ciudadanos la compran o alquilan. En cada venta se destruye el 10 % y en
 * cada alquiler el 5 % (sumideros); el resto va a la tesorería o, en una reventa, al vendedor. El Alcalde fija un
 * impuesto diario (dentro de un rango) que cada parcela multiplica por su tipo.
 *
 * <p>Una vez al día (aunque se reinicie, tabla server_jobs) se suman los impuestos y se revisa la morosidad con
 * {@link PlotRules}: gracia → congelada → desalojo (los cofres de la parcela van al buzón del dueño).
 */
final class CityPlots {

    private static final List<String> KINDS = List.of("RESIDENCIAL", "COMERCIAL", "AGRICOLA", "EMBAJADA");

    private final NetworkSurvival plugin;
    private final Map<UUID, Location[]> corners = new HashMap<>();
    private BukkitTask task;

    CityPlots(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    private AsyncDb db() {
        return plugin.dataLayer() == null ? null : plugin.dataLayer().db();
    }

    private CityLands lands() {
        return plugin.cityLands();
    }

    private double cfgD(String k, double def) {
        return plugin.getConfig().getDouble("ciudades.parcelas." + k, def);
    }

    private int cfgI(String k, int def) {
        return plugin.getConfig().getInt("ciudades.parcelas." + k, def);
    }

    private String money(long cents) {
        return plugin.shop().money(EconomyService.dollars(cents));
    }

    void start() {
        stop();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::daily, 20L * 90, 20L * 1800);   // cada 30 min mira si toca
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    // ------------------------------------------------------------------ comandos

    void command(Player p, CityLands.CityInfo c, String[] args) {
        String sub = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        switch (sub) {
            case "esquina" -> corner(p);
            case "crear" -> create(p, c, args);
            case "comprar", "alquilar" -> buy(p, c);
            case "pagar" -> pay(p);
            case "vender" -> sell(p, args);
            case "precio" -> price(p, c, args);
            case "dejar" -> abandon(p);
            case "confiar" -> trust(p, args);
            case "quitar" -> delete(p, c);
            case "lista" -> list(p, c);
            default -> here(p);
        }
    }

    /** /ciudad impuesto <dólares>: impuesto diario base (dentro del rango). */
    void tax(Player p, CityLands.CityInfo c, String[] args) {
        if (c == null) {
            plugin.send(p, "city2-not-member");
            return;
        }
        if (!CityPerms.has(c.role(p.getUniqueId()), c.extra(p.getUniqueId()), CityPerms.Perm.GESTIONAR)) {
            plugin.send(p, "city2-no-perm", "perm", "gestionar");
            return;
        }
        long min = EconomyService.cents(cfgD("impuesto-minimo", 0));
        long max = EconomyService.cents(cfgD("impuesto-maximo", 100));
        long v;
        try {
            v = args.length > 1 ? EconomyService.parse(args[1]) : -1;
        } catch (RuntimeException e) {
            v = -1;
        }
        if (v < min || v > max) {
            plugin.send(p, "plot-tax-range", "min", money(min), "max", money(max));
            return;
        }
        long tax = v;
        UUID me = p.getUniqueId();
        db().onMain(db().transaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("UPDATE cities SET daily_tax = ? WHERE id = ?")) {
                ps.setLong(1, tax);
                ps.setInt(2, c.id());
                ps.executeUpdate();
            }
            FoundationStore.audit(conn, c.id(), me, "IMPUESTO", null, money(tax) + " al día", System.currentTimeMillis());
            return true;
        }), ok -> plugin.send(p, "plot-tax-set", "money", money(tax)), "impuesto de la ciudad");
    }

    private void corner(Player p) {
        Location[] cs = corners.computeIfAbsent(p.getUniqueId(), k -> new Location[2]);
        int i = cs[0] == null || cs[1] != null ? 0 : 1;
        if (i == 0) {
            cs[1] = null;
        }
        cs[i] = p.getLocation().getBlock().getLocation();
        plugin.send(p, i == 0 ? "plot-corner-1" : "plot-corner-2", "x", String.valueOf(cs[i].getBlockX()), "z", String.valueOf(cs[i].getBlockZ()));
    }

    private void create(Player p, CityLands.CityInfo c, String[] args) {
        if (c == null) {
            plugin.send(p, "city2-not-member");
            return;
        }
        if (!CityPerms.has(c.role(p.getUniqueId()), c.extra(p.getUniqueId()), CityPerms.Perm.CREAR_PARCELA)) {
            plugin.send(p, "city2-no-perm", "perm", "crear_parcela");
            return;
        }
        if (args.length < 5) {
            plugin.send(p, "usage", "usage", "/ciudad parcela crear <residencial|comercial|agricola> <venta|alquiler> <precio>");
            return;
        }
        String kind = args[2].toUpperCase(Locale.ROOT);
        String mode = args[3].toUpperCase(Locale.ROOT);
        if (!KINDS.contains(kind) || kind.equals("EMBAJADA") || !(mode.equals("VENTA") || mode.equals("ALQUILER"))) {
            plugin.send(p, "usage", "usage", "/ciudad parcela crear <residencial|comercial|agricola> <venta|alquiler> <precio>");
            return;
        }
        long price;
        try {
            price = EconomyService.parse(args[4]);
        } catch (RuntimeException e) {
            price = -1;
        }
        long min = EconomyService.cents(mode.equals("VENTA") ? cfgD("precio-minimo", 2000) : cfgD("precio-minimo-alquiler", 300));
        if (price < min) {
            plugin.send(p, "plot-price-min", "min", money(min));
            return;
        }
        Location[] cs = corners.get(p.getUniqueId());
        if (cs == null || cs[0] == null || cs[1] == null || cs[0].getWorld() != cs[1].getWorld()) {
            plugin.send(p, "plot-need-corners");
            return;
        }
        World w = cs[0].getWorld();
        CityIndex.Box box = new CityIndex.Box(-1, c.id(), w.getName(), Math.min(cs[0].getBlockX(), cs[1].getBlockX()), w.getMinHeight(),
                Math.min(cs[0].getBlockZ(), cs[1].getBlockZ()), Math.max(cs[0].getBlockX(), cs[1].getBlockX()), w.getMaxHeight() - 1,
                Math.max(cs[0].getBlockZ(), cs[1].getBlockZ()));
        CityIndex.Area area = lands().index().city(c.id());
        if (area == null || !box.insideArea(area) || lands().index().overlapsPlot(box)) {
            plugin.send(p, "plot-bad-area");
            return;
        }
        int central = Math.max(0, plugin.getConfig().getInt("ciudades.radio-zona-central", 15));
        if (box.minX() <= c.coreX() + central && box.maxX() >= c.coreX() - central && box.minZ() <= c.coreZ() + central
                && box.maxZ() >= c.coreZ() - central) {
            plugin.send(p, "plot-in-central");
            return;
        }
        int max = plugin.getConfig().getInt("ciudades.niveles." + c.level() + ".max-parcelas", 10);
        if (lands().index().plotsOf(c.id()).size() >= max) {
            plugin.send(p, "plot-max", "max", String.valueOf(max));
            return;
        }
        long pr = price;
        UUID me = p.getUniqueId();
        db().onMain(db().transaction(conn -> {
            int id;
            try (PreparedStatement ps = conn.prepareStatement("INSERT INTO plots (city_id, min_x, min_y, min_z, max_x, max_y, max_z, kind, mode, price, "
                    + "daily_tax, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?)", Statement.RETURN_GENERATED_KEYS)) {
                ps.setInt(1, c.id());
                ps.setInt(2, box.minX());
                ps.setInt(3, box.minY());
                ps.setInt(4, box.minZ());
                ps.setInt(5, box.maxX());
                ps.setInt(6, box.maxY());
                ps.setInt(7, box.maxZ());
                ps.setString(8, kind);
                ps.setString(9, mode);
                ps.setLong(10, pr);
                ps.setTimestamp(11, new Timestamp(System.currentTimeMillis()));
                ps.executeUpdate();
                try (ResultSet rs = ps.getGeneratedKeys()) {
                    rs.next();
                    id = rs.getInt(1);
                }
            }
            FoundationStore.audit(conn, c.id(), me, "PARCELA_CREAR", null, "#" + id + " " + kind + " " + mode + " " + money(pr), System.currentTimeMillis());
            return id;
        }), id -> {
            corners.remove(p.getUniqueId());
            lands().reload();
            plugin.send(p, "plot-created", "id", String.valueOf(id), "kind", kind.toLowerCase(Locale.ROOT),
                    "mode", mode.toLowerCase(Locale.ROOT), "money", money(pr));
        }, "crear parcela");
    }

    private record Plot(int id, int city, String kind, String mode, long price, UUID owner, long rentUntil, long taxDebt, String state) {}

    private static Plot read(Connection c, int id, boolean lock) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT id, city_id, kind, mode, price, owner, rent_paid_until, tax_debt, state FROM plots "
                + "WHERE id = ?" + (lock ? " FOR UPDATE" : ""))) {
            ps.setInt(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                byte[] o = rs.getBytes(6);
                Timestamp r = rs.getTimestamp(7);
                return new Plot(rs.getInt(1), rs.getInt(2), rs.getString(3), rs.getString(4), rs.getLong(5),
                        o == null ? null : EconomyStore.uuid(o), r == null ? 0 : r.getTime(), rs.getLong(8), rs.getString(9));
            }
        }
    }

    private CityIndex.Box boxHere(Player p) {
        CityIndex.Box b = lands().plotBoxAt(p.getLocation());
        if (b == null) {
            plugin.send(p, "plot-not-here");
        }
        return b;
    }

    private void here(Player p) {
        CityIndex.Box b = lands().plotBoxAt(p.getLocation());
        if (b == null) {
            plugin.send(p, "plot-help");
            return;
        }
        db().onMain(db().query(conn -> read(conn, b.plotId(), false)), pl -> {
            if (pl == null) {
                return;
            }
            String forSale = pl.owner() == null ? (pl.price() > 0 ? "plot-for-" + pl.mode().toLowerCase(Locale.ROOT) : "plot-not-for-sale")
                    : pl.mode().equals("VENTA") && pl.price() > 0 ? "plot-for-resale" : "plot-owned";
            plugin.send(p, "plot-info", "id", String.valueOf(pl.id()), "kind", pl.kind().toLowerCase(Locale.ROOT),
                    "owner", pl.owner() == null ? "-" : String.valueOf(Bukkit.getOfflinePlayer(pl.owner()).getName()),
                    "state", pl.state().toLowerCase(Locale.ROOT), "debt", money(pl.taxDebt()),
                    "size", (b.maxX() - b.minX() + 1) + "×" + (b.maxZ() - b.minZ() + 1));
            plugin.send(p, forSale, "money", money(pl.price()));
        }, "parcela");
    }

    /** Compra o alquila la parcela donde está. El dinero se cobra antes y se devuelve si otro se adelantó. */
    private void buy(Player p, CityLands.CityInfo mine) {
        CityIndex.Box b = boxHere(p);
        if (b == null) {
            return;
        }
        CityLands.CityInfo c = lands().city(b.cityId());
        UUID me = p.getUniqueId();
        if (c == null || mine == null || mine.id() != c.id() || !CityPerms.has(c.role(me), c.extra(me), CityPerms.Perm.COMPRAR_PARCELA)) {
            plugin.send(p, "plot-only-citizens");
            return;
        }
        db().onMain(db().query(conn -> read(conn, b.plotId(), false)), pl -> {
            if (pl == null || pl.price() <= 0 || me.equals(pl.owner())
                    || (pl.owner() != null && !pl.mode().equals("VENTA"))) {
                plugin.send(p, "plot-not-for-sale");
                return;
            }
            if (pl.kind().equals("EMBAJADA")) {
                plugin.send(p, "plot-embassy");
                return;
            }
            boolean rent = pl.mode().equals("ALQUILER");
            long price = pl.price();
            if (!plugin.shop().withdraw(p, EconomyService.dollars(price), rent ? "parcela-alquiler" : "parcela-compra", "#" + pl.id())) {
                plugin.send(p, "shop-no-money", "price", money(price), "balance", plugin.shop().money(plugin.shop().balance(p)));
                return;
            }
            PlotRules.Split split = PlotRules.split(price, rent ? cfgD("impuesto-alquiler-servidor", 0.05) : cfgD("impuesto-venta-servidor", 0.10));
            UUID seller = pl.owner();
            long now = System.currentTimeMillis();
            db().transaction(conn -> {
                Plot cur = read(conn, pl.id(), true);
                if (cur == null || cur.price() != price || !java.util.Objects.equals(cur.owner(), seller)) {
                    return false;
                }
                try (PreparedStatement ps = conn.prepareStatement("UPDATE plots SET owner = ?, state = 'OCUPADA', tax_debt = 0, tax_debt_since = NULL, "
                        + "rent_paid_until = ?, price = ? WHERE id = ?")) {
                    ps.setBytes(1, EconomyStore.bytes(me));
                    ps.setTimestamp(2, rent ? new Timestamp(PlotRules.renew(0, now)) : null);
                    ps.setLong(3, rent ? price : 0);
                    ps.setInt(4, pl.id());
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = conn.prepareStatement("DELETE FROM plot_trust WHERE plot_id = ?")) {
                    ps.setInt(1, pl.id());
                    ps.executeUpdate();
                }
                if (seller == null) {
                    treasury(conn, c.id(), split.toSeller());
                }
                FoundationStore.audit(conn, c.id(), me, rent ? "PARCELA_ALQUILAR" : "PARCELA_COMPRAR", seller, "#" + pl.id() + " " + money(price)
                        + " (destruido " + money(split.burned()) + ")", now);
                return true;
            }).whenComplete((ok, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
                if (err != null || !ok) {
                    plugin.shop().payOffline(p, EconomyService.dollars(price), "parcela-devolucion", "#" + pl.id());
                    plugin.send(p, err != null ? "found-error" : "plot-not-for-sale");
                    if (err != null) {
                        plugin.getLogger().warning("Parcela #" + pl.id() + ": " + err);
                    }
                    return;
                }
                if (seller != null) {
                    plugin.shop().payOffline(Bukkit.getOfflinePlayer(seller), EconomyService.dollars(split.toSeller()), "parcela-venta", "#" + pl.id());
                }
                lands().reload();
                plugin.send(p, rent ? "plot-rented" : "plot-bought", "id", String.valueOf(pl.id()), "money", money(price),
                        "burned", money(split.burned()));
            }));
        }, "comprar parcela");
    }

    static void treasury(Connection conn, int city, long cents) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("UPDATE cities SET treasury = treasury + ? WHERE id = ?")) {
            ps.setLong(1, cents);
            ps.setInt(2, city);
            ps.executeUpdate();
        }
    }

    /** Paga la semana de alquiler (si es de alquiler) y la deuda de impuestos. Lo cobrado va a la tesorería. */
    private void pay(Player p) {
        CityIndex.Box b = boxHere(p);
        if (b == null) {
            return;
        }
        UUID me = p.getUniqueId();
        db().onMain(db().query(conn -> read(conn, b.plotId(), false)), pl -> {
            if (pl == null || !me.equals(pl.owner())) {
                plugin.send(p, "plot-not-yours");
                return;
            }
            boolean rent = pl.mode().equals("ALQUILER");
            long rentPart = rent ? pl.price() : 0;
            long total = rentPart + pl.taxDebt();
            if (total <= 0) {
                plugin.send(p, "plot-nothing-to-pay");
                return;
            }
            if (!plugin.shop().withdraw(p, EconomyService.dollars(total), "parcela-pago", "#" + pl.id())) {
                plugin.send(p, "shop-no-money", "price", money(total), "balance", plugin.shop().money(plugin.shop().balance(p)));
                return;
            }
            PlotRules.Split split = PlotRules.split(rentPart, cfgD("impuesto-alquiler-servidor", 0.05));
            long now = System.currentTimeMillis();
            db().transaction(conn -> {
                Plot cur = read(conn, pl.id(), true);
                if (cur == null || !me.equals(cur.owner()) || cur.taxDebt() != pl.taxDebt() || cur.price() != pl.price()) {
                    return false;
                }
                try (PreparedStatement ps = conn.prepareStatement("UPDATE plots SET tax_debt = 0, tax_debt_since = NULL, state = 'OCUPADA', "
                        + "rent_paid_until = ? WHERE id = ?")) {
                    ps.setTimestamp(1, rent ? new Timestamp(PlotRules.renew(cur.rentUntil(), now)) : null);
                    ps.setInt(2, pl.id());
                    ps.executeUpdate();
                }
                treasury(conn, cur.city(), split.toSeller() + cur.taxDebt());
                FoundationStore.audit(conn, cur.city(), me, "PARCELA_PAGO", null, "#" + pl.id() + " " + money(total), now);
                return true;
            }).whenComplete((ok, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
                if (err != null || !ok) {
                    plugin.shop().payOffline(p, EconomyService.dollars(total), "parcela-devolucion", "#" + pl.id());
                    plugin.send(p, "found-error");
                    return;
                }
                lands().reload();
                plugin.send(p, "plot-paid", "money", money(total));
            }));
        }, "pagar parcela");
    }

    /** El dueño la pone en reventa a otro ciudadano (solo parcelas de venta). */
    private void sell(Player p, String[] args) {
        CityIndex.Box b = boxHere(p);
        if (b == null) {
            return;
        }
        long price;
        try {
            price = args.length > 2 ? EconomyService.parse(args[2]) : -1;
        } catch (RuntimeException e) {
            price = -1;
        }
        long min = EconomyService.cents(cfgD("precio-minimo", 2000));
        if (price != 0 && price < min) {
            plugin.send(p, "plot-price-min", "min", money(min));
            return;
        }
        if (!plugin.getConfig().getBoolean("ciudades.parcelas.reventa-entre-ciudadanos", true)) {
            plugin.send(p, "plot-no-resale");
            return;
        }
        long pr = price;
        UUID me = p.getUniqueId();
        db().onMain(db().transaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("UPDATE plots SET price = ? WHERE id = ? AND owner = ? AND mode = 'VENTA' "
                    + "AND state = 'OCUPADA'")) {
                ps.setLong(1, pr);
                ps.setInt(2, b.plotId());
                ps.setBytes(3, EconomyStore.bytes(me));
                return ps.executeUpdate() == 1;
            }
        }), ok -> plugin.send(p, ok ? (pr == 0 ? "plot-resale-off" : "plot-resale-on") : "plot-not-yours", "money", money(pr)), "revender parcela");
    }

    /** El gobierno pone precio a una parcela libre. */
    private void price(Player p, CityLands.CityInfo c, String[] args) {
        CityIndex.Box b = boxHere(p);
        if (b == null) {
            return;
        }
        UUID me = p.getUniqueId();
        if (c == null || c.id() != b.cityId() || !CityPerms.has(c.role(me), c.extra(me), CityPerms.Perm.CREAR_PARCELA)) {
            plugin.send(p, "city2-no-perm", "perm", "crear_parcela");
            return;
        }
        long price;
        try {
            price = args.length > 2 ? EconomyService.parse(args[2]) : -1;
        } catch (RuntimeException e) {
            price = -1;
        }
        if (price < 0) {
            plugin.send(p, "usage", "usage", "/ciudad parcela precio <precio>");
            return;
        }
        long pr = price;
        db().onMain(db().transaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("UPDATE plots SET price = ? WHERE id = ? AND owner IS NULL")) {
                ps.setLong(1, pr);
                ps.setInt(2, b.plotId());
                if (ps.executeUpdate() != 1) {
                    return false;
                }
            }
            FoundationStore.audit(conn, c.id(), me, "PARCELA_PRECIO", null, "#" + b.plotId() + " " + money(pr), System.currentTimeMillis());
            return true;
        }), ok -> plugin.send(p, ok ? "plot-price-set" : "plot-taken", "money", money(pr)), "precio de parcela");
    }

    private void abandon(Player p) {
        CityIndex.Box b = boxHere(p);
        if (b == null) {
            return;
        }
        UUID me = p.getUniqueId();
        db().onMain(db().transaction(conn -> {
            Plot cur = read(conn, b.plotId(), true);
            if (cur == null || !me.equals(cur.owner())) {
                return false;
            }
            if (cur.taxDebt() > 0) {
                return null;
            }
            free(conn, cur);
            FoundationStore.audit(conn, cur.city(), me, "PARCELA_DEJAR", null, "#" + cur.id(), System.currentTimeMillis());
            return true;
        }), ok -> {
            if (ok == null) {
                plugin.send(p, "plot-pay-first");
            } else {
                if (ok) {
                    lands().reload();
                }
                plugin.send(p, ok ? "plot-abandoned" : "plot-not-yours");
            }
        }, "dejar parcela");
    }

    private static void free(Connection conn, Plot cur) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("UPDATE plots SET owner = NULL, state = 'LIBRE', tax_debt = 0, tax_debt_since = NULL, "
                + "rent_paid_until = NULL, price = ? WHERE id = ?")) {
            ps.setLong(1, cur.mode().equals("ALQUILER") ? cur.price() : 0);
            ps.setInt(2, cur.id());
            ps.executeUpdate();
        }
        try (PreparedStatement ps = conn.prepareStatement("DELETE FROM plot_trust WHERE plot_id = ?")) {
            ps.setInt(1, cur.id());
            ps.executeUpdate();
        }
    }

    private void trust(Player p, String[] args) {
        CityIndex.Box b = boxHere(p);
        if (b == null) {
            return;
        }
        if (args.length < 4) {
            plugin.send(p, "usage", "usage", "/ciudad parcela confiar <jugador> <acceso|contenedores|construir|nada>");
            return;
        }
        UUID target = Bukkit.getOfflinePlayer(args[2]).getUniqueId();
        String level = args[3].toUpperCase(Locale.ROOT);
        if (!List.of("ACCESO", "CONTENEDORES", "CONSTRUIR", "NADA").contains(level)) {
            plugin.send(p, "usage", "usage", "/ciudad parcela confiar <jugador> <acceso|contenedores|construir|nada>");
            return;
        }
        UUID me = p.getUniqueId();
        db().onMain(db().transaction(conn -> {
            Plot cur = read(conn, b.plotId(), true);
            if (cur == null || !me.equals(cur.owner())) {
                return false;
            }
            if (level.equals("NADA")) {
                try (PreparedStatement ps = conn.prepareStatement("DELETE FROM plot_trust WHERE plot_id = ? AND uuid = ?")) {
                    ps.setInt(1, cur.id());
                    ps.setBytes(2, EconomyStore.bytes(target));
                    ps.executeUpdate();
                }
            } else {
                try (PreparedStatement ps = conn.prepareStatement("INSERT INTO plot_trust (plot_id, uuid, level) VALUES (?, ?, ?) "
                        + "ON DUPLICATE KEY UPDATE level = VALUES(level)")) {
                    ps.setInt(1, cur.id());
                    ps.setBytes(2, EconomyStore.bytes(target));
                    ps.setString(3, level);
                    ps.executeUpdate();
                }
            }
            return true;
        }), ok -> {
            if (ok) {
                lands().reload();
            }
            plugin.send(p, ok ? "plot-trusted" : "plot-not-yours", "player", args[2], "level", level.toLowerCase(Locale.ROOT));
        }, "confiar parcela");
    }

    private void delete(Player p, CityLands.CityInfo c) {
        CityIndex.Box b = boxHere(p);
        if (b == null) {
            return;
        }
        UUID me = p.getUniqueId();
        if (c == null || c.id() != b.cityId() || !CityPerms.has(c.role(me), c.extra(me), CityPerms.Perm.CREAR_PARCELA)) {
            plugin.send(p, "city2-no-perm", "perm", "crear_parcela");
            return;
        }
        db().onMain(db().transaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("DELETE FROM plots WHERE id = ? AND owner IS NULL")) {
                ps.setInt(1, b.plotId());
                if (ps.executeUpdate() != 1) {
                    return false;
                }
            }
            FoundationStore.audit(conn, c.id(), me, "PARCELA_QUITAR", null, "#" + b.plotId(), System.currentTimeMillis());
            return true;
        }), ok -> {
            if (ok) {
                lands().reload();
            }
            plugin.send(p, ok ? "plot-deleted" : "plot-taken");
        }, "quitar parcela");
    }

    private void list(Player p, CityLands.CityInfo c) {
        if (c == null) {
            plugin.send(p, "city2-not-member");
            return;
        }
        db().onMain(db().query(conn -> {
            List<String[]> out = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement("SELECT id, kind, mode, price, owner, state, min_x, min_z FROM plots WHERE city_id = ? ORDER BY id")) {
                ps.setInt(1, c.id());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        byte[] o = rs.getBytes(5);
                        out.add(new String[]{String.valueOf(rs.getInt(1)), rs.getString(2).toLowerCase(Locale.ROOT), rs.getString(3).toLowerCase(Locale.ROOT),
                                money(rs.getLong(4)), o == null ? "-" : String.valueOf(Bukkit.getOfflinePlayer(EconomyStore.uuid(o)).getName()),
                                rs.getString(6).toLowerCase(Locale.ROOT), rs.getInt(7) + " " + rs.getInt(8)});
                    }
                }
            }
            return out;
        }), rows -> {
            plugin.send(p, "plot-list-header", "city", c.name(), "count", String.valueOf(rows.size()));
            for (String[] r : rows) {
                plugin.send(p, "plot-list-line", "id", r[0], "kind", r[1], "mode", r[2], "money", r[3], "owner", r[4], "state", r[5], "at", r[6]);
            }
        }, "lista de parcelas");
    }

    // ------------------------------------------------------------------ cobro diario y morosidad

    private record Eviction(int plot, int city, UUID owner, String world, int[] box) {}

    private void daily() {
        AsyncDb db = db();
        if (db == null) {
            return;
        }
        long day = LocalDate.now().toEpochDay();
        int grace = Math.max(0, plugin.getConfig().getInt("ciudades.parcelas.gracia-dias", 7));
        int evict = Math.max(0, plugin.getConfig().getInt("ciudades.parcelas.desalojo-dias", 14));
        Map<String, Double> mult = new HashMap<>();
        for (String k : KINDS) {
            mult.put(k, plugin.getConfig().getDouble("ciudades.parcelas.tipos." + k.toLowerCase(Locale.ROOT) + ".multiplicador-cuota",
                    k.equals("COMERCIAL") ? 1.5 : k.equals("AGRICOLA") ? 0.8 : k.equals("EMBAJADA") ? 0 : 1.0));
        }
        db.onMain(db.transaction(conn -> {
            List<Eviction> out = new ArrayList<>();
            if (!Jobs.claim(conn, "parcelas-diario", day)) {
                return out;
            }
            long now = System.currentTimeMillis();
            Timestamp ts = new Timestamp(now);
            // impuestos del día
            for (Map.Entry<String, Double> m : mult.entrySet()) {
                try (PreparedStatement ps = conn.prepareStatement("UPDATE plots p JOIN cities c ON c.id = p.city_id "
                        + "SET p.tax_debt = p.tax_debt + ROUND(c.daily_tax * ?), p.tax_debt_since = COALESCE(p.tax_debt_since, ?) "
                        + "WHERE p.owner IS NOT NULL AND p.kind = ? AND c.daily_tax > 0 AND ? > 0 AND c.state <> 'DISUELTA'")) {
                    ps.setDouble(1, m.getValue());
                    ps.setTimestamp(2, ts);
                    ps.setString(3, m.getKey());
                    ps.setDouble(4, m.getValue());
                    ps.executeUpdate();
                }
            }
            // morosidad
            List<Object[]> rows = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement("SELECT p.id, p.city_id, p.owner, p.rent_paid_until, p.tax_debt, p.tax_debt_since, p.state, "
                    + "c.world, p.min_x, p.min_y, p.min_z, p.max_x, p.max_y, p.max_z, p.kind, p.mode, p.price FROM plots p JOIN cities c ON c.id = p.city_id "
                    + "WHERE p.owner IS NOT NULL FOR UPDATE")) {
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        Timestamp r = rs.getTimestamp(4);
                        Timestamp t = rs.getTimestamp(6);
                        rows.add(new Object[]{rs.getInt(1), rs.getInt(2), EconomyStore.uuid(rs.getBytes(3)), r == null ? 0L : r.getTime(),
                                rs.getLong(5), t == null ? 0L : t.getTime(), rs.getString(7), rs.getString(8),
                                new int[]{rs.getInt(9), rs.getInt(10), rs.getInt(11), rs.getInt(12), rs.getInt(13), rs.getInt(14)},
                                rs.getString(15), rs.getString(16), rs.getLong(17)});
                    }
                }
            }
            for (Object[] r : rows) {
                long since = PlotRules.overdueSince((long) r[3], now, (long) r[4], (long) r[5]);
                PlotRules.State st = PlotRules.state(since, now, grace, evict);
                int id = (int) r[0];
                int city = (int) r[1];
                if (st == PlotRules.State.DESALOJO) {
                    free(conn, new Plot(id, city, (String) r[9], (String) r[10], (long) r[11], (UUID) r[2], 0, 0, "OCUPADA"));
                    FoundationStore.audit(conn, city, new UUID(0, 0), "PARCELA_DESALOJO", (UUID) r[2], "#" + id, now);
                    out.add(new Eviction(id, city, (UUID) r[2], (String) r[7], (int[]) r[8]));
                } else if (!st.name().equals(r[6])) {
                    try (PreparedStatement ps = conn.prepareStatement("UPDATE plots SET state = ? WHERE id = ?")) {
                        ps.setString(1, st.name());
                        ps.setInt(2, id);
                        ps.executeUpdate();
                    }
                }
            }
            return out;
        }), evictions -> {
            lands().reload();
            for (Eviction e : evictions) {
                emptyToMailbox(e);
                Player o = Bukkit.getPlayer(e.owner());
                if (o != null) {
                    plugin.send(o, "plot-evicted", "id", String.valueOf(e.plot()));
                }
            }
        }, "cobro diario de parcelas");
    }

    /** Lo que haya en los cofres de una parcela desalojada va al buzón del dueño (carga los chunks sin bloquear). */
    private void emptyToMailbox(Eviction e) {
        World w = Bukkit.getWorld(e.world());
        if (w == null || plugin.mailbox() == null || !plugin.mailbox().available()
                || !plugin.getConfig().getBoolean("ciudades.parcelas.contenido-a-buzon", true)) {
            return;
        }
        int[] b = e.box();
        for (int cx = b[0] >> 4; cx <= b[3] >> 4; cx++) {
            for (int cz = b[2] >> 4; cz <= b[5] >> 4; cz++) {
                w.getChunkAtAsync(cx, cz).thenAccept((Chunk ch) -> {
                    for (BlockState st : ch.getTileEntities(false)) {   // sin copia: se vacía el cofre de verdad
                        int x = st.getX();
                        int y = st.getY();
                        int z = st.getZ();
                        if (x < b[0] || x > b[3] || y < b[1] || y > b[4] || z < b[2] || z > b[5] || !(st instanceof Container ct)) {
                            continue;
                        }
                        // un cofre doble: solo su mitad (la otra mitad es otra entidad y se recorre aparte)
                        org.bukkit.inventory.Inventory inv = st instanceof org.bukkit.block.Chest chest ? chest.getBlockInventory() : ct.getInventory();
                        for (ItemStack it : inv.getContents()) {
                            if (it != null && !it.getType().isAir()) {
                                plugin.mailbox().send(e.owner(), it.clone(), "Desalojo de parcela #" + e.plot());
                            }
                        }
                        inv.clear();
                    }
                });
            }
        }
        plugin.getLogger().info("Parcela #" + e.plot() + " desalojada; sus cofres van al buzón del dueño.");
    }
}
