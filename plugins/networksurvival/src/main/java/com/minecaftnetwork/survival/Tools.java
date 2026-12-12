package com.minecaftnetwork.survival;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Container;
import org.bukkit.block.data.Ageable;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Botanic Economy: herramientas especiales que se compran con /herramientas.
 *
 * <ul>
 *   <li>martillo (pico de hierro): pica 3 de ancho y 2 de alto de piedra y minerales naturales (herramientas.martillo.ancho
 *   y alto); la Fortuna solo cuenta en el bloque que picas (fortuna-en-area);</li>
 *   <li>pala (pala de hierro): excava 3x3 de tierra, arena y grava;</li>
 *   <li>hacha (hacha de hierro): tala el árbol entero (solo árboles con hojas naturales);</li>
 *   <li>azada (azada de hierro): clic derecho a un cultivo maduro cosecha 3x3 y vuelve a plantar;</li>
 *   <li>varita (vara de blaze): clic derecho a un cofre o barril vende lo que se compra en el Mercado (usos limitados).</li>
 * </ul>
 *
 * <p>Cada bloque extra se rompe con {@code Player#breakBlock}: pasa por GriefPrevention, CoreProtect y el resto de
 * protecciones como si lo rompiera el jugador, y gasta la herramienta. En el pueblo, la mina pública y las mazmorras
 * funcionan como herramientas normales (sin el efecto en área), para no vaciar la mina de golpe.
 */
final class Tools implements Listener, TabExecutor {

    static final List<String> IDS = List.of("martillo", "pala", "hacha", "azada", "varita");
    static final int MAX_LEVEL = 3;

    private static final Set<Material> STONE = materials(
            "stone", "cobblestone", "deepslate", "cobbled_deepslate", "granite", "diorite", "andesite", "tuff", "calcite",
            "dripstone_block", "netherrack", "basalt", "smooth_basalt", "blackstone", "end_stone", "sandstone", "red_sandstone",
            "coal_ore", "deepslate_coal_ore", "iron_ore", "deepslate_iron_ore", "copper_ore", "deepslate_copper_ore",
            "gold_ore", "deepslate_gold_ore", "redstone_ore", "deepslate_redstone_ore", "lapis_ore", "deepslate_lapis_ore",
            "diamond_ore", "deepslate_diamond_ore", "emerald_ore", "deepslate_emerald_ore", "nether_gold_ore", "nether_quartz_ore");
    private static final Set<Material> SOIL = materials(
            "dirt", "grass_block", "coarse_dirt", "rooted_dirt", "podzol", "mycelium", "sand", "red_sand", "gravel", "clay",
            "soul_sand", "soul_soil", "snow_block", "mud");
    private static final Set<Material> CROPS = materials("wheat", "carrots", "potatoes", "beetroots", "nether_wart");
    private static final Set<Material> TREE_TOPS = materials("nether_wart_block", "warped_wart_block", "shroomlight");

    private final NetworkSurvival plugin;
    private final NamespacedKey toolKey;
    private final NamespacedKey usesKey;
    private final NamespacedKey levelKey;
    private final Set<UUID> busy = new HashSet<>();
    /** Lo que debe soltar cada bloque del área del martillo sin Fortuna (se aplica en BlockDropItemEvent). */
    private final Map<Location, java.util.Collection<ItemStack>> plainDrops = new HashMap<>();

    Tools(NetworkSurvival plugin) {
        this.plugin = plugin;
        this.toolKey = new NamespacedKey(plugin, "tool");
        this.usesKey = new NamespacedKey(plugin, "tool_uses");
        this.levelKey = new NamespacedKey(plugin, "tool_level");
    }

    private static Set<Material> materials(String... names) {
        Set<Material> out = EnumSet.noneOf(Material.class);
        for (String n : names) {
            Material m = Material.matchMaterial(n);
            if (m != null) {
                out.add(m);
            }
        }
        return out;
    }

    /** Material de la herramienta por nivel: I hierro, II diamante, III netherita. */
    static Material base(String id, int level) {
        String tier = level >= 3 ? "netherite" : level == 2 ? "diamond" : "iron";
        String kind = switch (id) {
            case "martillo" -> "pickaxe";
            case "pala" -> "shovel";
            case "hacha" -> "axe";
            case "azada" -> "hoe";
            default -> null;
        };
        return kind == null ? Material.BLAZE_ROD : Material.valueOf((tier + "_" + kind).toUpperCase(java.util.Locale.ROOT));
    }

    static String roman(int level) {
        return switch (level) {
            case 2 -> "II";
            case 3 -> "III";
            default -> "I";
        };
    }

    int levelOf(ItemStack it) {
        if (it == null || !it.hasItemMeta()) {
            return 1;
        }
        return it.getItemMeta().getPersistentDataContainer().getOrDefault(levelKey, PersistentDataType.INTEGER, 1);
    }

    private ConfigurationSection cfg(String id) {
        return plugin.getConfig().getConfigurationSection("herramientas." + id);
    }

    boolean enabled(String id) {
        ConfigurationSection c = cfg(id);
        return c != null && c.getBoolean("activado", true);
    }

    double price(String id) {
        ConfigurationSection c = cfg(id);
        return c == null ? 0 : c.getDouble("precio", 0);
    }

    String name(String id) {
        ConfigurationSection c = cfg(id);
        return c == null ? id : c.getString("nombre", id);
    }

    List<String> description(String id) {
        ConfigurationSection c = cfg(id);
        return c == null ? List.of() : c.getStringList("descripcion");
    }

    List<String> available() {
        List<String> out = new ArrayList<>();
        for (String id : IDS) {
            if (enabled(id)) {
                out.add(id);
            }
        }
        return out;
    }

    String idOf(ItemStack it) {
        if (it == null || it.getType().isAir() || !it.hasItemMeta()) {
            return null;
        }
        return it.getItemMeta().getPersistentDataContainer().get(toolKey, PersistentDataType.STRING);
    }

    ItemStack create(String id) {
        ItemStack it = new ItemStack(base(id, 1));
        ItemMeta meta = it.getItemMeta();
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        pdc.set(toolKey, PersistentDataType.STRING, id);
        pdc.set(levelKey, PersistentDataType.INTEGER, 1);
        int uses = id.equals("varita") ? Math.max(1, cfg(id).getInt("usos", 50)) : 0;
        if (uses > 0) {
            pdc.set(usesKey, PersistentDataType.INTEGER, uses);
        }
        decorate(meta, id, 1, uses);
        it.setItemMeta(meta);
        return it;
    }

    private void decorate(ItemMeta meta, String id, int level, int uses) {
        String title = name(id) + (id.equals("varita") ? "" : " " + roman(level));
        meta.displayName(Botanic.MM.deserialize(title).decoration(TextDecoration.ITALIC, false));
        meta.lore(lore(id, uses, level));
        Items.model(meta, id);
    }

    private List<Component> lore(String id, int uses, int level) {
        List<Component> l = new ArrayList<>();
        for (String line : description(id)) {
            l.add(Botanic.MM.deserialize("<gray>" + line).decoration(TextDecoration.ITALIC, false));
        }
        l.add(Component.empty());
        if (uses > 0) {
            l.add(Botanic.MM.deserialize("<gray>Usos restantes: <white>" + uses).decoration(TextDecoration.ITALIC, false));
        }
        if (!id.equals("varita")) {
            String tier = switch (level) {
                case 1 -> "<white>Hierro";
                case 2 -> "<aqua>Diamante";
                default -> "<dark_purple>Netherita";
            };
            l.add(Botanic.MM.deserialize("<gray>Nivel <white>" + roman(level) + "</white> <dark_gray>·</dark_gray> " + tier)
                    .decoration(TextDecoration.ITALIC, false));
            l.add(Botanic.MM.deserialize(level < MAX_LEVEL
                    ? "<dark_gray>Súbela con el Maestro forjador (/mejorar)"
                    : "<gold>★ Nivel máximo").decoration(TextDecoration.ITALIC, false));
        }
        l.add(Botanic.MM.deserialize("<dark_green>❀ Botanic Network").decoration(TextDecoration.ITALIC, false));
        return l;
    }

    /** La misma herramienta en otro nivel: cambia el material y pone los encantamientos de mejoras.&lt;id&gt;.nivel-N. */
    ItemStack withLevel(ItemStack old, String id, int level) {
        ItemStack it = old.withType(base(id, level));
        ItemMeta meta = it.getItemMeta();
        if (meta instanceof org.bukkit.inventory.meta.Damageable d) {
            d.setDamage(0);   // la mejora la deja como nueva
        }
        for (String e : plugin.getConfig().getStringList("mejoras." + id + ".nivel-" + level + ".encantamientos")) {
            String[] parts = e.trim().split(" ");
            org.bukkit.enchantments.Enchantment ench = org.bukkit.Registry.ENCHANTMENT.get(
                    NamespacedKey.minecraft(parts[0].toLowerCase(java.util.Locale.ROOT)));
            int lvl = parts.length > 1 ? Integer.parseInt(parts[1]) : 1;
            if (ench != null && meta.getEnchantLevel(ench) < lvl) {
                meta.addEnchant(ench, lvl, true);
            }
        }
        meta.removeEnchant(org.bukkit.enchantments.Enchantment.MENDING);   // T2.5: sin Reparación; se arregla con /reparar
        meta.getPersistentDataContainer().set(levelKey, PersistentDataType.INTEGER, level);
        decorate(meta, id, level, 0);
        it.setItemMeta(meta);
        return it;
    }

    /** Varita de venta con más usos. */
    ItemStack recharge(ItemStack wand, int add) {
        ItemStack it = wand.clone();
        ItemMeta meta = it.getItemMeta();
        int uses = meta.getPersistentDataContainer().getOrDefault(usesKey, PersistentDataType.INTEGER, 0) + Math.max(1, add);
        meta.getPersistentDataContainer().set(usesKey, PersistentDataType.INTEGER, uses);
        decorate(meta, "varita", 1, uses);
        it.setItemMeta(meta);
        return it;
    }

    /** En el pueblo (y su mina) y en las mazmorras no hay efecto en área. */
    private boolean blockedHere(Location l) {
        Village.Placed v = plugin.placedVillage();
        if (v != null && v.contains(l)) {
            return true;
        }
        return plugin.dungeons() != null && plugin.dungeons().isDungeonWorld(l.getWorld());
    }

    private boolean holds(Player p, String id) {
        return id.equals(idOf(p.getInventory().getItemInMainHand()));
    }

    // ---------------------------------------------------------------- romper en área / árbol

    private static final List<String> DEFAULT_BLACKLIST = List.of("BEDROCK", "SPAWNER", "TRIAL_SPAWNER", "LODESTONE",
            "END_PORTAL_FRAME", "REINFORCED_DEEPSLATE", "CHEST", "TRAPPED_CHEST", "BARREL", "SHULKER_BOX");

    private java.util.Set<String> areaBlacklist() {
        String path = "herramientas.bloques-prohibidos-area";
        return ToolRules.blacklist(plugin.getConfig().isList(path) ? plugin.getConfig().getStringList(path) : DEFAULT_BLACKLIST);
    }

    /** ¿Está rompiendo los bloques extra de un golpe de área? (T2.4: una sola tirada de esencia por golpe). */
    boolean areaBreaking(java.util.UUID id) {
        return busy.contains(id);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Player p = e.getPlayer();
        if (busy.contains(p.getUniqueId())) {
            return;
        }
        String id = idOf(p.getInventory().getItemInMainHand());
        if (id == null || !enabled(id) || p.isSneaking() || blockedHere(e.getBlock().getLocation())) {
            return;   // agachado: rompe un solo bloque, como una herramienta normal
        }
        Block b = e.getBlock();
        List<Block> extra = switch (id) {
            case "martillo" -> STONE.contains(b.getType()) ? area(p, b, STONE, plugin.getConfig().getInt("herramientas.martillo.ancho", 3),
                    plugin.getConfig().getInt("herramientas.martillo.alto", 2)) : List.of();
            case "pala" -> SOIL.contains(b.getType()) ? area(p, b, SOIL, 3, 3) : List.of();
            case "hacha" -> tree(b);
            default -> List.of();
        };
        if (extra.isEmpty()) {
            return;
        }
        // se rompen en el siguiente tick, cuando el bloque central ya no está
        Bukkit.getScheduler().runTask(plugin, () -> breakAll(p, id, extra));
    }

    private void breakAll(Player p, String id, List<Block> blocks) {
        if (!p.isOnline()) {
            return;
        }
        busy.add(p.getUniqueId());
        try {
            for (Block x : blocks) {
                if (!holds(p, id)) {
                    break;   // se rompió o cambió de herramienta
                }
                if (x.getType().isAir() || blockedHere(x.getLocation()) || !ToolRules.areaMayBreak(x.getType().name(), areaBlacklist())) {
                    continue;   // T2.5: la lista negra nunca se rompe en área (y cada bloque pasa por las protecciones)
                }
                ItemStack plain = "martillo".equals(id) ? withoutFortune(p.getInventory().getItemInMainHand()) : null;
                if (plain != null) {
                    plainDrops.put(x.getLocation(), x.getDrops(plain, p));
                }
                p.breakBlock(x);
                plainDrops.remove(x.getLocation());
            }
        } finally {
            busy.remove(p.getUniqueId());
            plainDrops.clear();
        }
    }

    /** Copia del martillo sin Fortuna, o null si no la tiene o si la config deja la Fortuna en toda el área. */
    private ItemStack withoutFortune(ItemStack tool) {
        if (plugin.getConfig().getBoolean("herramientas.martillo.fortuna-en-area", false) || tool == null
                || !tool.containsEnchantment(org.bukkit.enchantments.Enchantment.FORTUNE)) {
            return null;
        }
        ItemStack copy = tool.clone();
        copy.removeEnchantment(org.bukkit.enchantments.Enchantment.FORTUNE);
        return copy;
    }

    /** Los bloques del área del martillo sueltan lo mismo que sin Fortuna (el bloque picado sí la usa). */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onAreaDrop(org.bukkit.event.block.BlockDropItemEvent e) {
        if (plainDrops.isEmpty()) {
            return;
        }
        java.util.Collection<ItemStack> want = plainDrops.remove(e.getBlock().getLocation());
        if (want == null) {
            return;
        }
        java.util.Iterator<ItemStack> it = want.iterator();
        for (java.util.ListIterator<org.bukkit.entity.Item> li = e.getItems().listIterator(); li.hasNext(); ) {
            org.bukkit.entity.Item item = li.next();
            if (it.hasNext()) {
                item.setItemStack(it.next());
            } else {
                li.remove();
            }
        }
        while (it.hasNext()) {
            e.getBlock().getWorld().dropItemNaturally(e.getBlock().getLocation().add(0.5, 0.5, 0.5), it.next());
        }
    }

    /**
     * Área de width × height alrededor del bloque picado. En una pared: columnas de lado a lado y filas hacia arriba.
     * En el suelo o el techo: columnas de lado a lado y filas hacia donde mira el jugador.
     */
    private List<Block> area(Player p, Block center, Set<Material> allowed, int width, int height) {
        BlockFace face = p.getTargetBlockFace(6);
        if (face == null) {
            float pitch = p.getLocation().getPitch();
            face = Math.abs(pitch) > 50 ? BlockFace.UP : p.getFacing();
        }
        BlockFace look = p.getFacing();
        int fx = look.getModX();
        int fz = look.getModZ();
        List<Block> out = new ArrayList<>();
        for (int[] o : ToolRules.areaOffsets(width, height)) {
            int a = o[0];
            int c = o[1];
            Block x = switch (face) {
                case UP, DOWN -> center.getRelative(-fz * a + fx * c, 0, fx * a + fz * c);
                case NORTH, SOUTH -> center.getRelative(a, c, 0);
                default -> center.getRelative(0, c, a);
            };
            if (allowed.contains(x.getType())) {
                out.add(x);
            }
        }
        return out;
    }

    private static boolean isLog(Material m) {
        String n = m.name();
        return !n.startsWith("STRIPPED_") && (n.endsWith("_LOG") || n.endsWith("_STEM"));
    }

    private static boolean isNaturalTop(Block b) {
        BlockData d = b.getBlockData();
        return (d instanceof Leaves l && !l.isPersistent()) || TREE_TOPS.contains(b.getType());
    }

    /** Troncos unidos al bloque roto (hasta hacha.max-troncos), solo si el árbol tiene hojas naturales. */
    private List<Block> tree(Block start) {
        if (!isLog(start.getType())) {
            return List.of();
        }
        int max = Math.max(1, plugin.getConfig().getInt("herramientas.hacha.max-troncos", 64));
        Material kind = start.getType();
        Set<Block> seen = new HashSet<>();
        Deque<Block> queue = new ArrayDeque<>();
        List<Block> logs = new ArrayList<>();
        boolean leaves = false;
        queue.add(start);
        seen.add(start);
        while (!queue.isEmpty() && logs.size() < max) {
            Block cur = queue.poll();
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = 0; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        Block n = cur.getRelative(dx, dy, dz);
                        if (!seen.add(n)) {
                            continue;
                        }
                        if (n.getType() == kind) {
                            logs.add(n);
                            queue.add(n);
                        } else if (!leaves && isNaturalTop(n)) {
                            leaves = true;
                        }
                    }
                }
            }
        }
        if (!leaves) {
            return List.of();   // sin hojas naturales: probablemente una construcción, no un árbol
        }
        logs.sort(Comparator.comparingInt(Block::getY));
        return logs;
    }

    // ---------------------------------------------------------------- azada y varita (clic derecho)

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onUse(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND || e.getClickedBlock() == null) {
            return;
        }
        Player p = e.getPlayer();
        String id = idOf(p.getInventory().getItemInMainHand());
        if (id == null || !enabled(id)) {
            return;
        }
        Block b = e.getClickedBlock();
        if (id.equals("azada") && isRipe(b) && !blockedHere(b.getLocation())) {
            e.setCancelled(true);
            harvest(p, b);
        } else if (id.equals("varita") && b.getState() instanceof Container c) {
            e.setCancelled(true);
            sellContainer(p, c.getInventory());
        }
    }

    private static boolean isRipe(Block b) {
        return CROPS.contains(b.getType()) && b.getBlockData() instanceof Ageable a && a.getAge() >= a.getMaximumAge();
    }

    private void harvest(Player p, Block center) {
        Map<Block, Material> ripe = new LinkedHashMap<>();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                Block x = center.getRelative(dx, 0, dz);
                if (isRipe(x) && !blockedHere(x.getLocation())) {
                    ripe.put(x, x.getType());
                }
            }
        }
        busy.add(p.getUniqueId());
        int done = 0;
        try {
            for (Map.Entry<Block, Material> r : ripe.entrySet()) {
                Block x = r.getKey();
                if (!p.breakBlock(x)) {
                    continue;   // protegido
                }
                done++;
                Material below = x.getRelative(BlockFace.DOWN).getType();
                boolean soil = r.getValue() == Material.NETHER_WART ? below == Material.SOUL_SAND : below == Material.FARMLAND;
                if (x.getType().isAir() && soil) {
                    x.setType(r.getValue());   // vuelve a plantar (edad 0)
                }
            }
        } finally {
            busy.remove(p.getUniqueId());
        }
        if (done > 0) {
            p.getInventory().getItemInMainHand().damage(1, p);
        }
    }

    private void sellContainer(Player p, Inventory inv) {
        ItemStack wand = p.getInventory().getItemInMainHand();
        ItemMeta meta = wand.getItemMeta();
        int uses = meta.getPersistentDataContainer().getOrDefault(usesKey, PersistentDataType.INTEGER, 1);
        double[] got = plugin.shop().sellFrom(p, inv, "varita");
        if (got[1] <= 0) {
            plugin.send(p, "wand-nothing");
            return;
        }
        uses--;
        plugin.send(p, "wand-sold", "amount", String.valueOf((int) got[1]), "price", plugin.shop().money(got[0]),
                "uses", String.valueOf(Math.max(0, uses)));
        p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
        if (uses <= 0) {
            p.getInventory().setItemInMainHand(null);
            plugin.send(p, "wand-broken");
            p.playSound(p.getLocation(), Sound.ENTITY_ITEM_BREAK, 1f, 1f);
            return;
        }
        meta.getPersistentDataContainer().set(usesKey, PersistentDataType.INTEGER, uses);
        meta.lore(lore("varita", uses, 1));
        wand.setItemMeta(meta);
    }

    // ---------------------------------------------------------------- tienda de herramientas

    void buy(Player p, String id) {
        if (!enabled(id)) {
            return;
        }
        double price = price(id);
        if (!plugin.shop().withdraw(p, price, "herramienta", id)) {
            plugin.send(p, "shop-no-money", "price", plugin.shop().money(price), "balance", plugin.shop().money(plugin.shop().balance(p)));
            return;
        }
        for (ItemStack rest : p.getInventory().addItem(create(id)).values()) {
            p.getWorld().dropItemNaturally(p.getLocation(), rest);
        }
        plugin.send(p, "tool-bought", "tool", Botanic.MM.stripTags(name(id)), "price", plugin.shop().money(price));
    }

    private static final class Menu implements InventoryHolder {
        final Map<Integer, String> slots = new HashMap<>();
        Inventory inv;

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    void open(Player p) {
        if (plugin.isBedrock(p)) {
            ToolForms.list(plugin, this, p);
            return;
        }
        Menu menu = new Menu();
        menu.inv = Bukkit.createInventory(menu, 27, Botanic.MM.deserialize("<dark_green>Herramientas Botanic"));
        ItemStack pane = new ItemStack(Material.GREEN_STAINED_GLASS_PANE);
        ItemMeta pm = pane.getItemMeta();
        pm.displayName(Component.text(" "));
        pane.setItemMeta(pm);
        for (int i = 0; i < 27; i++) {
            menu.inv.setItem(i, pane);
        }
        int[] slots = {11, 12, 13, 14, 15};
        int k = 0;
        for (String id : available()) {
            ItemStack it = create(id);
            ItemMeta meta = it.getItemMeta();
            List<Component> l = new ArrayList<>(meta.lore() == null ? List.of() : meta.lore());
            l.add(Component.empty());
            l.add(Botanic.MM.deserialize("<gray>Precio: <gold>" + plugin.shop().money(price(id)) + "</gold> <dark_gray>(clic para comprar)")
                    .decoration(TextDecoration.ITALIC, false));
            meta.lore(l);
            it.setItemMeta(meta);
            menu.inv.setItem(slots[k], it);
            menu.slots.put(slots[k], id);
            if (++k >= slots.length) {
                break;
            }
        }
        ItemStack info = new ItemStack(Material.GOLD_INGOT);
        ItemMeta im = info.getItemMeta();
        im.displayName(Botanic.MM.deserialize("<gold>Tu dinero: " + plugin.shop().money(plugin.shop().balance(p))).decoration(TextDecoration.ITALIC, false));
        im.lore(List.of(Botanic.MM.deserialize("<gray>En el pueblo, la mina pública y las").decoration(TextDecoration.ITALIC, false),
                Botanic.MM.deserialize("<gray>mazmorras rompen de uno en uno.").decoration(TextDecoration.ITALIC, false),
                Botanic.MM.deserialize("<dark_gray>Agáchate para romper un solo bloque.").decoration(TextDecoration.ITALIC, false)));
        info.setItemMeta(im);
        menu.inv.setItem(22, info);
        p.openInventory(menu.inv);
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
        String id = menu.slots.get(e.getRawSlot());
        if (id != null) {
            buy(p, id);
            Bukkit.getScheduler().runTask(plugin, () -> open(p));
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder(false) instanceof Menu) {
            e.setCancelled(true);
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            plugin.send(sender, "only-players");
            return true;
        }
        open(p);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return List.of();
    }
}
