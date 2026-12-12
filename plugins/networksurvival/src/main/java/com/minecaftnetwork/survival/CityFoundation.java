package com.minecaftnetwork.survival;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * T3.2: Piedra de Fundación. Fundar una ciudad nueva es solo así (reemplaza a "/ciudad crear" sobre terrenos de
 * GriefPrevention; las ciudades viejas siguen hasta pasarlas al sistema nuevo).
 *
 * <ol>
 *   <li>Contrato de Fundación: los miembros del clan aportan dinero, estrellas y esencias ({@code /ciudad fundar aportar}).
 *       Si en {@code plazo-dias} no se compra, se devuelve todo.</li>
 *   <li>El líder del clan compra la piedra ({@code /ciudad fundar comprar <nombre>}): el contrato se consume (sumidero) y
 *       recibe una lodestone con un token único en el PDC.</li>
 *   <li>Agachado + clic derecho con la piedra: vista previa con partículas del territorio y de la zona reservada.</li>
 *   <li>Al colocarla se revisa todo (token sin usar, clan, lugar) y, si vale, se funda. Una lodestone renombrada no vale:
 *       solo cuenta el token.</li>
 * </ol>
 *
 * <p>La piedra colocada no se rompe ni se mueve (pistones, explosiones, withers) y cada {@code integridad-minutos} se
 * comprueba que siga ahí (si falta, se repone y queda en la auditoría).
 */
final class CityFoundation implements Listener {

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{3,20}");

    private final NetworkSurvival plugin;
    private final NamespacedKey tokenKey;
    private final NamespacedKey nameKey;
    private volatile Map<String, Integer> cores = Map.of();   // "mundo:x:y:z" → ciudad
    private final Set<UUID> placing = new HashSet<>();
    private final Map<UUID, BukkitTask> previews = new HashMap<>();
    private BukkitTask integrity;
    private BukkitTask sweeper;

    CityFoundation(NetworkSurvival plugin) {
        this.plugin = plugin;
        this.tokenKey = new NamespacedKey(plugin, "foundation_token");
        this.nameKey = new NamespacedKey(plugin, "foundation_city");
    }

    private AsyncDb db() {
        return plugin.dataLayer() == null ? null : plugin.dataLayer().db();
    }

    private ConfigurationSection cfg() {
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("ciudades.fundacion");
        return c == null ? plugin.getConfig().createSection("ciudades.fundacion") : c;
    }

    FoundationStore.Cost cost() {
        ConfigurationSection c = cfg();
        return new FoundationStore.Cost(EconomyService.cents(c.getDouble("costo", 100_000)), c.getInt("estrellas", 3),
                c.getInt("esencia-piedra", 16), c.getInt("esencia-bosque", 16));
    }

    private Material material() {
        Material m = Material.matchMaterial(cfg().getString("material", "LODESTONE"));
        return m == null ? Material.LODESTONE : m;
    }

    String mainWorld() {
        String w = cfg().getString("mundo", "");
        return w == null || w.isBlank() ? Bukkit.getWorlds().get(0).getName() : w;
    }

    void start() {
        stop();
        reloadCores();
        long every = Math.max(1, cfg().getInt("integridad-minutos", 5)) * 60L * 20L;
        integrity = Bukkit.getScheduler().runTaskTimer(plugin, this::checkIntegrity, every, every);
        sweeper = Bukkit.getScheduler().runTaskTimer(plugin, this::sweepExpired, 20L * 60, 20L * 60 * 10);
    }

    void stop() {
        if (integrity != null) {
            integrity.cancel();
            integrity = null;
        }
        if (sweeper != null) {
            sweeper.cancel();
            sweeper = null;
        }
        previews.values().forEach(BukkitTask::cancel);
        previews.clear();
    }

