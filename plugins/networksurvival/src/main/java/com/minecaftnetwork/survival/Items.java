package com.minecaftnetwork.survival;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.inventory.PrepareSmithingEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.components.CustomModelDataComponent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Botanic Items: lo que se farmea para mejorar.
 *
 * <ul>
 *   <li>Esencias: salen al azar al picar minerales, talar, excavar, cosechar, pescar y cazar (no de generadores ni de
 *       bloques puestos por jugadores). Fragmentos de estrella: premio de jefes y mazmorras.</li>
 *   <li>/mejorar: sube de nivel la herramienta Botanic que tienes en la mano (II = diamante encantado,
 *       III = netherita con más encantamientos) o recarga la varita de venta.</li>
 *   <li>/accesorios: amuletos que se fabrican con esencias y dinero. Llevados en el inventario dan un efecto
 *       (hasta accesorios.maximo-activos a la vez).</li>
 * </ul>
 *
 * <p>Los objetos llevan un "custom model data" (botanic:&lt;id&gt;): con el paquete de recursos se ven con textura
 * propia; sin él, como el objeto normal. No sirven para fabricar ni en la mesa de herrería.
 */
final class Items implements Listener, TabExecutor {

    static final List<String> ESSENCES = List.of("piedra", "bosque", "cosecha", "mar", "sombra", "polvo", "estrella");
    static final Material ESSENCE_BASE = Material.AMETHYST_SHARD;
    static final Material ACCESSORY_BASE = Material.ECHO_SHARD;

    private final NetworkSurvival plugin;
    private final NamespacedKey essenceKey;
    private final NamespacedKey accessoryKey;
    private final NamespacedKey healthKey;
    private final NamespacedKey luckKey;
    private BukkitTask task;

    Items(NetworkSurvival plugin) {
        this.plugin = plugin;
        this.essenceKey = new NamespacedKey(plugin, "essence");
        this.accessoryKey = new NamespacedKey(plugin, "accessory");
        this.healthKey = new NamespacedKey(plugin, "accessory_health");
        this.luckKey = new NamespacedKey(plugin, "accessory_luck");
    }

    void start() {
        stop();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tickAccessories, 40L, 40L);
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    // ---------------------------------------------------------------- utilidades de objetos

    static void model(ItemMeta meta, String id) {
        CustomModelDataComponent c = meta.getCustomModelDataComponent();
        c.setStrings(List.of("botanic:" + id));
        meta.setCustomModelDataComponent(c);
    }

    private static Component line(String mini) {
        return Botanic.MM.deserialize(mini).decoration(TextDecoration.ITALIC, false);
    }

    String essenceName(String id) {
        return plugin.getConfig().getString("esencias.tipos." + id + ".nombre", id);
    }

    ItemStack essence(String id, int amount) {
        ItemStack it = new ItemStack(ESSENCE_BASE, Math.max(1, amount));
        ItemMeta meta = it.getItemMeta();
        meta.displayName(line(essenceName(id)));
        List<Component> lore = new ArrayList<>();
        for (String l : plugin.getConfig().getStringList("esencias.tipos." + id + ".descripcion")) {
            lore.add(line("<gray>" + l));
        }
        lore.add(Component.empty());
        lore.add(line("<dark_gray>Úsala con el Maestro forjador o el Joyero."));
        meta.lore(lore);
        meta.getPersistentDataContainer().set(essenceKey, PersistentDataType.STRING, id);
        meta.setEnchantmentGlintOverride(true);
        model(meta, "esencia_" + id);
        it.setItemMeta(meta);
        return it;
    }

    String essenceOf(ItemStack it) {
        if (it == null || it.getType() != ESSENCE_BASE || !it.hasItemMeta()) {
            return null;
        }
        return it.getItemMeta().getPersistentDataContainer().get(essenceKey, PersistentDataType.STRING);
    }

    String accessoryOf(ItemStack it) {
        if (it == null || it.getType() != ACCESSORY_BASE || !it.hasItemMeta()) {
            return null;
        }
        return it.getItemMeta().getPersistentDataContainer().get(accessoryKey, PersistentDataType.STRING);
    }

    void give(Player p, ItemStack it) {
        for (ItemStack rest : p.getInventory().addItem(it).values()) {
            p.getWorld().dropItemNaturally(p.getLocation(), rest);
        }
    }

