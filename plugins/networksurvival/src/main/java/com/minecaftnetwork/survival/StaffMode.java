package com.minecaftnetwork.survival;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

/**
 * Modo staff del Survival (/staff). Al entrar se guarda el inventario, el modo de juego y el lugar en el PDC del jugador
 * (va en el mismo archivo que el inventario, así que un cierre del servidor no lo pierde) y se le dan herramientas:
 * ir a un jugador, inspeccionar, congelar, jugador al azar, vanish y salir. En el modo no rompe, no pone, no recoge, no
 * tira, no pega, no recibe daño y no usa los comandos de economía. Al salir (o al desconectarse, o al apagar) se le
 * devuelve todo. Congelar se guarda en el PDC del congelado y sigue aunque salga y vuelva. Cada acción queda en
 * staff_actions (V17), que se ve con /staff registro. La moderación de la network (ban, mute, reportes, staffchat)
 * sigue en NetworkCore de Velocity.
 */
final class StaffMode implements Listener, TabExecutor {

    static final String PERM = "networksurvival.staff";
    static final String PERM_ENDER = "networksurvival.staff.ender";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd/MM HH:mm").withZone(ZoneId.systemDefault());

    private final NetworkSurvival plugin;
    private final NamespacedKey savedKey;
    private final NamespacedKey stateKey;
    private final NamespacedKey toolKey;
    private final NamespacedKey frozenKey;
    private final Set<UUID> active = new HashSet<>();
    private final Set<UUID> vanished = new HashSet<>();
    private final Set<UUID> frozen = new HashSet<>();

    StaffMode(NetworkSurvival plugin) {
        this.plugin = plugin;
        this.savedKey = new NamespacedKey(plugin, "staff-saved");
        this.stateKey = new NamespacedKey(plugin, "staff-state");
        this.toolKey = new NamespacedKey(plugin, "staff-tool");
        this.frozenKey = new NamespacedKey(plugin, "staff-frozen");
    }

    private ConfigurationSection cfg() {
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("modo-staff");
        return c == null ? plugin.getConfig().createSection("modo-staff") : c;
    }

    boolean inStaffMode(UUID id) {
        return active.contains(id);
    }

    boolean frozen(UUID id) {
        return frozen.contains(id);
    }