    /** Lee dónde está la piedra de cada ciudad (al encender y tras fundar). */
    void reloadCores() {
        AsyncDb db = db();
        if (db == null) {
            return;
        }
        db.onMain(db.query(c -> {
            Map<String, Integer> m = new HashMap<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT id, world, core_x, core_y, core_z FROM cities WHERE state <> 'DISUELTA'");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    m.put(key(rs.getString(2), rs.getInt(3), rs.getInt(4), rs.getInt(5)), rs.getInt(1));
                }
            }
            return m;
        }), m -> cores = Map.copyOf(m), "piedras de fundación");
    }

    private static String key(String world, int x, int y, int z) {
        return world + ":" + x + ":" + y + ":" + z;
    }

    private boolean isCore(Block b) {
        return cores.containsKey(key(b.getWorld().getName(), b.getX(), b.getY(), b.getZ()));
    }

    // ------------------------------------------------------------------ la piedra como objeto

    ItemStack stone(UUID token, String city) {
        ItemStack it = new ItemStack(material());
        ItemMeta m = it.getItemMeta();
        m.displayName(Botanic.MM.deserialize("<!i><gold><bold>Piedra de Fundación</bold></gold> <gray>· <white>" + city));
        m.lore(List.of(
                Botanic.MM.deserialize("<!i><gray>Colócala para fundar <white>" + city + "</white>."),
                Botanic.MM.deserialize("<!i><gray>Agáchate y haz clic derecho para ver el borde."),
                Botanic.MM.deserialize("<!i><dark_gray>Solo vale una vez. Una lodestone renombrada no sirve.")));
        m.getPersistentDataContainer().set(tokenKey, PersistentDataType.STRING, token.toString());
        m.getPersistentDataContainer().set(nameKey, PersistentDataType.STRING, city);
        m.setEnchantmentGlintOverride(true);
        it.setItemMeta(m);
        return it;
    }

    private String tokenOf(ItemStack it) {
        if (it == null || !it.hasItemMeta()) {
            return null;
        }
        return it.getItemMeta().getPersistentDataContainer().get(tokenKey, PersistentDataType.STRING);
    }

    private String cityNameOf(ItemStack it) {
        return it.getItemMeta().getPersistentDataContainer().getOrDefault(nameKey, PersistentDataType.STRING, "");
    }

    // ------------------------------------------------------------------ /ciudad fundar ...

    void command(Player p, String[] args) {
        AsyncDb db = db();
        if (db == null) {
            plugin.send(p, "city-closed");
            return;
        }
        Clans.Clan clan = plugin.clans() == null ? null : plugin.clans().clanOf(p.getUniqueId());
        String sub = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        if (clan == null) {
            plugin.send(p, "found-need-clan");
            return;
        }
        if (plugin.cities() != null && plugin.cities().cityOf(p.getUniqueId()) != null) {
            plugin.send(p, "found-old-city");
            return;
        }
        switch (sub) {
            case "aportar" -> contribute(p, clan, args);
            case "comprar" -> buy(p, clan, args.length > 2 ? args[2] : "");
            case "cancelar" -> cancel(p, clan);
            case "recuperar" -> recover(p, clan, args.length > 2 ? args[2] : "");
            default -> status(p, clan);
        }
    }

    private void status(Player p, Clans.Clan clan) {
        AsyncDb db = db();
        FoundationStore.Cost cost = cost();
        db.onMain(db.query(c -> FoundationStore.sum(FoundationStore.rows(c, clan.id, false))), t -> {
            long days = cfg().getInt("plazo-dias", 7);
            String left = t.people() == 0 ? "-" : String.valueOf(Math.max(0,
                    (t.openedAt() + days * 86_400_000L - System.currentTimeMillis()) / 3_600_000L)) + " h";
            plugin.send(p, "found-status", "clan", clan.name,
                    "money", money(t.money()), "money_need", money(cost.money()),
                    "stars", String.valueOf(t.stars()), "stars_need", String.valueOf(cost.stars()),
                    "piedra", String.valueOf(t.piedra()), "piedra_need", String.valueOf(cost.piedra()),
                    "bosque", String.valueOf(t.bosque()), "bosque_need", String.valueOf(cost.bosque()),
                    "people", String.valueOf(t.people()), "left", left,
                    "members", String.valueOf(cfg().getInt("miembros-minimos", 3)));
        }, "contrato de fundación");
    }

    private String money(long cents) {
        return plugin.shop().money(EconomyService.dollars(cents));
    }

    private void contribute(Player p, Clans.Clan clan, String[] args) {
        if (args.length < 4) {
            plugin.send(p, "usage", "usage", "/ciudad fundar aportar <dinero|estrellas|piedra|bosque> <cantidad>");
            return;
        }
        String what = args[2].toLowerCase(Locale.ROOT);
        long amount;
        try {
            amount = what.equals("dinero") ? EconomyService.parse(args[3]) : Integer.parseInt(args[3]);
        } catch (RuntimeException e) {
            amount = -1;
        }
        if (amount <= 0) {
            plugin.send(p, "found-bad-amount");
            return;
        }
        long money = 0;
        int stars = 0;
        int piedra = 0;
        int bosque = 0;
        switch (what) {
            case "dinero" -> {
                if (!plugin.shop().withdraw(p, EconomyService.dollars(amount), "fundacion-aporte", clan.name)) {
                    plugin.send(p, "shop-no-money", "price", money(amount), "balance", plugin.shop().money(plugin.shop().balance(p)));
                    return;
                }
                money = amount;
            }
            case "estrellas", "piedra", "bosque" -> {
                String essence = what.equals("estrellas") ? "estrella" : what;
                EssenceWallet w = plugin.essences();
                if (w == null || !w.available() || !w.take(p, essence, (int) amount, "FUNDACION")) {
                    plugin.send(p, "found-no-essence", "amount", String.valueOf(amount), "essence", what);
                    return;
                }
                if (what.equals("estrellas")) {
                    stars = (int) amount;
                } else if (what.equals("piedra")) {
                    piedra = (int) amount;
                } else {
                    bosque = (int) amount;
                }
            }
            default -> {
                plugin.send(p, "usage", "usage", "/ciudad fundar aportar <dinero|estrellas|piedra|bosque> <cantidad>");
                return;
            }
        }
        long m = money;
        int s = stars;
        int pi = piedra;
        int b = bosque;
        long now = System.currentTimeMillis();
        db().query(c -> {
            FoundationStore.contribute(c, clan.id, p.getUniqueId(), m, s, pi, b, now);
            return true;
        }).whenComplete((ok, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (err != null) {
                plugin.getLogger().warning("Contrato de fundación: no se guardó un aporte de " + p.getName() + ": " + err);
                refund(p.getUniqueId(), new FoundationStore.Contribution(p.getUniqueId(), m, s, pi, b, now), "no-guardado");
                plugin.send(p, "found-error");
                return;
            }
            for (UUID id : clan.members.keySet()) {
                Player o = Bukkit.getPlayer(id);
                if (o != null) {
                    plugin.send(o, "found-contributed", "player", p.getName(), "amount", what.equals("dinero") ? money(m) : String.valueOf(s + pi + b),
                            "what", what);
                }
            }
        }));
    }

    private void buy(Player p, Clans.Clan clan, String name) {
        if (!clan.leader.equals(p.getUniqueId())) {
            plugin.send(p, "found-only-leader");
            return;
        }
        if (!NAME.matcher(name).matches()) {
            plugin.send(p, "city-bad-name");
            return;
        }
        int min = cfg().getInt("miembros-minimos", 3);
        if (clan.members.size() < min) {
            plugin.send(p, "found-few-members", "min", String.valueOf(min));
            return;
        }
        UUID token = UUID.randomUUID();
        FoundationStore.Cost cost = cost();
        long now = System.currentTimeMillis();
        db().transaction(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM cities WHERE name = ? OR clan_id = ?")) {
                ps.setString(1, name);
                ps.setInt(2, clan.id);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return Boolean.FALSE;
                    }
                }
            }
            return FoundationStore.buy(c, clan.id, token, p.getUniqueId(), cost, now) != null;
        }).whenComplete((ok, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (err != null) {
                plugin.getLogger().warning("Piedra de Fundación: no se pudo comprar para " + clan.name + ": " + err);
                plugin.send(p, "found-error");
            } else if (!ok) {
                plugin.send(p, "found-not-covered");
                status(p, clan);
            } else {
                plugin.items().give(p, stone(token, name));
                plugin.getLogger().info("Piedra de Fundación comprada: clan " + clan.name + ", ciudad " + name + ", token " + token);
                for (UUID id : clan.members.keySet()) {
                    Player o = Bukkit.getPlayer(id);
                    if (o != null) {
                        plugin.send(o, "found-bought", "city", name, "leader", p.getName());
                    }
                }
            }
        }));
    }

    private void cancel(Player p, Clans.Clan clan) {
        if (!clan.leader.equals(p.getUniqueId())) {
            plugin.send(p, "found-only-leader");
            return;
        }
        AsyncDb db = db();
        db.onMain(db.transaction(c -> FoundationStore.takeAll(c, clan.id)), rows -> {
            rows.forEach(r -> refund(r.uuid(), r, "cancelado"));
            plugin.send(p, "found-cancelled", "people", String.valueOf(rows.size()));
        }, "cancelar contrato de fundación");
    }

    /** Repone la piedra si el clan tiene un token sin usar (se perdió el objeto). El token sigue siendo de un solo uso. */
    private void recover(Player p, Clans.Clan clan, String name) {
        if (!clan.leader.equals(p.getUniqueId())) {
            plugin.send(p, "found-only-leader");
            return;
        }
        if (!NAME.matcher(name).matches()) {
            plugin.send(p, "city-bad-name");
            return;
        }
        AsyncDb db = db();
        db.onMain(db.query(c -> FoundationStore.issued(c, clan.id)), token -> {
            if (token == null) {
                plugin.send(p, "found-no-token");
                return;
            }
            plugin.items().give(p, stone(token, name));
            plugin.send(p, "found-recovered");
        }, "reponer piedra");
    }

    /** Devuelve una aportación: el dinero a su cuenta (aunque no esté) y las esencias al buzón. */
    private void refund(UUID who, FoundationStore.Contribution r, String why) {
        org.bukkit.OfflinePlayer o = Bukkit.getOfflinePlayer(who);
        if (r.money() > 0) {
            plugin.shop().payOffline(o, EconomyService.dollars(r.money()), "fundacion-devolucion", why);
        }
        Map<String, Integer> ess = Map.of("estrella", r.stars(), "piedra", r.piedra(), "bosque", r.bosque());
        for (Map.Entry<String, Integer> e : ess.entrySet()) {
            if (e.getValue() <= 0) {
                continue;
            }
            Player online = o.getPlayer();
            if (online != null && plugin.essences() != null && plugin.essences().loaded(online)) {
                plugin.essences().add(online, e.getKey(), e.getValue(), "FUNDACION_DEVOLUCION");
            } else if (plugin.mailbox() != null && plugin.mailbox().available()) {
                plugin.mailbox().send(who, plugin.items().essence(e.getKey(), e.getValue()), "Contrato de Fundación");
            } else {
                plugin.getLogger().warning("Contrato de fundación: no se pudo devolver " + e.getValue() + " " + e.getKey() + " a " + who);
            }
        }
    }

    private void sweepExpired() {
        AsyncDb db = db();
        if (db == null) {
            return;
        }
        long cutoff = System.currentTimeMillis() - Math.max(1, cfg().getInt("plazo-dias", 7)) * 86_400_000L;
        db.onMain(db.transaction(c -> {
            Map<Integer, List<FoundationStore.Contribution>> out = new HashMap<>();
            for (int clan : FoundationStore.expired(c, cutoff)) {
                out.put(clan, FoundationStore.takeAll(c, clan));
            }
            return out;
        }), out -> out.forEach((clan, rows) -> {
            rows.forEach(r -> refund(r.uuid(), r, "vencido"));
            plugin.getLogger().info("Contrato de fundación del clan " + clan + " vencido: devuelto a " + rows.size() + " personas.");
        }), "contratos de fundación vencidos");
    }

    // ------------------------------------------------------------------ vista previa y colocar

    @EventHandler(priority = EventPriority.HIGH)
    public void onUse(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || !e.getPlayer().isSneaking()
                || (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK)) {
            return;
        }
        ItemStack it = e.getItem();
        if (tokenOf(it) == null) {
            return;
        }
        e.setCancelled(true);
        Location at = e.getClickedBlock() == null ? e.getPlayer().getLocation()
                : e.getClickedBlock().getRelative(e.getBlockFace()).getLocation();
        preview(e.getPlayer(), at);
    }

    private void preview(Player p, Location at) {
        BukkitTask old = previews.remove(p.getUniqueId());
        if (old != null) {
            old.cancel();
        }
        FoundationRules.Problem where = place(at);
        plugin.send(p, where == FoundationRules.Problem.OK ? "found-preview-ok" : "found-problem-" + where.name().toLowerCase(Locale.ROOT),
                "min", String.valueOf(cfg().getInt("distancia-spawn", 400)), "distance", String.valueOf(cfg().getInt("distancia-ciudad", 350)),
                "world", mainWorld());
        int r = plugin.cityLands().radius(1);
        int reserved = r + Math.max(0, plugin.getConfig().getInt("ciudades.zona-reservada", 150));
        int cx = at.getBlockX();
        int cz = at.getBlockZ();
        int[] runs = {0};
        BukkitTask t = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!p.isOnline() || ++runs[0] > 15) {
                BukkitTask me = previews.remove(p.getUniqueId());
                if (me != null) {
                    me.cancel();
                }
                return;
            }
            double y = p.getLocation().getY() + 1;
            square(p, cx, cz, r, y, Particle.HAPPY_VILLAGER, 2);
            square(p, cx, cz, reserved, y, Particle.FLAME, 6);
        }, 0L, 20L);
        previews.put(p.getUniqueId(), t);
    }

    private static void square(Player p, int cx, int cz, int r, double y, Particle particle, int step) {
        Location eye = p.getLocation();
        for (int d = -r; d <= r; d += step) {
            for (double[] xz : new double[][]{{cx + d, cz - r}, {cx + d, cz + r}, {cx - r, cz + d}, {cx + r, cz + d}}) {
                double dx = xz[0] - eye.getX();
                double dz = xz[1] - eye.getZ();
                if (dx * dx + dz * dz < 96 * 96) {   // solo lo que se ve
                    p.spawnParticle(particle, xz[0] + 0.5, y, xz[1] + 0.5, 1, 0, 0, 0, 0);
                }
            }
        }
    }

    /** ¿Sirve este lugar? (mundo, lejos del spawn y de otras ciudades). */
    private FoundationRules.Problem place(Location at) {
        World w = at.getWorld();
        Location spawn = w.getSpawnLocation();
        int r = plugin.cityLands().radius(1);
        boolean close = plugin.cityLands().index().tooClose(
                new CityIndex.Area(-1, w.getName(), at.getBlockX(), at.getBlockZ(), r), cfg().getInt("distancia-ciudad", 350));
        return FoundationRules.place(w.getName(), mainWorld(), at.getBlockX(), at.getBlockZ(), spawn.getBlockX(), spawn.getBlockZ(),
                cfg().getInt("distancia-spawn", 400), close);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        ItemStack it = e.getItemInHand();
        String raw = tokenOf(it);
        if (raw == null) {
            return;
        }
        e.setCancelled(true);   // se coloca a mano solo si todo sale bien
        Player p = e.getPlayer();
        UUID token = FoundationRules.token(raw);
        String city = cityNameOf(it);
        FoundationRules.Problem stone = FoundationRules.stone(raw, it.getType().name(), material().name(), token == null ? null : "ISSUED");
        if (stone != FoundationRules.Problem.OK || db() == null) {
            plugin.send(p, "found-problem-not_a_stone");
            return;
        }
        if (!placing.add(p.getUniqueId())) {
            return;
        }
        Block b = e.getBlockPlaced();
        Location at = b.getLocation();
        FoundationRules.Problem where = place(at);
        Clans.Clan clan = plugin.clans() == null ? null : plugin.clans().clanOf(p.getUniqueId());
        if (clan == null || !clan.leader.equals(p.getUniqueId())) {
            placing.remove(p.getUniqueId());
            plugin.send(p, "found-only-leader");
            return;
        }
        FoundationRules.Problem who = clanCheck(p, clan);
        if (where != FoundationRules.Problem.OK || who != FoundationRules.Problem.OK) {
            placing.remove(p.getUniqueId());
            FoundationRules.Problem pr = where != FoundationRules.Problem.OK ? where : who;
            plugin.send(p, "found-problem-" + pr.name().toLowerCase(Locale.ROOT),
                    "min", String.valueOf(pr == FoundationRules.Problem.NEAR_SPAWN ? cfg().getInt("distancia-spawn", 400) : cfg().getInt("miembros-minimos", 3)),
                    "distance", String.valueOf(cfg().getInt("distancia-ciudad", 350)), "world", mainWorld(),
                    "hours", String.valueOf(cfg().getInt("horas-minimas", 10)), "online", String.valueOf(cfg().getInt("conectados-al-colocar", 3)));
            return;
        }
        if (plugin.cities() != null && plugin.cities().cityOf(p.getUniqueId()) != null) {
            placing.remove(p.getUniqueId());
            plugin.send(p, "found-old-city");
            return;
        }
        List<UUID> members = new ArrayList<>(clan.members.keySet());
        long now = System.currentTimeMillis();
        int clanId = clan.id;
        db().transaction(c -> {
            String status = FoundationStore.status(c, token);
            if (FoundationRules.stone(raw, it.getType().name(), material().name(), status) != FoundationRules.Problem.OK) {
                return status == null ? 0 : FoundationStore.TOKEN_USED;
            }
            return FoundationStore.found(c, token, city, clanId, p.getUniqueId(), members, at.getWorld().getName(),
                    at.getBlockX(), at.getBlockY(), at.getBlockZ(), now);
        }).whenComplete((id, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            placing.remove(p.getUniqueId());
            if (err != null) {
                plugin.getLogger().warning("Piedra de Fundación: error al fundar " + city + ": " + err);
                plugin.send(p, "found-error");
                return;
            }
            if (id <= 0) {
                String why = switch (id) {
                    case FoundationStore.TOKEN_USED -> "found-problem-token_used";
                    case FoundationStore.NAME_TAKEN -> "city-name-taken";
                    case FoundationStore.CLAN_HAS_CITY -> "found-clan-has-city";
                    case FoundationStore.ALREADY_MEMBER -> "city-already-member";
                    default -> "found-problem-not_a_stone";
                };
                plugin.send(p, why);
                return;
            }
            // la ciudad ya existe: se pone la piedra y se quita el objeto (el token ya está gastado)
            at.getBlock().setType(material(), false);
            takeStone(p, raw);
            reloadCores();
            plugin.cityLands().reload();
            plugin.getLogger().info("Ciudad fundada: " + city + " (#" + id + ") por " + p.getName() + " en "
                    + at.getWorld().getName() + " " + at.getBlockX() + " " + at.getBlockY() + " " + at.getBlockZ());
            for (Player o : Bukkit.getOnlinePlayers()) {
                plugin.send(o, "found-founded", "city", city, "player", p.getName());
            }
        }));
    }

    private void takeStone(Player p, String raw) {
        ItemStack[] inv = p.getInventory().getContents();
        for (int i = 0; i < inv.length; i++) {
            if (raw.equals(tokenOf(inv[i]))) {
                ItemStack it = inv[i];
                it.setAmount(it.getAmount() - 1);
                p.getInventory().setItem(i, it.getAmount() <= 0 ? null : it);
                return;
            }
        }
    }

    /** Requisitos del clan al colocar: miembros, horas activas, personas distintas y conectados. */
    private FoundationRules.Problem clanCheck(Player p, Clans.Clan clan) {
        List<Long> active = new ArrayList<>();
        Set<String> ips = new HashSet<>();
        int online = 0;
        AntiAlt alt = plugin.antiAlt();
        for (UUID id : clan.members.keySet()) {
            Player o = Bukkit.getPlayer(id);
            if (o == null) {
                continue;
            }
            online++;
            long secs = alt == null ? Long.MAX_VALUE : alt.totalActive(o);
            active.add(secs == Long.MAX_VALUE ? Long.MAX_VALUE : secs * 1000L);
            byte[] ip = alt == null ? null : alt.ipHash(id);
            ips.add(ip == null ? "u:" + id : java.util.HexFormat.of().formatHex(ip));
        }
        return FoundationRules.clan(clan.members.size(), cfg().getInt("miembros-minimos", 3), active,
                cfg().getLong("horas-minimas", 10) * 3_600_000L, ips.size(), online, cfg().getInt("conectados-al-colocar", 3));
    }

    // ------------------------------------------------------------------ piedra inmovible

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onBreak(BlockBreakEvent e) {
        if (isCore(e.getBlock())) {
            e.setCancelled(true);
            plugin.send(e.getPlayer(), "found-core-protected");
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(this::isCore);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(this::isCore);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPiston(BlockPistonExtendEvent e) {
        if (e.getBlocks().stream().anyMatch(this::isCore)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPiston(BlockPistonRetractEvent e) {
        if (e.getBlocks().stream().anyMatch(this::isCore)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onChange(EntityChangeBlockEvent e) {
        if (isCore(e.getBlock())) {
            e.setCancelled(true);
        }
    }

    /** Si una piedra falta (WorldEdit, un error), se repone y queda en la auditoría. Solo en chunks cargados. */
    private void checkIntegrity() {
        Material m = material();
        for (Map.Entry<String, Integer> e : cores.entrySet()) {
            String[] k = e.getKey().split(":");
            World w = Bukkit.getWorld(k[0]);
            if (w == null) {
                continue;
            }
            int x = Integer.parseInt(k[1]);
            int y = Integer.parseInt(k[2]);
            int z = Integer.parseInt(k[3]);
            if (!w.isChunkLoaded(x >> 4, z >> 4)) {
                continue;
            }
            Block b = w.getBlockAt(x, y, z);
            if (b.getType() != m) {
                String was = b.getType().name();
                b.setType(m, false);
                plugin.getLogger().warning("Piedra de Fundación de la ciudad #" + e.getValue() + " faltaba (" + was + "): repuesta.");
                int city = e.getValue();
                AsyncDb db = db();
                if (db != null) {
                    db.query(c -> {
                        FoundationStore.audit(c, city, new UUID(0, 0), "PIEDRA_REPUESTA", null, "había " + was, System.currentTimeMillis());
                        return true;
                    });
                }
            }
        }
    }
}