    /** T2.4: con MariaDB las esencias son virtuales; si no, siguen siendo objetos como antes. */
    private EssenceWallet wallet() {
        EssenceWallet w = plugin.essences();
        return w != null && w.available() ? w : null;
    }

    void giveEssence(Player p, String id, int amount) {
        giveEssence(p, id, amount, "PREMIO");
    }

    /** Las estrellas de premios respetan el tope semanal. Devuelve cuántas se dieron. */
    int giveEssence(Player p, String id, int amount, String reason) {
        if (amount <= 0 || !ESSENCES.contains(id)) {
            return 0;
        }
        EssenceWallet w = wallet();
        if (w == null) {
            give(p, essence(id, amount));
            return amount;
        }
        int n = id.equals("estrella") ? w.addStars(p, amount, reason) : w.add(p, id, amount, reason);
        if (n > 0) {
            p.sendActionBar(Botanic.MM.deserialize("<light_purple>✦ +" + n + " " + Botanic.MM.stripTags(essenceName(id))));
        }
        return n;
    }

    int count(Player p, String essence) {
        EssenceWallet w = wallet();
        if (w != null && w.loaded(p)) {
            return w.get(p, essence);
        }
        int n = 0;
        for (ItemStack it : p.getInventory().getStorageContents()) {
            if (essence.equals(essenceOf(it))) {
                n += it.getAmount();
            }
        }
        return n;
    }

    private void take(Player p, String essence, int amount) {
        EssenceWallet w = wallet();
        if (w != null && w.loaded(p)) {
            w.take(p, essence, amount, "GASTO");
            return;
        }
        ItemStack[] contents = p.getInventory().getStorageContents();
        for (int i = 0; i < contents.length && amount > 0; i++) {
            if (essence.equals(essenceOf(contents[i]))) {
                int t = Math.min(amount, contents[i].getAmount());
                contents[i].setAmount(contents[i].getAmount() - t);
                if (contents[i].getAmount() <= 0) {
                    contents[i] = null;
                }
                amount -= t;
            }
        }
        p.getInventory().setStorageContents(contents);
    }

    /** Esencias pedidas en una sección {piedra: 16, estrella: 1}. */
    private Map<String, Integer> essencesIn(ConfigurationSection s) {
        Map<String, Integer> out = new LinkedHashMap<>();
        if (s != null) {
            for (String k : s.getKeys(false)) {
                if (ESSENCES.contains(k) && s.getInt(k) > 0) {
                    out.put(k, s.getInt(k));
                }
            }
        }
        return out;
    }

    private String costText(Player p, double money, Map<String, Integer> ess) {
        StringBuilder b = new StringBuilder("<gold>" + plugin.shop().money(money) + "</gold>");
        for (Map.Entry<String, Integer> e : ess.entrySet()) {
            int have = count(p, e.getKey());
            b.append(" <gray>+ ").append(have >= e.getValue() ? "<green>" : "<red>").append(e.getValue()).append(" ")
                    .append(Botanic.MM.stripTags(essenceName(e.getKey()))).append(" <dark_gray>(").append(have).append(")");
        }
        return b.toString();
    }

    /** Dinero de una receta (mejora o accesorio), con el descuento del artesano (T2.6). */
    private double price(Player p, ConfigurationSection c) {
        long cents = EconomyService.cents(c.getDouble("dinero"));
        if (plugin.progress() != null && plugin.progress().isVocation(p, "artesano")) {
            cents = VocationRules.artisanPrice(cents, plugin.getConfig().getInt("profesiones.descuento-artesano", 10));
        }
        return EconomyService.dollars(cents);
    }

    /** Cobra dinero y esencias si alcanza todo. */
    private boolean pay(Player p, double money, Map<String, Integer> ess, String type, String detail) {
        for (Map.Entry<String, Integer> e : ess.entrySet()) {
            if (count(p, e.getKey()) < e.getValue()) {
                plugin.send(p, "items-missing-essence", "essence", Botanic.MM.stripTags(essenceName(e.getKey())),
                        "need", String.valueOf(e.getValue()), "have", String.valueOf(count(p, e.getKey())));
                return false;
            }
        }
        if (money > 0 && !plugin.shop().withdraw(p, money, type, detail)) {
            plugin.send(p, "shop-no-money", "price", plugin.shop().money(money), "balance", plugin.shop().money(plugin.shop().balance(p)));
            return false;
        }
        ess.forEach((k, v) -> take(p, k, v));
        return true;
    }

