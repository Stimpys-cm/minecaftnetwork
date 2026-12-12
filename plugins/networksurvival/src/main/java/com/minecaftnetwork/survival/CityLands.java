package com.minecaftnetwork.survival;

import java.lang.reflect.Method;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.plugin.Plugin;

/**
 * Territorio de las ciudades nuevas (T3.1): carga {@code cities}, {@code city_members}, {@code plots} y
 * {@code plot_trust} en un {@link CityIndex} y protege con listeners propios. Dentro de una ciudad y de su zona
 * reservada ({@code ciudades.zona-reservada}) no se pueden crear ni agrandar terrenos de GriefPrevention.
 *
 * <p>Convive con las ciudades viejas ({@link Cities}, sobre terrenos de GriefPrevention): esas siguen igual. Mientras
 * no haya filas en {@code cities} (llegan con la Piedra de Fundación, T3.2) estos listeners no hacen nada.
 *
 * <p>Permisos por rol ({@link CityPerms}, T3.3): en una parcela vendida solo su dueño y quien él autorice (ni el
 * Alcalde); en la zona central (ciudades.radio-zona-central alrededor de la piedra) hace falta CONSTRUIR_ZONA_CENTRAL;
 * en el resto de lo público, CONSTRUIR_PUBLICO; los cofres públicos, MESAS_PUBLICAS. Los visitantes solo pasan.
 */
final class CityLands implements Listener {

    static final String BYPASS = "networksurvival.ciudades.saltar";

    record CityInfo(int id, String name, Map<UUID, String> members, Map<UUID, Integer> perms, String world, int coreX,
                    int coreY, int coreZ, int level, String state, UUID mayor, long treasury, Set<String> buildings) {

        boolean dissolved() {
            return "DISUELTA".equals(state);
        }

        boolean has(String building) {
            return buildings.contains(building);
        }

        CityPerms.Role role(UUID id) {
            return CityPerms.Role.parse(members.get(id));
        }

        int extra(UUID id) {
            return perms.getOrDefault(id, 0);
        }
    }

    record PlotInfo(UUID owner, String state, Map<UUID, String> trust) {}

    private final NetworkSurvival plugin;
    private volatile CityIndex index;
    private volatile Map<Integer, CityInfo> cities = Map.of();
    private volatile Map<Integer, PlotInfo> plots = Map.of();

    CityLands(NetworkSurvival plugin) {
        this.plugin = plugin;
        this.index = new CityIndex(buffer());
    }

    private int buffer() {
        return Math.max(0, plugin.getConfig().getInt("ciudades.zona-reservada", 150));
    }

    int radius(int level) {
        int def = switch (level) {
            case 2 -> 80;
            case 3 -> 110;
            case 4 -> 150;
            default -> 50;
        };
        return Math.max(1, plugin.getConfig().getInt("ciudades.niveles." + level + ".radio", def));
    }

    CityIndex index() {
        return index;
    }

    private AsyncDb db() {
        return plugin.dataLayer() == null ? null : plugin.dataLayer().db();
    }

    // ------------------------------------------------------------------ cargar

    private record CityRow(int id, String name, String world, int x, int y, int z, int level, String state, UUID mayor, long treasury) {}

    private record PlotRow(int id, int city, String world, int[] box, UUID owner, String state) {}

    private record Snapshot(List<CityRow> cities, Map<Integer, Map<UUID, String>> members, Map<Integer, Map<UUID, Integer>> perms,
                            Map<Integer, Set<String>> buildings, List<PlotRow> plots,
                            Map<Integer, Map<UUID, String>> trust) {}

