package com.minecaftnetwork.survival;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

/**
 * T6.2: cosméticos (/cosmeticos). Solo apariencia: nunca dan estadísticas.
 *
 * <ul>
 *   <li><b>sombrero</b>: un bloque en la cabeza, solo si el casco está vacío (la armadura siempre gana). No se puede
 *       mover, tirar ni colocar, no cae al morir y se quita al salir del servidor.</li>
 *   <li><b>estela</b>: partículas a tus pies al caminar.</li>
 *   <li><b>aspecto</b>: cambia el modelo de la herramienta en la mano (componente item_model; la herramienta no
 *       cambia). Con el pack Marchitez pueden ser modelos propios.</li>
 * </ul>
 * Se consiguen con la tienda, el Pase, logros o /ns cosmetico. Cada uno dice en el config cómo se gana jugando.
 */
final class Cosmetics implements Listener, TabExecutor {

    static final String HAT = "sombrero";
    static final String TRAIL = "estela";
    static final String SKIN = "aspecto";

    private final NetworkSurvival plugin;
    private final NamespacedKey hatKey;
    private final NamespacedKey skinKey;
    private final Map<UUID, Map<String, Boolean>> owned = new HashMap<>();
    private final Map<UUID, Location> last = new HashMap<>();
    private BukkitTask task;
    private int ticks;

    Cosmetics(NetworkSurvival plugin) {
        this.plugin = plugin;
        this.hatKey = new NamespacedKey(plugin, "cosmetic-hat");
        this.skinKey = new NamespacedKey(plugin, "cosmetic-skin");
    }

    private ConfigurationSection cfg() {
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("cosmeticos");
        return c == null ? plugin.getConfig().createSection("cosmeticos") : c;
    }

    private boolean enabled() {
        return cfg().getBoolean("activado", true);
    }

    private AsyncDb db() {
        return plugin.dataLayer() == null ? null : plugin.dataLayer().db();
    }

    ConfigurationSection cosmetic(String id) {
        return cfg().getConfigurationSection("lista." + id);
    }

    String kind(String id) {
        ConfigurationSection c = cosmetic(id);
        return c == null ? "" : c.getString("tipo", "");
    }

    String name(String id) {
        ConfigurationSection c = cosmetic(id);
        return c == null ? id : c.getString("nombre", id);
    }

    List<String> ids(String kind) {
        ConfigurationSection s = cfg().getConfigurationSection("lista");
        List<String> out = new ArrayList<>();
        if (s != null) {
            for (String k : s.getKeys(false)) {
                if (kind == null || kind.equals(s.getString(k + ".tipo"))) {
                    out.add(k);
                }
            }
        }
        return out;
    }