    /** Al arrancar o con /ns reload staff: lee el estado de los que ya están conectados. */
    void start() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getPersistentDataContainer().has(frozenKey, PersistentDataType.BYTE)) {
                frozen.add(p.getUniqueId());
            }
            if (!active.contains(p.getUniqueId()) && p.getPersistentDataContainer().has(savedKey, PersistentDataType.BYTE_ARRAY)) {
                restore(p, "arranque");
            }
        }
        refreshVanish();
    }

    /** Al apagar: devuelve el inventario a todos los que están en el modo. Congelar se queda guardado. */
    void stop() {
        for (UUID id : new ArrayList<>(active)) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                exit(p, "apagado");
            }
        }
        active.clear();
        vanished.clear();
    }

    // ---------------------------------------------------------------- entrar y salir

    private void enter(Player p) {
        if (plugin.combat() != null && plugin.combat().tagged(p.getUniqueId())) {
            plugin.send(p, "combat-blocked", "segundos", String.valueOf(plugin.combat().secondsLeft(p.getUniqueId())));
            return;
        }
        PersistentDataContainer pdc = p.getPersistentDataContainer();
        if (pdc.has(savedKey, PersistentDataType.BYTE_ARRAY)) {
            // quedó un inventario guardado sin devolver: primero se devuelve, nunca se pisa
            restore(p, "pendiente");
            return;
        }
        ItemStack[] contents = p.getInventory().getContents();
        List<byte[]> slots = new ArrayList<>(contents.length);
        for (ItemStack it : contents) {
            slots.add(empty(it) ? null : it.serializeAsBytes());
        }
        Location l = p.getLocation();
        String state = String.join(";", l.getWorld().getName(), String.valueOf(l.getX()), String.valueOf(l.getY()), String.valueOf(l.getZ()),
                String.valueOf(l.getYaw()), String.valueOf(l.getPitch()), p.getGameMode().name(), String.valueOf(p.getAllowFlight()));
        // primero se guarda, después se vacía: si algo falla, el inventario sigue en el jugador
        pdc.set(savedKey, PersistentDataType.BYTE_ARRAY, StaffRules.pack(slots));
        pdc.set(stateKey, PersistentDataType.STRING, state);
        p.getInventory().clear();
        p.setGameMode(gameMode());
        p.setAllowFlight(true);
        p.setFlying(true);
        p.setInvulnerable(true);
        p.setCollidable(false);
        p.setFireTicks(0);
        active.add(p.getUniqueId());
        giveTools(p);
        if (cfg().getBoolean("vanish-al-entrar", true)) {
            vanished.add(p.getUniqueId());
        }
        refreshVanish();
        plugin.send(p, "staff-on");
        log(p, "ENTRAR", null, "");
    }

    private void exit(Player p, String why) {
        active.remove(p.getUniqueId());
        vanished.remove(p.getUniqueId());
        refreshVanish();
        restore(p, why);
    }

    /** Devuelve lo guardado. Si los datos están dañados no se borran: quedan para revisarlos a mano. */
    private void restore(Player p, String why) {
        PersistentDataContainer pdc = p.getPersistentDataContainer();
        byte[] saved = pdc.get(savedKey, PersistentDataType.BYTE_ARRAY);
        String state = pdc.get(stateKey, PersistentDataType.STRING);
        List<ItemStack> extra = new ArrayList<>();
        for (ItemStack it : p.getInventory().getContents()) {
            if (!empty(it) && !isTool(it)) {
                extra.add(it);   // algo que le dieron estando en el modo: no se pierde
            }
        }
        p.setInvulnerable(false);
        p.setCollidable(true);
        if (saved == null) {
            p.getInventory().clear();
            extra.forEach(it -> give(p, it));
            return;
        }
        List<byte[]> slots;
        try {
            slots = StaffRules.unpack(saved);
        } catch (IllegalArgumentException e) {
            plugin.getLogger().log(Level.SEVERE, "Modo staff: el inventario guardado de " + p.getName() + " está dañado; se deja en su PDC.", e);
            plugin.send(p, "staff-restore-failed");
            return;
        }
        ItemStack[] contents = new ItemStack[p.getInventory().getSize()];
        for (int i = 0; i < slots.size() && i < contents.length; i++) {
            byte[] b = slots.get(i);
            if (b != null) {
                try {
                    contents[i] = ItemStack.deserializeBytes(b);
                } catch (RuntimeException e) {
                    plugin.getLogger().log(Level.SEVERE, "Modo staff: no se pudo leer la ranura " + i + " de " + p.getName() + "; se deja guardado.", e);
                    plugin.send(p, "staff-restore-failed");
                    return;
                }
            }
        }
        p.getInventory().setContents(contents);
        extra.forEach(it -> give(p, it));
        GameMode gm = GameMode.SURVIVAL;
        boolean flight = false;
        Location back = null;
        if (state != null) {
            String[] s = state.split(";");
            try {
                World w = Bukkit.getWorld(s[0]);
                if (w != null) {
                    back = new Location(w, Double.parseDouble(s[1]), Double.parseDouble(s[2]), Double.parseDouble(s[3]),
                            Float.parseFloat(s[4]), Float.parseFloat(s[5]));
                }
                gm = GameMode.valueOf(s[6]);
                flight = Boolean.parseBoolean(s[7]);
            } catch (RuntimeException e) {
                plugin.getLogger().warning("Modo staff: estado guardado raro de " + p.getName() + ": " + state);
            }
        }
        p.setGameMode(gm);
        p.setAllowFlight(flight || gm == GameMode.CREATIVE || gm == GameMode.SPECTATOR);
        if (!p.getAllowFlight()) {
            p.setFlying(false);
        }
        pdc.remove(savedKey);
        pdc.remove(stateKey);
        if (back != null && cfg().getBoolean("volver-al-salir", true) && !"desconexion".equals(why) && !"apagado".equals(why)) {
            p.teleportAsync(back);
        } else if (back != null && ("desconexion".equals(why) || "apagado".equals(why)) && cfg().getBoolean("volver-al-salir", true)) {
            p.teleport(back);   // al salir del servidor: síncrono, para que se guarde ya en su sitio
        }
        plugin.send(p, "staff-off");
        log(p, "SALIR", null, why);
    }

    private void give(Player p, ItemStack it) {
        p.getInventory().addItem(it).values().forEach(left -> {
            if (plugin.mailbox() != null) {
                plugin.mailbox().send(p.getUniqueId(), left, "MODO_STAFF");
            } else {
                p.getWorld().dropItemNaturally(p.getLocation(), left);
            }
        });
    }

    private GameMode gameMode() {
        try {
            GameMode gm = GameMode.valueOf(cfg().getString("modo-de-juego", "SURVIVAL").toUpperCase(Locale.ROOT));
            return gm == GameMode.CREATIVE ? GameMode.SURVIVAL : gm;   // en creativo se podrían sacar objetos
        } catch (IllegalArgumentException e) {
            return GameMode.SURVIVAL;
        }
    }

    private static boolean empty(ItemStack it) {
        return it == null || it.getType().isAir() || it.getAmount() <= 0;
    }

    // ---------------------------------------------------------------- herramientas

    private void giveTools(Player p) {
        p.getInventory().setItem(0, tool("ir", Material.COMPASS, "<aqua>Ir a un jugador", "Clic derecho: lista de jugadores"));
        p.getInventory().setItem(1, tool("ver", Material.BOOK, "<yellow>Inspeccionar", "Clic derecho a un jugador, o al aire para elegir"));
        p.getInventory().setItem(2, tool("congelar", Material.PACKED_ICE, "<aqua>Congelar", "Clic derecho a un jugador, o al aire para elegir"));
        p.getInventory().setItem(4, tool("azar", Material.ENDER_EYE, "<light_purple>Jugador al azar", "Te lleva con alguien que no es del staff"));
        p.getInventory().setItem(6, tool("registro", Material.WRITABLE_BOOK, "<gold>Registro del staff", "Últimas acciones del staff"));
        updateVanishTool(p);
        p.getInventory().setItem(8, tool("salir", Material.BARRIER, "<red>Salir del modo staff", "Te devuelve tu inventario"));
    }

    private void updateVanishTool(Player p) {
        boolean on = vanished.contains(p.getUniqueId());
        p.getInventory().setItem(7, tool("vanish", on ? Material.LIME_DYE : Material.GRAY_DYE,
                on ? "<green>Invisible: sí" : "<gray>Invisible: no", "Clic derecho para cambiar"));
    }

    private ItemStack tool(String id, Material m, String name, String lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(Botanic.MM.deserialize("<!italic>" + name));
        meta.lore(List.of(Botanic.MM.deserialize("<!italic><gray>" + lore)));
        meta.getPersistentDataContainer().set(toolKey, PersistentDataType.STRING, id);
        it.setItemMeta(meta);
        return it;
    }

    private String toolId(ItemStack it) {
        if (empty(it) || !it.hasItemMeta()) {
            return null;
        }
        return it.getItemMeta().getPersistentDataContainer().get(toolKey, PersistentDataType.STRING);
    }

    private boolean isTool(ItemStack it) {
        return toolId(it) != null;
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onUse(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        if (!active.contains(p.getUniqueId())) {
            return;
        }
        e.setCancelled(true);   // en el modo no se abre ni se usa nada del mundo
        if (e.getHand() != EquipmentSlot.HAND || !e.getAction().isRightClick()) {
            return;
        }
        String id = toolId(e.getItem());
        if (id == null) {
            return;
        }
        switch (id) {
            case "ir" -> pick(p, "Ir a un jugador", "ir", 0);
            case "ver" -> pick(p, "Inspeccionar", "ver", 0);
            case "congelar" -> pick(p, "Congelar", "congelar", 0);
            case "azar" -> random(p);
            case "registro" -> history(p, null);
            case "vanish" -> toggleVanish(p);
            case "salir" -> exit(p, "comando");
            default -> { }
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onUseEntity(PlayerInteractEntityEvent e) {
        Player p = e.getPlayer();
        if (!active.contains(p.getUniqueId())) {
            return;
        }
        e.setCancelled(true);
        if (e.getHand() != EquipmentSlot.HAND || !(e.getRightClicked() instanceof Player t)) {
            return;
        }
        String id = toolId(p.getInventory().getItemInMainHand());
        if ("ver".equals(id)) {
            inspect(p, t);
        } else if ("congelar".equals(id)) {
            toggleFreeze(p, t);
        }
    }

    /** Lista de jugadores (6 por página) para una acción; sirve igual en Java y en Bedrock. */
    private void pick(Player p, String title, String action, int page) {
        List<Player> list = new ArrayList<>();
        for (Player o : Bukkit.getOnlinePlayers()) {
            if (!o.equals(p)) {
                list.add(o);
            }
        }
        list.sort((a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        int per = 6;
        int pages = Math.max(1, (list.size() + per - 1) / per);
        int pg = Math.floorMod(page, pages);
        List<Player> shown = list.subList(Math.min(list.size(), pg * per), Math.min(list.size(), pg * per + per));
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<gold>" + title;
            }

            @Override
            List<String> text(Player viewer) {
                return List.of("Jugadores conectados: " + list.size() + " · página " + (pg + 1) + " de " + pages);
            }

            @Override
            List<Button> buttons(Player viewer) {
                List<Button> out = new ArrayList<>();
                for (Player t : shown) {
                    String extra = (frozen.contains(t.getUniqueId()) ? " · congelado" : "") + (t.hasPermission(PERM) ? " · staff" : "");
                    out.add(new Button("<white>" + t.getName(), Material.PLAYER_HEAD,
                            List.of(t.getWorld().getName() + " · " + t.getLocation().getBlockX() + ", " + t.getLocation().getBlockY() + ", "
                                    + t.getLocation().getBlockZ() + extra),
                            x -> run(x, action, t.getName())));
                }
                if (pages > 1) {
                    out.add(new Button("<yellow>Más jugadores", Material.ARROW, List.of("Página " + ((pg + 1) % pages + 1)),
                            x -> pick(x, title, action, pg + 1)));
                }
                if (out.isEmpty()) {
                    out.add(new Button("<gray>No hay nadie más conectado", Material.CLOCK, List.of(""), x -> { }));
                }
                return out;
            }
        });
    }

    private void run(Player p, String action, String name) {
        Player t = Bukkit.getPlayerExact(name);
        if (t == null) {
            plugin.send(p, "staff-not-online", "player", name);
            return;
        }
        switch (action) {
            case "ir" -> teleport(p, t);
            case "ver" -> inspect(p, t);
            case "congelar" -> toggleFreeze(p, t);
            case "ender" -> ender(p, t);
            default -> { }
        }
    }

    private void teleport(Player p, Player t) {
        if (!active.contains(p.getUniqueId()) && cfg().getBoolean("ir-solo-en-modo-staff", true)) {
            plugin.send(p, "staff-need-mode");
            return;
        }
        p.teleportAsync(t.getLocation());
        plugin.send(p, "staff-teleported", "player", t.getName());
        log(p, "IR", t, t.getWorld().getName() + " " + t.getLocation().getBlockX() + " " + t.getLocation().getBlockY() + " " + t.getLocation().getBlockZ());
    }

    private void random(Player p) {
        List<Player> list = new ArrayList<>();
        for (Player o : Bukkit.getOnlinePlayers()) {
            if (!o.equals(p) && !o.hasPermission(PERM)) {
                list.add(o);
            }
        }
        if (list.isEmpty()) {
            plugin.send(p, "staff-nobody");
            return;
        }
        teleport(p, list.get(ThreadLocalRandom.current().nextInt(list.size())));
    }

    // ---------------------------------------------------------------- inspeccionar

    private static final class View implements InventoryHolder {
        private Inventory inv;

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    private boolean allowed(Player p, Player t) {
        boolean ok = StaffRules.canTarget(t.hasPermission(PERM), p.hasPermission(Commands.ADMIN), p.equals(t));
        if (!ok) {
            plugin.send(p, "staff-not-allowed", "player", t.getName());
        }
        return ok;
    }

    /** Foto de solo lectura del inventario. Java: cofre con las mismas ranuras. Bedrock: formulario con la lista. */
    private void inspect(Player p, Player t) {
        if (!allowed(p, t)) {
            return;
        }
        log(p, "VER", t, "");
        if (plugin.isBedrock(p)) {
            List<String> lines = new ArrayList<>();
            lines.add("Vida " + Math.round(t.getHealth()) + " · comida " + t.getFoodLevel() + " · nivel " + t.getLevel() + " · " + t.getGameMode().name());
            lines.add(t.getWorld().getName() + " " + t.getLocation().getBlockX() + ", " + t.getLocation().getBlockY() + ", " + t.getLocation().getBlockZ());
            lines.addAll(describe(t.getInventory().getContents()));
            textMenu(p, "Inventario de " + t.getName(), lines, t);
            return;
        }
        View h = new View();
        Inventory inv = Bukkit.createInventory(h, 54, Botanic.MM.deserialize("<dark_gray>Inventario de " + t.getName()));
        h.inv = inv;
        ItemStack[] c = t.getInventory().getContents();
        for (int i = 0; i < 36 && i < c.length; i++) {
            if (!empty(c[i])) {
                inv.setItem(i < 9 ? 27 + i : i - 9, c[i].clone());   // fila de abajo = barra rápida, como en el inventario
            }
        }
        for (int i = 36; i < 41 && i < c.length; i++) {
            if (!empty(c[i])) {
                inv.setItem(45 + (i - 36), c[i].clone());   // botas, pantalones, peto, casco, mano izquierda
            }
        }
        ItemStack info = new ItemStack(Material.PAPER);
        ItemMeta meta = info.getItemMeta();
        meta.displayName(Botanic.MM.deserialize("<!italic><yellow>" + t.getName()));
        meta.lore(List.of(
                Botanic.MM.deserialize("<!italic><gray>Vida " + Math.round(t.getHealth()) + " · comida " + t.getFoodLevel() + " · nivel " + t.getLevel()),
                Botanic.MM.deserialize("<!italic><gray>" + t.getGameMode().name() + " · " + t.getWorld().getName() + " "
                        + t.getLocation().getBlockX() + ", " + t.getLocation().getBlockY() + ", " + t.getLocation().getBlockZ())));
        info.setItemMeta(meta);
        inv.setItem(53, info);
        p.openInventory(inv);
    }

    private void ender(Player p, Player t) {
        if (!p.hasPermission(PERM_ENDER)) {
            plugin.send(p, "no-permission");
            return;
        }
        if (!allowed(p, t)) {
            return;
        }
        log(p, "ENDER", t, "");
        if (plugin.isBedrock(p)) {
            textMenu(p, "Cofre de ender de " + t.getName(), describe(t.getEnderChest().getContents()), t);
            return;
        }
        View h = new View();
        Inventory inv = Bukkit.createInventory(h, 27, Botanic.MM.deserialize("<dark_gray>Ender de " + t.getName()));
        h.inv = inv;
        ItemStack[] c = t.getEnderChest().getContents();
        for (int i = 0; i < 27 && i < c.length; i++) {
            if (!empty(c[i])) {
                inv.setItem(i, c[i].clone());
            }
        }
        p.openInventory(inv);
    }

    private static List<String> describe(ItemStack[] contents) {
        List<String> out = new ArrayList<>();
        for (ItemStack it : contents) {
            if (!empty(it)) {
                String name = it.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
                if (it.hasItemMeta() && it.getItemMeta().hasDisplayName()) {
                    name = Botanic.MM.stripTags(Botanic.MM.serialize(it.getItemMeta().displayName())) + " (" + name + ")";
                }
                out.add(it.getAmount() + " × " + name + (it.getEnchantments().isEmpty() ? "" : " · encantado"));
            }
        }
        if (out.isEmpty()) {
            out.add("Vacío.");
        }
        return out;
    }

    private void textMenu(Player p, String title, List<String> lines, Player t) {
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<gold>" + title;
            }

            @Override
            List<String> text(Player viewer) {
                return lines.size() > 40 ? lines.subList(0, 40) : lines;
            }

            @Override
            List<Button> buttons(Player viewer) {
                List<Button> out = new ArrayList<>();
                out.add(new Button("<aqua>Ir con " + t.getName(), Material.COMPASS, List.of(""), x -> run(x, "ir", t.getName())));
                out.add(new Button((frozen.contains(t.getUniqueId()) ? "<green>Descongelar" : "<aqua>Congelar"), Material.PACKED_ICE, List.of(""),
                        x -> run(x, "congelar", t.getName())));
                if (viewer.hasPermission(PERM_ENDER)) {
                    out.add(new Button("<light_purple>Cofre de ender", Material.ENDER_CHEST, List.of(""), x -> run(x, "ender", t.getName())));
                }
                return out;
            }
        });
    }

    // ---------------------------------------------------------------- congelar

    private void toggleFreeze(Player p, Player t) {
        if (!allowed(p, t)) {
            return;
        }
        UUID id = t.getUniqueId();
        if (frozen.remove(id)) {
            t.getPersistentDataContainer().remove(frozenKey);
            plugin.send(t, "staff-unfrozen");
            plugin.send(p, "staff-unfreeze-done", "player", t.getName());
            log(p, "DESCONGELAR", t, "");
            return;
        }
        frozen.add(id);
        t.getPersistentDataContainer().set(frozenKey, PersistentDataType.BYTE, (byte) 1);
        t.showTitle(Title.title(plugin.text("staff-frozen-title"), plugin.text("staff-frozen-subtitle")));
        plugin.send(t, "staff-frozen");
        plugin.send(p, "staff-freeze-done", "player", t.getName());
        log(p, "CONGELAR", t, "");
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (!frozen.contains(e.getPlayer().getUniqueId())) {
            return;
        }
        Location from = e.getFrom();
        Location to = e.getTo();
        if (!StaffRules.frozenMoveAllowed(from.getBlockX(), from.getBlockY(), from.getBlockZ(), to.getBlockX(), to.getBlockY(), to.getBlockZ())) {
            Location back = from.clone();
            back.setYaw(to.getYaw());
            back.setPitch(to.getPitch());
            e.setTo(back);
        }
    }

    // ---------------------------------------------------------------- vanish

    private void toggleVanish(Player p) {
        if (!vanished.remove(p.getUniqueId())) {
            vanished.add(p.getUniqueId());
        }
        refreshVanish();
        if (active.contains(p.getUniqueId())) {
            updateVanishTool(p);
        }
        plugin.send(p, vanished.contains(p.getUniqueId()) ? "staff-vanish-on" : "staff-vanish-off");
    }

    /** Quien no es del staff no ve a los invisibles; el staff se ve entre sí. */
    private void refreshVanish() {
        Collection<? extends Player> online = Bukkit.getOnlinePlayers();
        for (Player viewer : online) {
            boolean staff = viewer.hasPermission(PERM);
            for (Player other : online) {
                if (viewer.equals(other)) {
                    continue;
                }
                if (vanished.contains(other.getUniqueId()) && !staff) {
                    viewer.hidePlayer(plugin, other);
                } else {
                    viewer.showPlayer(plugin, other);
                }
            }
        }
    }

    // ---------------------------------------------------------------- límites del modo y del congelado

    private boolean restricted(Entity e) {
        return e instanceof Player p && (active.contains(p.getUniqueId()) || frozen.contains(p.getUniqueId()));
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (restricted(e.getPlayer())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (restricted(e.getPlayer())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent e) {
        if (restricted(e.getPlayer())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent e) {
        if (restricted(e.getEntity())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onSwap(PlayerSwapHandItemsEvent e) {
        if (active.contains(e.getPlayer().getUniqueId())) {
            e.setCancelled(true);
        }
    }

    /** En el modo no se mueve nada de ningún inventario (los menús del plugin siguen funcionando: tienen su propio manejo). */
    @EventHandler(priority = EventPriority.LOW)
    public void onClick(InventoryClickEvent e) {
        if (e.getInventory().getHolder(false) instanceof View || active.contains(e.getWhoClicked().getUniqueId())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder(false) instanceof View || active.contains(e.getWhoClicked().getUniqueId())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (restricted(e.getEntity())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        Entity d = e.getDamager();
        if (d instanceof Projectile pr && pr.getShooter() instanceof Entity s) {
            d = s;
        }
        if (restricted(d)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onTarget(EntityTargetLivingEntityEvent e) {
        if (e.getTarget() instanceof Player p && active.contains(p.getUniqueId())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onFood(FoodLevelChangeEvent e) {
        if (restricted(e.getEntity()) && e.getFoodLevel() < e.getEntity().getFoodLevel()) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        Player p = e.getPlayer();
        String root = CombatFilter.root(e.getMessage());
        if (frozen.contains(p.getUniqueId()) && !cfg().getStringList("congelado.comandos-permitidos").contains(root)) {
            e.setCancelled(true);
            plugin.send(p, "staff-frozen");
        } else if (active.contains(p.getUniqueId()) && new CombatFilter(cfg().getStringList("comandos-bloqueados")).blocked(e.getMessage())) {
            e.setCancelled(true);
            plugin.send(p, "staff-command-blocked");
        }
    }

    // ---------------------------------------------------------------- entrar y salir del servidor

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        PersistentDataContainer pdc = p.getPersistentDataContainer();
        if (pdc.has(savedKey, PersistentDataType.BYTE_ARRAY)) {
            restore(p, "reconexion");   // se cayó el servidor estando en el modo
        } else {
            // por si una herramienta quedó suelta en su inventario
            ItemStack[] c = p.getInventory().getContents();
            for (int i = 0; i < c.length; i++) {
                if (isTool(c[i])) {
                    p.getInventory().setItem(i, null);
                }
            }
        }
        if (pdc.has(frozenKey, PersistentDataType.BYTE)) {
            frozen.add(p.getUniqueId());
            plugin.send(p, "staff-frozen");
            alert("staff-alert-frozen-back", p.getName());
        }
        refreshVanish();
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        if (active.contains(p.getUniqueId())) {
            exit(p, "desconexion");
        }
        if (frozen.remove(p.getUniqueId())) {
            alert("staff-alert-frozen-left", p.getName());
            log(p, "SALIO_CONGELADO", p, "");
        }
    }

    private void alert(String key, String name) {
        for (Player o : Bukkit.getOnlinePlayers()) {
            if (o.hasPermission(PERM)) {
                plugin.send(o, key, "player", name);
            }
        }
        plugin.getLogger().info("[staff] " + key + " " + name);
    }

    // ---------------------------------------------------------------- registro

    private void log(Player staff, String action, Player target, String detail) {
        AsyncDb db = plugin.dataLayer() == null ? null : plugin.dataLayer().db();
        plugin.getLogger().info("[staff] " + staff.getName() + " " + action + (target == null ? "" : " " + target.getName()) + (detail.isEmpty() ? "" : " " + detail));
        if (db == null) {
            return;
        }
        UUID sid = staff.getUniqueId();
        String sname = staff.getName();
        UUID tid = target == null ? null : target.getUniqueId();
        String tname = target == null ? null : target.getName();
        long now = System.currentTimeMillis();
        db.onMain(db.query(c -> {
            StaffStore.log(c, sid, sname, action, tid, tname, detail, now);
            return Boolean.TRUE;
        }), ok -> { }, "registro del staff");
    }

    private void history(CommandSender s, String name) {
        AsyncDb db = plugin.dataLayer() == null ? null : plugin.dataLayer().db();
        if (db == null) {
            plugin.send(s, "staff-no-db");
            return;
        }
        int limit = cfg().getInt("registro-lineas", 15);
        db.onMain(db.query(c -> StaffStore.recent(c, name, limit)), list -> {
            if (list.isEmpty()) {
                plugin.send(s, "staff-log-empty");
                return;
            }
            plugin.send(s, "staff-log-header", "player", name == null ? "todos" : name);
            for (StaffStore.Action a : list) {
                s.sendMessage(Botanic.MM.deserialize("<dark_gray>" + TIME.format(Instant.ofEpochMilli(a.at())) + " <white>" + Botanic.MM.escapeTags(a.staff())
                        + " <yellow>" + a.action() + (a.target() == null ? "" : " <white>" + Botanic.MM.escapeTags(a.target()))
                        + (a.detail().isEmpty() ? "" : " <gray>" + Botanic.MM.escapeTags(a.detail()))));
            }
        }, "registro del staff");
    }

    // ---------------------------------------------------------------- comando

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] args) {
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        if (sub.equals("registro")) {
            history(s, args.length >= 2 ? args[1] : null);
            return true;
        }
        if (!(s instanceof Player p)) {
            plugin.send(s, "only-players");
            return true;
        }
        if (!cfg().getBoolean("activado", true)) {
            plugin.send(p, "staff-off-config");
            return true;
        }
        switch (sub) {
            case "" -> {
                if (active.contains(p.getUniqueId())) {
                    exit(p, "comando");
                } else {
                    enter(p);
                }
            }
            case "vanish", "invisible" -> toggleVanish(p);
            case "ir", "tp", "ver", "inspeccionar", "congelar", "freeze", "ender" -> {
                String action = switch (sub) {
                    case "tp" -> "ir";
                    case "inspeccionar" -> "ver";
                    case "freeze" -> "congelar";
                    default -> sub;
                };
                if (args.length < 2) {
                    pick(p, "Elegir jugador", action, 0);
                } else {
                    run(p, action, args[1]);
                }
            }
            case "azar" -> random(p);
            default -> plugin.send(p, "staff-usage");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] args) {
        if (args.length == 1) {
            String a = args[0].toLowerCase(Locale.ROOT);
            return List.of("ir", "ver", "congelar", "ender", "azar", "vanish", "registro").stream().filter(o -> o.startsWith(a)).toList();
        }
        if (args.length == 2 && !args[0].equalsIgnoreCase("vanish") && !args[0].equalsIgnoreCase("azar")) {
            String a = args[1].toLowerCase(Locale.ROOT);
            return Bukkit.getOnlinePlayers().stream().map(Player::getName).filter(n -> n.toLowerCase(Locale.ROOT).startsWith(a)).toList();
        }
        return List.of();
    }
}