    /** Relee todo desde MariaDB (al encender y cuando cambie algo). */
    void reload() {
        AsyncDb db = db();
        if (db == null) {
            return;
        }
        db.onMain(db.query(c -> {
            List<CityRow> cs = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT id, name, world, core_x, core_y, core_z, level, state, mayor, treasury "
                    + "FROM cities");   // T3.5: las disueltas también, para que sus parcelas pagadas sigan protegidas
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    cs.add(new CityRow(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getInt(4), rs.getInt(5), rs.getInt(6),
                            rs.getInt(7), rs.getString(8), EconomyStore.uuid(rs.getBytes(9)), rs.getLong(10)));
                }
            }
            Map<Integer, Map<UUID, String>> members = new HashMap<>();
            Map<Integer, Map<UUID, Integer>> perms = new HashMap<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT city_id, uuid, role, perms FROM city_members");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    UUID u = EconomyStore.uuid(rs.getBytes(2));
                    members.computeIfAbsent(rs.getInt(1), k -> new HashMap<>()).put(u, rs.getString(3));
                    if (rs.getInt(4) != 0) {
                        perms.computeIfAbsent(rs.getInt(1), k -> new HashMap<>()).put(u, rs.getInt(4));
                    }
                }
            }
            List<PlotRow> ps2 = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT p.id, p.city_id, c.world, p.min_x, p.min_y, p.min_z, p.max_x, p.max_y, p.max_z, "
                    + "p.owner, p.state FROM plots p JOIN cities c ON c.id = p.city_id");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    byte[] owner = rs.getBytes(10);
                    ps2.add(new PlotRow(rs.getInt(1), rs.getInt(2), rs.getString(3),
                            new int[]{rs.getInt(4), rs.getInt(5), rs.getInt(6), rs.getInt(7), rs.getInt(8), rs.getInt(9)},
                            owner == null ? null : EconomyStore.uuid(owner), rs.getString(11)));
                }
            }
            Map<Integer, Map<UUID, String>> trust = new HashMap<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT plot_id, uuid, level FROM plot_trust");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    trust.computeIfAbsent(rs.getInt(1), k -> new HashMap<>()).put(EconomyStore.uuid(rs.getBytes(2)), rs.getString(3));
                }
            }
            Map<Integer, Set<String>> buildings = new HashMap<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT city_id, building FROM city_buildings");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    buildings.computeIfAbsent(rs.getInt(1), k -> new HashSet<>()).add(rs.getString(2));
                }
            }
            return new Snapshot(cs, members, perms, buildings, ps2, trust);
        }), this::apply, "índice de ciudades");
    }

    private void apply(Snapshot s) {
        CityIndex idx = new CityIndex(buffer());
        Map<Integer, CityInfo> cs = new HashMap<>();
        for (CityRow r : s.cities()) {
            idx.putCity(new CityIndex.Area(r.id(), r.world(), r.x(), r.z(), radius(r.level())));
            cs.put(r.id(), new CityInfo(r.id(), r.name(), s.members().getOrDefault(r.id(), Map.of()),
                    s.perms().getOrDefault(r.id(), Map.of()), r.world(), r.x(), r.y(), r.z(), r.level(), r.state(), r.mayor(), r.treasury(),
                    s.buildings().getOrDefault(r.id(), Set.of())));
        }
        Map<Integer, PlotInfo> ps = new HashMap<>();
        int skipped = 0;
        for (PlotRow r : s.plots()) {
            int[] b = r.box();
            boolean ok;
            try {
                ok = idx.putPlot(new CityIndex.Box(r.id(), r.city(), r.world(), b[0], b[1], b[2], b[3], b[4], b[5]));
            } catch (IllegalArgumentException e) {
                ok = false;
            }
            if (ok) {
                ps.put(r.id(), new PlotInfo(r.owner(), r.state(), s.trust().getOrDefault(r.id(), Map.of())));
            } else {
                skipped++;
            }
        }
        index = idx;
        cities = cs;
        plots = ps;
        plugin.getLogger().info("Índice de ciudades: " + cs.size() + " ciudades, " + ps.size() + " parcelas"
                + (skipped > 0 ? " (" + skipped + " parcelas fuera de su ciudad o pisando otra: no protegidas, revisar)" : "") + ".");
    }

    // ------------------------------------------------------------------ consultas

    /** Ciudad nueva en ese punto, o null. */
    CityInfo cityAt(Location l) {
        Integer id = index.cityAt(l.getWorld().getName(), l.getBlockX(), l.getBlockZ());
        return id == null ? null : cities.get(id);
    }

    /** Zona de un bloque: "" fuera de ciudades, "c1" en lo público de la ciudad 1, "c1p7" en la parcela 7. */
    private String zone(Block b) {
        String w = b.getWorld().getName();
        Integer city = index.cityAt(w, b.getX(), b.getZ());
        if (city == null) {
            return "";
        }
        CityIndex.Box p = index.plotAt(w, b.getX(), b.getY(), b.getZ());
        return p == null ? "c" + city : "c" + city + "p" + p.plotId();
    }

    private enum Need { BUILD, CONTAINERS }

    /** ¿Puede este jugador hacer esto en ese bloque? Fuera de ciudades nuevas siempre sí (lo decide GriefPrevention). */
    boolean allowed(Player p, Block b, Need need) {
        String w = b.getWorld().getName();
        Integer city = index.cityAt(w, b.getX(), b.getZ());
        if (city == null || p.hasPermission(BYPASS)) {
            return true;
        }
        CityInfo c = cities.get(city);
        if (c == null) {
            return false;
        }
        UUID me = p.getUniqueId();
        CityPerms.Role role = c.role(me);
        int extra = c.extra(me);
        boolean containers = need == Need.CONTAINERS;
        CityIndex.Box box = index.plotAt(w, b.getX(), b.getY(), b.getZ());
        if (box != null) {
            PlotInfo pi = plots.get(box.plotId());
            if (pi == null) {
                return false;
            }
            String t = pi.trust().get(me);
            CityPerms.Trust trust = t == null ? CityPerms.Trust.NINGUNA : CityPerms.Trust.valueOf(t);
            return CityPerms.canEdit(role, extra, CityPerms.Zone.PLOT, containers, me.equals(pi.owner()), pi.owner(), trust,
                    "CONGELADA".equals(pi.state()));
        }
        if (publicOpen(c)) {
            return true;
        }
        int central = Math.max(0, plugin.getConfig().getInt("ciudades.radio-zona-central", 15));
        boolean inCentral = Math.abs(b.getX() - c.coreX()) <= central && Math.abs(b.getZ() - c.coreZ()) <= central;
        return CityPerms.canEdit(role, extra, inCentral ? CityPerms.Zone.CENTRAL : CityPerms.Zone.PUBLIC, containers, false, null,
                CityPerms.Trust.NINGUNA, false);
    }

    /** T3.5: una ciudad embargada pierde la protección de lo público (las parcelas pagadas siguen protegidas). */
    private static boolean publicOpen(CityInfo c) {
        return "EMBARGADA".equals(c.state()) || c.dissolved();
    }

    private boolean deny(Player p, Block b, Need need, Cancellable e) {
        if (allowed(p, b, need)) {
            return false;
        }
        e.setCancelled(true);
        tell(p, b);
        return true;
    }

    private void tell(Player p, Block b) {
        CityInfo c = cityAt(b.getLocation());
        p.sendActionBar(plugin.text("city-land-protected", "city", c == null ? "?" : c.name()));
    }

    // ------------------------------------------------------------------ jugadores

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        deny(e.getPlayer(), e.getBlock(), Need.BUILD, e);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        deny(e.getPlayer(), e.getBlock(), Need.BUILD, e);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBucket(PlayerBucketEmptyEvent e) {
        deny(e.getPlayer(), e.getBlock(), Need.BUILD, e);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBucket(PlayerBucketFillEvent e) {
        deny(e.getPlayer(), e.getBlock(), Need.BUILD, e);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEvent e) {
        Block b = e.getClickedBlock();
        if (b == null || e.useInteractedBlock() == Event.Result.DENY) {
            return;
        }
        if (e.getAction() == Action.PHYSICAL) {
            String t = b.getType().name();
            if (t.equals("FARMLAND") || t.equals("TURTLE_EGG")) {
                if (!allowed(e.getPlayer(), b, Need.BUILD)) {
                    e.setUseInteractedBlock(Event.Result.DENY);   // pisar cultivos ajenos
                }
            }
            return;
        }
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        if (!allowed(e.getPlayer(), b, Need.CONTAINERS) && b.getState(false) instanceof InventoryHolder) {
            e.setUseInteractedBlock(Event.Result.DENY);
            tell(e.getPlayer(), b);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onEntity(PlayerInteractEntityEvent e) {
        String t = e.getRightClicked().getType().name();
        if (t.contains("ITEM_FRAME") || t.equals("ARMOR_STAND")) {
            deny(e.getPlayer(), e.getRightClicked().getLocation().getBlock(), Need.BUILD, e);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onHanging(HangingBreakByEntityEvent e) {
        Entity r = e.getRemover();
        Player p = r instanceof Player pl ? pl : r instanceof Projectile pr && pr.getShooter() instanceof Player p2 ? p2 : null;
        if (p != null) {
            deny(p, e.getEntity().getLocation().getBlock(), Need.BUILD, e);
        } else if (!zone(e.getEntity().getLocation().getBlock()).isEmpty()) {
            e.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------ mundo: explosiones, pistones, fuego, líquidos

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(b -> !zone(b).isEmpty());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(b -> !zone(b).isEmpty());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPiston(BlockPistonExtendEvent e) {
        if (crosses(e.getBlock(), e.getBlocks(), e.getDirection())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPiston(BlockPistonRetractEvent e) {
        if (crosses(e.getBlock(), e.getBlocks(), e.getDirection())) {
            e.setCancelled(true);
        }
    }

    /** ¿Algún bloque movido sale o entra de una zona distinta a la del pistón? */
    private boolean crosses(Block piston, List<Block> moved, BlockFace dir) {
        String home = zone(piston);
        for (Block b : moved) {
            if (!zone(b).equals(home) || !zone(b.getRelative(dir)).equals(home)) {
                return true;
            }
        }
        return !zone(piston.getRelative(dir)).equals(home);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onFlow(BlockFromToEvent e) {
        if (!zone(e.getToBlock()).isEmpty() && !zone(e.getBlock()).equals(zone(e.getToBlock()))) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBurn(BlockBurnEvent e) {
        if (!zone(e.getBlock()).isEmpty()) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onIgnite(BlockIgniteEvent e) {
        if (zone(e.getBlock()).isEmpty()) {
            return;
        }
        if (e.getPlayer() != null) {
            deny(e.getPlayer(), e.getBlock(), Need.BUILD, e);
        } else if (e.getCause() == BlockIgniteEvent.IgniteCause.SPREAD || e.getCause() == BlockIgniteEvent.IgniteCause.LAVA
                || e.getCause() == BlockIgniteEvent.IgniteCause.LIGHTNING) {
            e.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------ GriefPrevention fuera de las ciudades

    /**
     * Cancela crear o agrandar terrenos de GriefPrevention que toquen una ciudad nueva o su zona reservada. Por
     * reflexión, igual que {@link GpBridge}; si la versión instalada no tiene esos eventos, se avisa en el log.
     */
    void hookGriefPrevention() {
        Plugin gp = Bukkit.getPluginManager().getPlugin("GriefPrevention");
        if (gp == null || !gp.isEnabled()) {
            return;
        }
        ClassLoader cl = gp.getClass().getClassLoader();
        List<String> hooked = new ArrayList<>();
        for (String name : List.of("ClaimCreatedEvent", "ClaimResizeEvent", "ClaimModifiedEvent")) {
            Class<?> cls;
            try {
                cls = Class.forName("me.ryanhamshire.GriefPrevention.events." + name, true, cl);
            } catch (ClassNotFoundException e) {
                continue;
            }
            if (!Event.class.isAssignableFrom(cls) || !Cancellable.class.isAssignableFrom(cls)) {
                continue;
            }
            @SuppressWarnings("unchecked")
            Class<? extends Event> ev = (Class<? extends Event>) cls;
            Bukkit.getPluginManager().registerEvent(ev, this, EventPriority.HIGH, (l, event) -> {
                if (ev.isInstance(event)) {
                    onClaim(event);
                }
            }, plugin, true);
            hooked.add(name);
        }
        if (hooked.isEmpty()) {
            plugin.getLogger().warning("GriefPrevention: no se encontraron eventos de terrenos; la zona reservada de las ciudades no se aplica.");
        } else {
            plugin.getLogger().info("Ciudades: terrenos de GriefPrevention bloqueados en la zona reservada (" + hooked + ").");
        }
    }

    private void onClaim(Event event) {
        if (index.cities().isEmpty()) {
            return;
        }
        try {
            Object claim = call(event, "getTo");
            if (claim == null) {
                claim = call(event, "getClaim");
            }
            if (claim == null) {
                return;
            }
            Location lo = (Location) call(claim, "getLesserBoundaryCorner");
            Location hi = (Location) call(claim, "getGreaterBoundaryCorner");
            if (lo == null || hi == null || lo.getWorld() == null) {
                return;
            }
            Set<Integer> hit = new HashSet<>(index.reservedTouching(lo.getWorld().getName(), Math.min(lo.getBlockX(), hi.getBlockX()),
                    Math.min(lo.getBlockZ(), hi.getBlockZ()), Math.max(lo.getBlockX(), hi.getBlockX()), Math.max(lo.getBlockZ(), hi.getBlockZ())));
            hit.removeIf(id -> cities.get(id) == null || cities.get(id).dissolved());   // una ciudad disuelta ya no reserva
            if (hit.isEmpty()) {
                return;
            }
            Object who = call(event, "getCreator");
            if (who == null) {
                who = call(event, "getModifier");
            }
            if (who instanceof CommandSender s && s.hasPermission(BYPASS)) {
                return;
            }
            ((Cancellable) event).setCancelled(true);
            if (who instanceof Player p) {
                CityInfo c = cities.get(hit.iterator().next());
                plugin.send(p, "city-land-no-claim", "city", c == null ? "?" : c.name(),
                        "distance", String.valueOf(buffer()));
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            plugin.getLogger().warning("Ciudades: no se pudo revisar un terreno de GriefPrevention: " + e);
        }
    }

    private static Object call(Object o, String method) throws ReflectiveOperationException {
        for (Method m : o.getClass().getMethods()) {
            if (m.getName().equals(method) && m.getParameterCount() == 0) {
                return m.invoke(o);
            }
        }
        return null;
    }

    /** Ciudad nueva de la que es miembro, o null. */
    CityInfo cityOf(UUID id) {
        for (CityInfo c : cities.values()) {
            if (!c.dissolved() && c.members().containsKey(id)) {
                return c;
            }
        }
        return null;
    }

    CityInfo city(int id) {
        return cities.get(id);
    }

    java.util.Collection<CityInfo> all() {
        return cities.values();
    }

    /** Parcela en ese bloque (id y datos), o null. */
    CityIndex.Box plotBoxAt(Location l) {
        return index.plotAt(l.getWorld().getName(), l.getBlockX(), l.getBlockY(), l.getBlockZ());
    }

    PlotInfo plot(int id) {
        return plots.get(id);
    }

    /** ¿Es miembro de alguna ciudad nueva? */
    boolean isMember(UUID id) {
        return cityOf(id) != null;
    }

    /** Para /ns: resumen del índice. */
    String describe() {
        return cities.size() + " ciudades, " + plots.size() + " parcelas, zona reservada " + buffer() + " bloques";
    }
}
