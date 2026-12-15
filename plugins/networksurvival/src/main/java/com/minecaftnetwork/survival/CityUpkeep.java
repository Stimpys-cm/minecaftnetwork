package com.minecaftnetwork.survival;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * T3.5: niveles, mantenimiento semanal escalonado ({@link UpkeepRules}), edificios municipales y beneficios de nivel.
 * Comandos: {@code /ciudad ir}, {@code donar <dinero>}, {@code mejorar}, {@code edificio [construir <id>]}.
 *
 * <p>La tesorería solo recibe (donaciones, ventas y alquileres de parcelas, impuestos) y paga gastos municipales
 * (mantenimiento, mejoras, edificios): nunca se retira a un jugador. Lo que paga se destruye (sumidero).
 */
final class CityUpkeep implements Listener {

    private final NetworkSurvival plugin;
    private BukkitTask weekly;
    private BukkitTask perks;

    CityUpkeep(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    private AsyncDb db() {
        return plugin.dataLayer() == null ? null : plugin.dataLayer().db();
    }

    private CityLands lands() {
        return plugin.cityLands();
    }

    private String money(long cents) {
        return plugin.shop().money(EconomyService.dollars(cents));
    }

    private ConfigurationSection level(int n) {
        return plugin.getConfig().getConfigurationSection("ciudades.niveles." + n);
    }

    private int maxLevel() {
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("ciudades.niveles");
        int max = 1;
        if (s != null) {
            for (String k : s.getKeys(false)) {
                try {
                    max = Math.max(max, Integer.parseInt(k));
                } catch (NumberFormatException ignored) {
                    // clave rara: se ignora
                }
            }
        }
        return max;
    }

    void start() {
        stop();
        weekly = Bukkit.getScheduler().runTaskTimer(plugin, this::weekly, 20L * 100, 20L * 600);
        perks = Bukkit.getScheduler().runTaskTimer(plugin, this::speed, 100L, 100L);
    }

    void stop() {
        if (weekly != null) {
            weekly.cancel();
            weekly = null;
        }
        if (perks != null) {
            perks.cancel();
            perks = null;
        }
    }

    private static UpkeepRules.State state(CityLands.CityInfo c) {
        try {
            return UpkeepRules.State.valueOf(c.state());
        } catch (IllegalArgumentException e) {
            return UpkeepRules.State.ACTIVA;
        }
    }

    /** ¿Esta ciudad tiene este beneficio ahora? (nivel suficiente y sin 2 semanas de impago) */
    boolean perk(CityLands.CityInfo c, String perk) {
        if (c == null || c.dissolved() || !UpkeepRules.perksOn(state(c))) {
            return false;
        }
        for (int n = 1; n <= c.level(); n++) {
            ConfigurationSection l = level(n);
            if (l != null && l.getStringList("beneficios").contains(perk)) {
                return true;
            }
        }
        return false;
    }

    /** Ciudad del jugador si está dentro de ella (o null). */
    private CityLands.CityInfo homeHere(Player p) {
        CityLands.CityInfo c = lands().cityOf(p.getUniqueId());
        CityLands.CityInfo at = c == null ? null : lands().cityAt(p.getLocation());
        return at != null && at.id() == c.id() ? c : null;
    }

    // ------------------------------------------------------------------ comandos

    void teleport(Player p, CityLands.CityInfo c) {
        if (c == null) {
            plugin.send(p, "city2-not-member");
            return;
        }
        if (!CityPerms.has(c.role(p.getUniqueId()), c.extra(p.getUniqueId()), CityPerms.Perm.CIUDAD_IR)) {
            plugin.send(p, "city2-no-perm", "perm", "ciudad_ir");
            return;
        }
        if (!UpkeepRules.good(state(c))) {
            plugin.send(p, "city3-in-debt");
            return;
        }
        World w = Bukkit.getWorld(c.world());
        if (w == null) {
            return;
        }
        Location to = new Location(w, c.coreX() + 0.5, c.coreY() + 1, c.coreZ() + 1.5);
        plugin.startTrip(p, to, "city-arrived", "ciudad");
    }

    void donate(Player p, CityLands.CityInfo c, String[] args) {
        if (c == null) {
            plugin.send(p, "city2-not-member");
            return;
        }
        if (!CityPerms.has(c.role(p.getUniqueId()), c.extra(p.getUniqueId()), CityPerms.Perm.DONAR)) {
            plugin.send(p, "city2-no-perm", "perm", "donar");
            return;
        }
        long cents;
        try {
            cents = args.length > 1 ? EconomyService.parse(args[1]) : -1;
        } catch (RuntimeException e) {
            cents = -1;
        }
        if (cents <= 0) {
            plugin.send(p, "usage", "usage", "/ciudad donar <dinero>");
            return;
        }
        if (!plugin.shop().withdraw(p, EconomyService.dollars(cents), "ciudad-donacion", c.name())) {
            plugin.send(p, "shop-no-money", "price", money(cents), "balance", plugin.shop().money(plugin.shop().balance(p)));
            return;
        }
        long amount = cents;
        UUID me = p.getUniqueId();
        db().transaction(conn -> {
            CityPlots.treasury(conn, c.id(), amount);
            FoundationStore.audit(conn, c.id(), me, "DONAR", null, money(amount), System.currentTimeMillis());
            return true;
        }).whenComplete((ok, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (err != null) {
                plugin.shop().payOffline(p, EconomyService.dollars(amount), "ciudad-donacion-devolucion", c.name());
                plugin.send(p, "found-error");
                return;
            }
            lands().reload();
            for (UUID id : c.members().keySet()) {
                Player o = Bukkit.getPlayer(id);
                if (o != null) {
                    plugin.send(o, "city3-donated", "player", p.getName(), "money", money(amount));
                }
            }
        }));
    }