    // ---------------------------------------------------------------- esencias al farmear

    /** Lo llaman Progress (habilidad que subió) al picar, talar, excavar, cosechar, pescar y cazar. */
    void roll(Player p, String skill, Location at) {
        if (!plugin.getConfig().getBoolean("esencias.activado", true)) {
            return;
        }
        String essence = plugin.getConfig().getString("esencias.por-habilidad." + skill + ".esencia");
        double chance = plugin.getConfig().getDouble("esencias.por-habilidad." + skill + ".probabilidad", 0);
        if (essence == null || chance <= 0) {
            return;
        }
        if (plugin.tools() != null && plugin.tools().areaBreaking(p.getUniqueId())) {
            return;   // T2.4: herramientas de área = una tirada por golpe (la del bloque central), no una por bloque
        }
        // T2.4: Trébol ×2 y el evento de esencias se multiplican, pero nunca pasan del tope (×2)
        chance *= EssenceRules.stack(plugin.getConfig().getDouble("esencias.multiplicador-maximo", 2.0),
                hasAccessory(p, "trebol") ? 2.0 : 1.0, plugin.events().multiplier("esencias")
                        * (plugin.sieges() == null ? 1.0 : plugin.sieges().essenceBonus(p))   // T5.5: premio del asedio
                        * (plugin.boosters() == null ? 1.0 : plugin.boosters().multiplier(BoosterRules.ESSENCE)));   // T6.2: booster (con tope)
        if (ThreadLocalRandom.current().nextDouble() < chance) {
            EssenceWallet w = wallet();
            if (w != null) {
                w.add(p, essence, 1, "HABILIDAD_" + skill.toUpperCase(java.util.Locale.ROOT));
            } else {
                give(p, essence(essence, 1));
            }
            p.sendActionBar(Botanic.MM.deserialize("<light_purple>✦ " + Botanic.MM.stripTags(essenceName(essence))));
            p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.7f, 1.4f);
        }
    }

    // ---------------------------------------------------------------- /mejorar

    private ConfigurationSection upgradeCfg(String tool, int toLevel) {
        String path = tool.equals("varita") ? "mejoras.varita" : "mejoras." + tool + ".nivel-" + toLevel;
        return plugin.getConfig().getConfigurationSection(path);
    }

    private void upgradeInfo(Player p) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        String tool = plugin.tools().idOf(hand);
        if (tool == null) {
            plugin.send(p, "upgrade-hold-tool");
            return;
        }
        int level = plugin.tools().levelOf(hand);
        if (!tool.equals("varita") && level >= Tools.MAX_LEVEL) {
            plugin.send(p, "upgrade-max");
            return;
        }
        ConfigurationSection c = upgradeCfg(tool, level + 1);
        if (c == null) {
            plugin.send(p, "upgrade-max");
            return;
        }
        String what = tool.equals("varita") ? "recargar (+" + c.getInt("usos", 50) + " usos)" : "subir a nivel " + Tools.roman(level + 1);
        if (plugin.isBedrock(p)) {
            ItemForms.confirm(plugin, p, Botanic.MM.stripTags(plugin.tools().name(tool)), what,
                    Botanic.MM.stripTags(costText(p, price(p, c), essencesIn(c.getConfigurationSection("esencias")))),
                    () -> upgrade(p));
            return;
        }
        plugin.send(p, "upgrade-info", "tool", Botanic.MM.stripTags(plugin.tools().name(tool)), "what", what,
                "cost", Botanic.MM.stripTags(costText(p, price(p, c), essencesIn(c.getConfigurationSection("esencias")))));
    }

    void upgrade(Player p) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        String tool = plugin.tools().idOf(hand);
        if (tool == null) {
            plugin.send(p, "upgrade-hold-tool");
            return;
        }
        int level = plugin.tools().levelOf(hand);
        ConfigurationSection c = tool.equals("varita") || level < Tools.MAX_LEVEL ? upgradeCfg(tool, level + 1) : null;
        if (c == null) {
            plugin.send(p, "upgrade-max");
            return;
        }
        if (!pay(p, price(p, c), essencesIn(c.getConfigurationSection("esencias")), "mejora", tool)) {
            return;
        }
        ItemStack result = tool.equals("varita") ? plugin.tools().recharge(hand, c.getInt("usos", 50))
                : plugin.tools().withLevel(hand, tool, level + 1);
        p.getInventory().setItemInMainHand(result);
        if (plugin.forge() != null) {
            plugin.forge().register(p, p.getInventory().getItemInMainHand());   // T2.5: nivel nuevo en tool_registry
        }
        if (!tool.equals("varita") && level + 1 >= 2 && plugin.social() != null) {
            plugin.social().milestone(p, "tool");   // T3.7: hito de mentoría
        }
        p.playSound(p.getLocation(), Sound.BLOCK_SMITHING_TABLE_USE, 1f, 1f);
        plugin.send(p, "upgrade-done", "tool", Botanic.MM.stripTags(plugin.tools().name(tool)),
                "level", tool.equals("varita") ? "recargada" : "nivel " + Tools.roman(level + 1));
    }

    // ---------------------------------------------------------------- accesorios

    List<String> accessoryIds() {
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("accesorios.lista");
        return s == null ? List.of() : List.copyOf(s.getKeys(false));
    }

    private ConfigurationSection accCfg(String id) {
        return plugin.getConfig().getConfigurationSection("accesorios.lista." + id);
    }

    String accessoryName(String id) {
        ConfigurationSection c = accCfg(id);
        return c == null ? id : c.getString("nombre", id);
    }

    ItemStack accessory(String id) {
        ConfigurationSection c = accCfg(id);
        ItemStack it = new ItemStack(ACCESSORY_BASE);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(line(accessoryName(id)));
        List<Component> lore = new ArrayList<>();
        if (c != null) {
            for (String l : c.getStringList("descripcion")) {
                lore.add(line("<gray>" + l));
            }
        }
        lore.add(Component.empty());
        if (plugin.accessorySlots() != null && plugin.accessorySlots().enabled()) {
            lore.add(line("<gray>Ponlo en una ranura de <white>/accesorios</white> para usarlo"));
        } else {
            lore.add(line("<gray>Funciona desde tu inventario <dark_gray>(máx. " + plugin.getConfig().getInt("accesorios.maximo-activos", 3) + " a la vez)"));
        }
        lore.add(line("<dark_green>❀ Botanic Network"));
        meta.lore(lore);
        meta.getPersistentDataContainer().set(accessoryKey, PersistentDataType.STRING, id);
        meta.setEnchantmentGlintOverride(true);
        model(meta, "accesorio_" + id);
        it.setItemMeta(meta);
        return it;
    }

    String accessoryCost(Player p, String id) {
        ConfigurationSection c = accCfg(id);
        return c == null ? "" : costText(p, price(p, c), essencesIn(c.getConfigurationSection("esencias")));
    }

    void craftAccessory(Player p, String id) {
        ConfigurationSection c = accCfg(id);
        if (c == null) {
            return;
        }
        if (!pay(p, price(p, c), essencesIn(c.getConfigurationSection("esencias")), "accesorio", id)) {
            return;
        }
        give(p, accessory(id));
        p.playSound(p.getLocation(), Sound.BLOCK_ENCHANTMENT_TABLE_USE, 1f, 1.2f);
        boolean slotsOn = plugin.accessorySlots() != null && plugin.accessorySlots().enabled();
        plugin.send(p, slotsOn ? "accessory-made-slots" : "accessory-made", "accessory", Botanic.MM.stripTags(accessoryName(id)));
    }

    /**
     * Accesorios que cuentan. Con MariaDB, los de las ranuras de /accesorios (T2.6). Sin ella, el modo viejo:
     * primero la mano izquierda y la barra rápida, luego el resto; sin repetir.
     */
    Set<String> active(Player p) {
        Set<String> out = new LinkedHashSet<>();
        if (plugin.accessorySlots() != null && plugin.accessorySlots().enabled()) {
            for (String id : plugin.accessorySlots().equipped(p)) {
                if (accCfg(id) != null) {
                    out.add(id);
                }
            }
            return out;
        }
        int max = Math.max(0, plugin.getConfig().getInt("accesorios.maximo-activos", 3));
        String off = accessoryOf(p.getInventory().getItemInOffHand());
        if (off != null) {
            out.add(off);
        }
        ItemStack[] storage = p.getInventory().getStorageContents();
        for (int i = 0; i < storage.length && out.size() < max; i++) {
            String a = accessoryOf(storage[i]);
            if (a != null && accCfg(a) != null) {
                out.add(a);
            }
        }
        while (out.size() > max) {
            out.remove(out.iterator().next());
        }
        return out;
    }

    boolean hasAccessory(Player p, String id) {
        return active(p).contains(id);
    }

    private void tickAccessories() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            Set<String> act = active(p);
            boolean health = false;
            boolean luck = false;
            for (String id : act) {
                ConfigurationSection c = accCfg(id);
                if (c == null) {
                    continue;
                }
                for (String e : c.getStringList("efectos")) {
                    String[] parts = e.toLowerCase(Locale.ROOT).split(" ");
                    switch (parts[0]) {
                        case "vida" -> health = true;
                        case "suerte" -> luck = true;
                        default -> {
                            // T4.6: en la zona del KOTH no funcionan los accesorios de movimiento
                            boolean movement = parts[0].equals("velocidad") || parts[0].equals("salto") || parts[0].equals("delfin");
                            if (!movement || plugin.koth() == null || !plugin.koth().inZone(p)) {
                                effect(p, parts[0], parts.length > 1 ? parseInt(parts[1]) : 0);
                            }
                        }
                    }
                }
            }
            modifier(p, Attribute.MAX_HEALTH, healthKey, health ? plugin.getConfig().getDouble("accesorios.vida-extra", 4) : 0);
            modifier(p, Attribute.LUCK, luckKey, luck ? 1 : 0);
        }
    }

    private static int parseInt(String s) {
        try {
            return Math.max(0, Integer.parseInt(s));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static void effect(Player p, String name, int amplifier) {
        PotionEffectType type = switch (name) {
            case "prisa" -> PotionEffectType.HASTE;
            case "velocidad" -> PotionEffectType.SPEED;
            case "vision-nocturna" -> PotionEffectType.NIGHT_VISION;
            case "respiracion" -> PotionEffectType.WATER_BREATHING;
            case "delfin" -> PotionEffectType.DOLPHINS_GRACE;
            case "salto" -> PotionEffectType.JUMP_BOOST;
            case "resistencia-fuego" -> PotionEffectType.FIRE_RESISTANCE;
            default -> null;
        };
        if (type == null) {
            return;
        }
        PotionEffect now = p.getPotionEffect(type);
        if (now != null && (now.getAmplifier() > amplifier || (now.getAmplifier() == amplifier && now.getDuration() > 240))) {
            return;   // ya tiene uno igual o más fuerte (de una poción, por ejemplo)
        }
        p.addPotionEffect(new PotionEffect(type, 320, amplifier, true, false, true));
    }

    private static void modifier(Player p, Attribute attr, NamespacedKey key, double amount) {
        AttributeInstance inst = p.getAttribute(attr);
        if (inst == null) {
            return;
        }
        AttributeModifier current = null;
        for (AttributeModifier m : inst.getModifiers()) {
            if (key.equals(m.getKey())) {
                current = m;
            }
        }
        if (current != null && current.getAmount() == amount) {
            return;
        }
        if (current != null) {
            inst.removeModifier(current);
        }
        if (amount != 0) {
            inst.addModifier(new AttributeModifier(key, amount, AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.ANY));
        }
        if (attr == Attribute.MAX_HEALTH && p.getHealth() > inst.getValue()) {
            p.setHealth(inst.getValue());
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        // sin modificadores guardados en el jugador: se vuelven a poner al entrar si sigue llevando el accesorio
        modifier(e.getPlayer(), Attribute.MAX_HEALTH, healthKey, 0);
        modifier(e.getPlayer(), Attribute.LUCK, luckKey, 0);
    }

    // ---------------------------------------------------------------- no sirven para fabricar

    private boolean special(ItemStack it) {
        return essenceOf(it) != null || accessoryOf(it) != null || plugin.tools().idOf(it) != null;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onCraft(PrepareItemCraftEvent e) {
        for (ItemStack it : e.getInventory().getMatrix()) {
            if (special(it)) {
                e.getInventory().setResult(null);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onSmith(PrepareSmithingEvent e) {
        if (special(e.getInventory().getInputEquipment())) {
            e.setResult(null);
        }
    }

    // ---------------------------------------------------------------- menús

    private static final class Menu implements InventoryHolder {
        final Map<Integer, String> slots = new HashMap<>();
        Inventory inv;

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    void openCraft(Player p) {
        if (plugin.isBedrock(p)) {
            ItemForms.accessories(plugin, this, p);
            return;
        }
        Menu menu = new Menu();
        menu.inv = Bukkit.createInventory(menu, 36, Botanic.MM.deserialize("<dark_green>Accesorios Botanic"));
        ItemStack pane = new ItemStack(Material.GREEN_STAINED_GLASS_PANE);
        ItemMeta pm = pane.getItemMeta();
        pm.displayName(Component.text(" "));
        pane.setItemMeta(pm);
        for (int i = 0; i < 36; i++) {
            menu.inv.setItem(i, pane);
        }
        int[] slots = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25};
        List<String> ids = accessoryIds();
        for (int i = 0; i < ids.size() && i < slots.length; i++) {
            ItemStack it = accessory(ids.get(i));
            ItemMeta meta = it.getItemMeta();
            List<Component> lore = new ArrayList<>(meta.lore() == null ? List.of() : meta.lore());
            lore.add(Component.empty());
            lore.add(line("<gray>Cuesta: " + accessoryCost(p, ids.get(i))));
            lore.add(line("<dark_gray>Clic para fabricarlo"));
            meta.lore(lore);
            it.setItemMeta(meta);
            menu.inv.setItem(slots[i], it);
            menu.slots.put(slots[i], ids.get(i));
        }
        ItemStack info = essence("estrella", 1);
        ItemMeta im = info.getItemMeta();
        im.displayName(line("<light_purple>Tus esencias"));
        List<Component> lore = new ArrayList<>();
        for (String e : ESSENCES) {
            lore.add(line("<gray>" + Botanic.MM.stripTags(essenceName(e)) + ": <white>" + count(p, e)));
        }
        lore.add(line("<dark_gray>Activos a la vez: " + plugin.getConfig().getInt("accesorios.maximo-activos", 3)));
        im.lore(lore);
        info.setItemMeta(im);
        menu.inv.setItem(31, info);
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
            craftAccessory(p, id);
            Bukkit.getScheduler().runTask(plugin, () -> openCraft(p));
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder(false) instanceof Menu) {
            e.setCancelled(true);
        }
    }

    // ---------------------------------------------------------------- comandos

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            plugin.send(sender, "only-players");
            return true;
        }
        switch (command.getName()) {
            case "mejorar" -> {
                if (args.length > 0 && args[0].equalsIgnoreCase("confirmar")) {
                    upgrade(p);
                } else {
                    upgradeInfo(p);
                }
            }
            case "accesorios" -> {
                if (args.length > 0 && args[0].equalsIgnoreCase("fabricar")) {
                    openCraft(p);
                } else {
                    plugin.accessorySlots().open(p);
                }
            }
            case "esencias" -> {
                if (args.length > 0 && args[0].equalsIgnoreCase("convertir")) {
                    convertDust(p);
                    return true;
                }
                plugin.send(p, "essences-header");
                for (String e : ESSENCES) {
                    plugin.send(p, "essences-line", "essence", Botanic.MM.stripTags(essenceName(e)), "amount", String.valueOf(count(p, e)));
                }
            }
            default -> { }
        }
        return true;
    }

    /** /esencias convertir: Polvo Estelar → Fragmentos de estrella (no cuenta para el tope semanal). */
    private void convertDust(Player p) {
        EssenceWallet w = wallet();
        int per = Math.max(1, plugin.getConfig().getInt("esencias.polvo-por-estrella", 10));
        int have = count(p, "polvo");
        int[] r = EssenceRules.dustToStars(have, per);
        if (w == null || !w.loaded(p) || r[0] <= 0) {
            plugin.send(p, "essences-dust-short", "necesita", String.valueOf(per), "tienes", String.valueOf(have));
            return;
        }
        if (w.take(p, "polvo", r[0] * per, "CONVERSION_POLVO")) {
            w.add(p, "estrella", r[0], "CONVERSION_POLVO");
            plugin.send(p, "essences-dust-converted", "polvo", String.valueOf(r[0] * per), "estrellas", String.valueOf(r[0]));
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1 && command.getName().equals("esencias")) {
            return List.of("convertir");
        }
        if (args.length == 1 && command.getName().equals("accesorios")) {
            return List.of("fabricar");
        }
        return command.getName().equals("mejorar") && args.length == 1 ? List.of("confirmar") : List.of();
    }
}