    void start() {
        stop();
        if (!enabled()) {
            return;
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            load(p);
        }
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 10L);
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            takeHat(p);
        }
    }

    private void load(Player p) {
        AsyncDb db = db();
        if (db == null) {
            return;
        }
        UUID id = p.getUniqueId();
        db.onMain(db.query(c -> CosmeticStore.owned(c, id)), m -> {
            if (p.isOnline()) {
                owned.put(id, new LinkedHashMap<>(m));
                wearHat(p);
            }
        }, "Cosméticos de " + p.getName());
    }

    private String equipped(Player p, String kind) {
        Map<String, Boolean> m = owned.get(p.getUniqueId());
        if (m == null) {
            return null;
        }
        for (Map.Entry<String, Boolean> e : m.entrySet()) {
            if (e.getValue() && kind.equals(kind(e.getKey()))) {
                return e.getKey();
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- dar (tienda, Pase, /ns cosmetico)

    /** Da un cosmético. then recibe true si era nuevo, false si ya lo tenía, null si falló. */
    void grant(UUID who, String id, String source, java.util.function.Consumer<Boolean> then) {
        AsyncDb db = db();
        if (db == null || cosmetic(id) == null) {
            then.accept(null);
            return;
        }
        long now = System.currentTimeMillis();
        db.transaction(c -> CosmeticStore.grant(c, who, id, source, now)).whenComplete((isNew, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (err != null) {
                plugin.getLogger().warning("Cosméticos: no se pudo dar " + id + " a " + who + ": " + AsyncDb.unwrap(err).getMessage());
                then.accept(null);
                return;
            }
            Map<String, Boolean> m = owned.get(who);
            if (m != null) {
                m.putIfAbsent(id, false);
            }
            Player p = Bukkit.getPlayer(who);
            if (p != null && Boolean.TRUE.equals(isNew)) {
                plugin.send(p, "cosmetic-new", "name", Botanic.MM.stripTags(name(id)));
            }
            then.accept(isNew);
        }));
    }

    // ---------------------------------------------------------------- /cosmeticos

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            plugin.send(sender, "only-players");
            return true;
        }
        if (!enabled() || db() == null) {
            plugin.send(p, "cosmetic-off");
            return true;
        }
        if (!owned.containsKey(p.getUniqueId())) {
            load(p);
            plugin.send(p, "cosmetic-loading");
            return true;
        }
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "sombreros", "sombrero" -> list(p, HAT);
            case "estelas", "estela" -> list(p, TRAIL);
            case "aspectos", "aspecto" -> list(p, SKIN);
            default -> main(p);
        }
        return true;
    }

    private void main(Player p) {
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<light_purple>Cosméticos";
            }

            @Override
            List<String> text(Player viewer) {
                Map<String, Boolean> m = owned.getOrDefault(viewer.getUniqueId(), Map.of());
                return List.of("Tienes " + m.size() + " cosméticos. Solo cambian cómo te ves: nunca dan ventajas.",
                        "Se ganan jugando (Pase, logros, eventos) o en la tienda (/apoyar).");
            }

            @Override
            List<Button> buttons(Player viewer) {
                return List.of(
                        new Button("<yellow>Sombreros", Material.SUNFLOWER, List.of("<gray>Se ven si no llevas casco"), v -> list(v, HAT)),
                        new Button("<aqua>Estelas", Material.GLOWSTONE_DUST, List.of("<gray>Partículas al caminar"), v -> list(v, TRAIL)),
                        new Button("<gold>Aspectos de herramienta", Material.COPPER_INGOT, List.of("<gray>Para la herramienta en tu mano"), v -> list(v, SKIN)));
            }
        });
    }

    private void list(Player p, String kind) {
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<light_purple>" + switch (kind) {
                    case HAT -> "Sombreros";
                    case TRAIL -> "Estelas";
                    default -> "Aspectos";
                };
            }

            @Override
            List<String> text(Player viewer) {
                List<String> out = new ArrayList<>();
                Map<String, Boolean> m = owned.getOrDefault(viewer.getUniqueId(), Map.of());
                for (String id : ids(kind)) {
                    if (!m.containsKey(id)) {
                        ConfigurationSection c = cosmetic(id);
                        out.add("Sin desbloquear: " + Botanic.MM.stripTags(name(id)) + " · " + (c == null ? "" : c.getString("juego", "")));
                    }
                }
                if (out.isEmpty()) {
                    out.add("Tienes todos los de este tipo.");
                }
                return out;
            }

            @Override
            List<Button> buttons(Player viewer) {
                List<Button> out = new ArrayList<>();
                Map<String, Boolean> m = owned.getOrDefault(viewer.getUniqueId(), Map.of());
                for (String id : ids(kind)) {
                    if (out.size() >= 6) {
                        break;
                    }
                    if (m.containsKey(id)) {
                        ConfigurationSection c = cosmetic(id);
                        Material icon = Material.matchMaterial(c.getString("icono", c.getString("bloque", "PAPER")));
                        boolean on = Boolean.TRUE.equals(m.get(id));
                        out.add(new Button((on ? "<green>✔ " : "<white>") + name(id), icon == null ? Material.PAPER : icon,
                                List.of(on ? "<gray>Puesto" : kind.equals(SKIN) ? "<gray>Aplicar a la herramienta en tu mano" : "<gray>Ponértelo"),
                                v -> use(v, id)));
                    }
                }
                out.add(new Button("<red>Quitar", Material.BARRIER, List.of(kind.equals(SKIN) ? "<gray>Quitar el aspecto de la herramienta en tu mano" : "<gray>Quitártelo"),
                        v -> remove(v, kind)));
                return out;
            }
        });
    }

    private void use(Player p, String id) {
        String kind = kind(id);
        if (kind.equals(SKIN)) {
            applySkin(p, id);
            return;
        }
        equip(p, kind, id);
    }

    private void remove(Player p, String kind) {
        if (kind.equals(SKIN)) {
            clearSkin(p);
            return;
        }
        equip(p, kind, null);
    }

    private void equip(Player p, String kind, String id) {
        AsyncDb db = db();
        UUID me = p.getUniqueId();
        List<String> group = ids(kind);
        db.onMain(db.transaction(c -> CosmeticStore.equip(c, me, id, group)), ok -> {
            Map<String, Boolean> m = owned.get(me);
            if (!Boolean.TRUE.equals(ok) || m == null || !p.isOnline()) {
                plugin.send(p, "cosmetic-not-owned");
                return;
            }
            for (String g : group) {
                m.computeIfPresent(g, (k, v) -> false);
            }
            if (id != null) {
                m.put(id, true);
            }
            if (kind.equals(HAT)) {
                takeHat(p);
                wearHat(p);
                if (id != null && !isHat(p.getInventory().getHelmet())) {
                    plugin.send(p, "cosmetic-hat-helmet");
                    return;
                }
            }
            plugin.send(p, id == null ? "cosmetic-removed" : "cosmetic-equipped", "name", id == null ? "" : Botanic.MM.stripTags(name(id)));
        }, "Cosméticos de " + p.getName());
    }

    // ---------------------------------------------------------------- sombreros

    private boolean isHat(ItemStack i) {
        return i != null && i.hasItemMeta() && i.getItemMeta().getPersistentDataContainer().has(hatKey, PersistentDataType.STRING);
    }

    /** Pone el sombrero equipado si el casco está vacío. */
    private void wearHat(Player p) {
        String id = equipped(p, HAT);
        PlayerInventory inv = p.getInventory();
        if (id == null || (inv.getHelmet() != null && !inv.getHelmet().getType().isAir())) {
            return;
        }
        Material m = Material.matchMaterial(cosmetic(id).getString("bloque", "SUNFLOWER"));
        if (m == null || !m.isItem()) {
            return;
        }
        ItemStack hat = new ItemStack(m);
        ItemMeta meta = hat.getItemMeta();
        meta.displayName(Botanic.MM.deserialize("<!italic>" + name(id)));
        meta.getPersistentDataContainer().set(hatKey, PersistentDataType.STRING, id);
        hat.setItemMeta(meta);
        inv.setHelmet(hat);
    }

    /** Quita cualquier sombrero del jugador (cabeza, inventario o cursor). */
    private void takeHat(Player p) {
        PlayerInventory inv = p.getInventory();
        if (isHat(inv.getHelmet())) {
            inv.setHelmet(null);
        }
        ItemStack[] all = inv.getContents();
        for (int i = 0; i < all.length; i++) {
            if (isHat(all[i])) {
                inv.setItem(i, null);
            }
        }
        if (isHat(p.getItemOnCursor())) {
            p.setItemOnCursor(null);
        }
    }

    /** Quita sombreros fuera de la cabeza (inventario, segunda mano, cursor). true si quitó alguno. */
    private boolean strays(Player p) {
        PlayerInventory inv = p.getInventory();
        boolean any = false;
        ItemStack[] storage = inv.getStorageContents();
        for (int i = 0; i < storage.length; i++) {
            if (isHat(storage[i])) {
                inv.setItem(i, null);
                any = true;
            }
        }
        if (isHat(inv.getItemInOffHand())) {
            inv.setItemInOffHand(null);
            any = true;
        }
        if (isHat(p.getItemOnCursor())) {
            p.setItemOnCursor(null);
            any = true;
        }
        return any;
    }

    // ---------------------------------------------------------------- aspectos

    private void applySkin(Player p, String id) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        ConfigurationSection c = cosmetic(id);
        String model = c == null ? "" : c.getString("modelo", "");
        String fits = c == null ? "" : c.getString("para", "").toUpperCase(Locale.ROOT);
        NamespacedKey key = NamespacedKey.fromString(model);
        if (hand.getType().isAir() || key == null || (!fits.isEmpty() && !hand.getType().name().endsWith(fits))) {
            plugin.send(p, "cosmetic-skin-wrong", "kind", fits.isEmpty() ? "?" : fits.replace("_", " ").trim().toLowerCase(Locale.ROOT));
            return;
        }
        ItemMeta meta = hand.getItemMeta();
        meta.setItemModel(key);
        meta.getPersistentDataContainer().set(skinKey, PersistentDataType.STRING, id);
        hand.setItemMeta(meta);
        plugin.send(p, "cosmetic-skin-applied", "name", Botanic.MM.stripTags(name(id)));
    }

    private void clearSkin(Player p) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (hand.getType().isAir() || !hand.hasItemMeta() || !hand.getItemMeta().getPersistentDataContainer().has(skinKey)) {
            plugin.send(p, "cosmetic-skin-none");
            return;
        }
        ItemMeta meta = hand.getItemMeta();
        meta.setItemModel(null);
        meta.getPersistentDataContainer().remove(skinKey);
        hand.setItemMeta(meta);
        plugin.send(p, "cosmetic-removed", "name", "");
    }

    // ---------------------------------------------------------------- estelas y limpieza (cada medio segundo)

    private void tick() {
        boolean clean = ++ticks % 4 == 0;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (clean && strays(p)) {
                wearHat(p);   // p. ej. cambió el sombrero por un casco con clic derecho: el sombrero no queda en la mano
            }
            String trail = equipped(p, TRAIL);
            Location now = p.getLocation();
            Location before = last.put(p.getUniqueId(), now);
            if (trail != null && before != null && before.getWorld() == now.getWorld() && before.distanceSquared(now) > 0.04
                    && p.getGameMode() != org.bukkit.GameMode.SPECTATOR && !p.isInvisible()) {
                Particle particle = particle(cosmetic(trail).getString("particula", "HAPPY_VILLAGER"));
                if (particle != null) {
                    p.getWorld().spawnParticle(particle, now.clone().add(0, 0.1, 0), 3, 0.2, 0.05, 0.2, 0);
                }
            }
        }
    }

    private static Particle particle(String name) {
        try {
            Particle p = Particle.valueOf(name.toUpperCase(Locale.ROOT));
            return p.getDataType() == Void.class ? p : null;   // solo partículas sin datos extra
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // ---------------------------------------------------------------- eventos

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        if (enabled()) {
            takeHat(e.getPlayer());   // por si quedó uno de antes
            load(e.getPlayer());
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        takeHat(e.getPlayer());   // el sombrero nunca se guarda como objeto
        owned.remove(e.getPlayer().getUniqueId());
        last.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onClick(InventoryClickEvent e) {
        if (isHat(e.getCurrentItem()) || isHat(e.getCursor())) {
            e.setCancelled(true);   // se quita con /cosmeticos
        } else if (e.getHotbarButton() >= 0 && e.getWhoClicked() instanceof Player p && isHat(p.getInventory().getItem(e.getHotbarButton()))) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent e) {
        if (isHat(e.getItemDrop().getItemStack())) {
            e.getItemDrop().remove();
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (isHat(e.getItemInHand())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDeath(PlayerDeathEvent e) {
        e.getDrops().removeIf(this::isHat);
        if (e.getKeepInventory()) {
            return;
        }
        takeHat(e.getPlayer());
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (p.isOnline()) {
                wearHat(p);
            }
        });
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        return args.length == 1 ? List.of("sombreros", "estelas", "aspectos") : List.of();
    }
}