    void upgrade(Player p, CityLands.CityInfo c) {
        if (c == null) {
            plugin.send(p, "city2-not-member");
            return;
        }
        if (!CityPerms.has(c.role(p.getUniqueId()), c.extra(p.getUniqueId()), CityPerms.Perm.GESTIONAR)) {
            plugin.send(p, "city2-no-perm", "perm", "gestionar");
            return;
        }
        int next = c.level() + 1;
        ConfigurationSection l = level(next);
        long cost = l == null ? 0 : EconomyService.cents(l.getDouble("costo", 0));
        int stars = l == null ? 0 : l.getInt("estrellas", 0);
        int minCitizens = l == null ? 0 : l.getInt("ciudadanos-minimos", 0);
        EssenceWallet w = plugin.essences();
        int have = w == null || !w.loaded(p) ? 0 : w.get(p, "estrella");
        UpkeepRules.Upgrade check = UpkeepRules.upgrade(c.level(), maxLevel(), state(c), c.treasury(), cost, have, stars,
                c.members().size(), minCitizens);
        if (check == UpkeepRules.Upgrade.OK) {
            int r = lands().radius(next);
            boolean close = false;
            for (CityIndex.Area a : lands().index().cities()) {
                if (a.cityId() != c.id() && a.overlaps(new CityIndex.Area(c.id(), c.world(), c.coreX(), c.coreZ(), r),
                        plugin.getConfig().getInt("ciudades.fundacion.distancia-ciudad", 350))) {
                    close = true;
                }
            }
            if (close) {
                plugin.send(p, "city3-upgrade-no-room");
                return;
            }
        }
        if (check != UpkeepRules.Upgrade.OK) {
            plugin.send(p, "city3-upgrade-" + check.name().toLowerCase(Locale.ROOT), "level", String.valueOf(next),
                    "money", money(cost), "stars", String.valueOf(stars), "citizens", String.valueOf(minCitizens));
            return;
        }
        if (stars > 0 && !w.take(p, "estrella", stars, "CIUDAD_MEJORA")) {
            plugin.send(p, "city3-upgrade-stars", "stars", String.valueOf(stars));
            return;
        }
        UUID me = p.getUniqueId();
        db().transaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("UPDATE cities SET level = ?, treasury = treasury - ? WHERE id = ? AND level = ? "
                    + "AND treasury >= ? AND state = 'ACTIVA'")) {
                ps.setInt(1, next);
                ps.setLong(2, cost);
                ps.setInt(3, c.id());
                ps.setInt(4, next - 1);
                ps.setLong(5, cost);
                if (ps.executeUpdate() != 1) {
                    return false;
                }
            }
            FoundationStore.audit(conn, c.id(), me, "MEJORAR", null, "nivel " + next + " · " + money(cost) + " y " + stars + " estrellas",
                    System.currentTimeMillis());
            return true;
        }).whenComplete((ok, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (err != null || !ok) {
                if (stars > 0 && w != null) {
                    w.add(p, "estrella", stars, "CIUDAD_MEJORA_DEVOLUCION");
                }
                plugin.send(p, "found-error");
                return;
            }
            lands().reload();
            String name = l.getString("nombre", String.valueOf(next));
            for (Player o : Bukkit.getOnlinePlayers()) {
                plugin.send(o, "city3-upgraded", "city", c.name(), "level", String.valueOf(next), "name", name);
            }
        }));
    }

    void buildings(Player p, CityLands.CityInfo c, String[] args) {
        if (c == null) {
            plugin.send(p, "city2-not-member");
            return;
        }
        ConfigurationSection all = plugin.getConfig().getConfigurationSection("ciudades.edificios");
        if (all == null) {
            return;
        }
        if (args.length < 3 || !args[1].equalsIgnoreCase("construir")) {
            plugin.send(p, "city3-buildings-header", "city", c.name());
            for (String id : all.getKeys(false)) {
                ConfigurationSection b = all.getConfigurationSection(id);
                String state = c.has(id.toUpperCase(Locale.ROOT)) ? "<green>construido" : c.level() >= b.getInt("nivel-ciudad", 1)
                        ? "<yellow>disponible" : "<gray>nivel " + b.getInt("nivel-ciudad", 1);
                plugin.send(p, "city3-building-line", "id", id, "money", money(EconomyService.cents(b.getDouble("costo", 0))),
                        "effect", b.getString("efecto", ""));
                p.sendMessage(Botanic.MM.deserialize("   " + state));
            }
            return;
        }
        String id = args[2].toLowerCase(Locale.ROOT);
        ConfigurationSection b = all.getConfigurationSection(id);
        UUID me = p.getUniqueId();
        if (b == null) {
            plugin.send(p, "city3-building-unknown");
            return;
        }
        if (!CityPerms.has(c.role(me), c.extra(me), CityPerms.Perm.GESTIONAR)) {
            plugin.send(p, "city2-no-perm", "perm", "gestionar");
            return;
        }
        String key = id.toUpperCase(Locale.ROOT);
        long cost = EconomyService.cents(b.getDouble("costo", 0));
        if (c.has(key)) {
            plugin.send(p, "city3-building-has");
            return;
        }
        if (c.level() < b.getInt("nivel-ciudad", 1) || !UpkeepRules.good(state(c))) {
            plugin.send(p, "city3-building-level", "level", String.valueOf(b.getInt("nivel-ciudad", 1)));
            return;
        }
        db().onMain(db().transaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("UPDATE cities SET treasury = treasury - ? WHERE id = ? AND treasury >= ?")) {
                ps.setLong(1, cost);
                ps.setInt(2, c.id());
                ps.setLong(3, cost);
                if (ps.executeUpdate() != 1) {
                    return false;
                }
            }
            try (PreparedStatement ps = conn.prepareStatement("INSERT INTO city_buildings (city_id, building, built_at) VALUES (?, ?, ?)")) {
                ps.setInt(1, c.id());
                ps.setString(2, key);
                ps.setTimestamp(3, new Timestamp(System.currentTimeMillis()));
                ps.executeUpdate();
            }
            FoundationStore.audit(conn, c.id(), me, "EDIFICIO", null, key + " · " + money(cost), System.currentTimeMillis());
            return true;
        }), ok -> {
            if (!ok) {
                plugin.send(p, "city3-upgrade-money", "money", money(cost));
                return;
            }
            lands().reload();
            plugin.send(p, "city3-built", "building", id);
        }, "edificio");
    }

    // ------------------------------------------------------------------ mantenimiento semanal

    private void weekly() {
        AsyncDb db = db();
        if (db == null) {
            return;
        }
        ConfigurationSection m = plugin.getConfig().getConfigurationSection("ciudades.mantenimiento");
        DayOfWeek day = DayOfWeek.SUNDAY;
        LocalTime at = LocalTime.of(20, 0);
        try {
            day = DayOfWeek.valueOf(m == null ? "SUNDAY" : m.getString("dia", "SUNDAY").toUpperCase(Locale.ROOT));
            at = LocalTime.parse(m == null ? "20:00" : m.getString("hora", "20:00"));
        } catch (RuntimeException e) {
            plugin.getLogger().warning("ciudades.mantenimiento: día u hora no válidos; se usa domingo 20:00.");
        }
        long period = UpkeepRules.period(LocalDateTime.now(), day, at);
        long perPlot = EconomyService.cents(m == null ? 300 : m.getDouble("por-parcela-ocupada", 300));
        long perCitizen = EconomyService.cents(m == null ? 100 : m.getDouble("por-ciudadano", 100));
        long[] levelCost = new long[maxLevel() + 1];
        for (int n = 1; n < levelCost.length; n++) {
            ConfigurationSection l = level(n);
            levelCost[n] = EconomyService.cents(l == null ? 0 : l.getDouble("mantenimiento", 0));
        }
        record Result(int city, String name, UpkeepRules.Step step, long charge, List<UUID> members, long tribute) {}
        ConfigurationSection nat = plugin.getConfig().getConfigurationSection("naciones.nuevas");
        double destroyed = nat == null ? 0.5 : nat.getDouble("tributo-destruido", 0.5);
        int minCities = nat == null ? 2 : nat.getInt("ciudades-minimas", 2);
        List<Double> range = nat == null ? List.of() : nat.getDoubleList("tributo-rango");
        double minRate = range.size() == 2 ? range.get(0) : 0.05;
        double maxRate = range.size() == 2 ? range.get(1) : 0.20;
        db.onMain(db.transaction(conn -> {
            List<Result> out = new ArrayList<>();
            if (!Jobs.claim(conn, "ciudades-semanal", period)) {
                return out;
            }
            long now = System.currentTimeMillis();
            List<Object[]> rows = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement("SELECT c.id, c.name, c.level, c.treasury, c.debt_weeks, "
                    + "(SELECT COUNT(*) FROM plots p WHERE p.city_id = c.id AND p.owner IS NOT NULL), "
                    + "(SELECT COUNT(*) FROM city_members m WHERE m.city_id = c.id) FROM cities c WHERE c.state <> 'DISUELTA' FOR UPDATE")) {
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        rows.add(new Object[]{rs.getInt(1), rs.getString(2), rs.getInt(3), rs.getLong(4), rs.getInt(5), rs.getInt(6), rs.getInt(7)});
                    }
                }
            }
            for (Object[] r : rows) {
                int id = (int) r[0];
                int lvl = Math.max(1, Math.min(levelCost.length - 1, (int) r[2]));
                long charge = UpkeepRules.charge(levelCost[lvl], (int) r[5], perPlot, (int) r[6], perCitizen);
                UpkeepRules.Step st = UpkeepRules.week((long) r[3], charge, (int) r[4]);
                List<UUID> members = new ArrayList<>();
                try (PreparedStatement ps = conn.prepareStatement("SELECT uuid FROM city_members WHERE city_id = ?")) {
                    ps.setInt(1, id);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            members.add(EconomyStore.uuid(rs.getBytes(1)));
                        }
                    }
                }
                try (PreparedStatement ps = conn.prepareStatement("UPDATE cities SET treasury = treasury - ?, debt_weeks = ?, state = ? WHERE id = ?")) {
                    ps.setLong(1, st.paid() ? charge : 0);
                    ps.setInt(2, st.debtWeeks());
                    ps.setString(3, st.state().name());
                    ps.setInt(4, id);
                    ps.executeUpdate();
                }
                FoundationStore.audit(conn, id, new UUID(0, 0), st.paid() ? "MANTENIMIENTO" : "IMPAGO", null,
                        money(charge) + (st.paid() ? "" : " · " + st.state().name().toLowerCase(Locale.ROOT)), now);
                if (st.state() == UpkeepRules.State.DISUELTA) {
                    // las parcelas pagadas siguen siendo de sus dueños (protegidas); los miembros quedan libres
                    try (PreparedStatement ps = conn.prepareStatement("DELETE FROM city_members WHERE city_id = ?")) {
                        ps.setInt(1, id);
                        ps.executeUpdate();
                    }
                }
                long tribute = st.paid() ? NationStore.tribute(conn, id, charge, destroyed, minCities, minRate, maxRate, now) : 0;   // T5.4
                out.add(new Result(id, (String) r[1], st, charge, members, tribute));
            }
            return out;
        }), results -> {
            if (results.isEmpty()) {
                return;
            }
            lands().reload();
            plugin.cityFoundation().reloadCores();
            for (Result r : results) {
                plugin.getLogger().info("Ciudad " + r.name() + ": mantenimiento " + money(r.charge()) + " → " + r.step().state()
                        + (r.tribute() > 0 ? " · tributo " + money(r.tribute()) : ""));
                for (UUID id : r.members()) {
                    Player o = Bukkit.getPlayer(id);
                    if (o != null) {
                        plugin.send(o, r.step().paid() ? "city3-upkeep-paid" : "city3-upkeep-" + r.step().state().name().toLowerCase(Locale.ROOT),
                                "money", money(r.charge()), "city", r.name());
                    }
                }
            }
            if (plugin.nations() != null) {
                plugin.nations().reload();
            }
            if (plugin.cityPrestige() != null) {   // T3.6: cierra la semana de prestigio
                plugin.cityPrestige().weekly(results.stream().filter(x -> x.step().paid()).map(Result::city).toList());
            }
        }, "mantenimiento semanal de ciudades");
    }

    // ------------------------------------------------------------------ beneficios de nivel y avisos

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            CityLands.CityInfo c = p.isOnline() ? lands().cityOf(p.getUniqueId()) : null;
            if (c != null && !UpkeepRules.good(state(c))) {
                plugin.joinDigest().add(p, plugin.text("city3-upkeep-" + c.state().toLowerCase(Locale.ROOT), "money", "-", "city", c.name()));
            }
        }, 100L);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFall(EntityDamageEvent e) {
        if (e.getCause() == EntityDamageEvent.DamageCause.FALL && e.getEntity() instanceof Player p && perk(homeHere(p), "SIN_DANO_CAIDA")) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onAnvil(com.destroystokyo.paper.event.block.AnvilDamagedEvent e) {
        Location l = e.getInventory().getLocation();
        if (l == null) {
            return;
        }
        CityLands.CityInfo c = lands().cityAt(l);
        if (perk(c, "YUNQUE_IRROMPIBLE")) {
            e.setCancelled(true);
        }
    }

    private void speed() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (perk(homeHere(p), "VELOCIDAD_I")) {
                p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 140, 0, true, false, true));
            }
        }
    }

    /** T3.5: descuento del Taller en /reparar para sus ciudadanos (0.15 = 15 %). */
    double repairFactor(Player p) {
        CityLands.CityInfo c = lands().cityOf(p.getUniqueId());
        if (c == null || !c.has("TALLER") || !UpkeepRules.perksOn(state(c))) {
            return 1.0;
        }
        return 1.0 - Math.max(0, Math.min(1, plugin.getConfig().getDouble("ciudades.edificios.taller.descuento-reparacion", 0.15)));
    }
}
