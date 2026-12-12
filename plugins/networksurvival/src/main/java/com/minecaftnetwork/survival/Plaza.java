package com.minecaftnetwork.survival;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Botanic Village: cosas que hacer en el pueblo.
 *
 * <ul>
 *   <li>Taberna (/taberna &lt;bebida&gt;): efectos por unos minutos a cambio de dinero (taberna.bebidas).</li>
 *   <li>Fuente de los deseos: tirar un lingote de oro al agua de la fuente da un premio al azar, una vez cada
 *       fuente.cada-horas (fuente.premios). Se guarda en los datos del jugador.</li>
 * </ul>
 */
final class Plaza implements Listener, TabExecutor {

    private final NetworkSurvival plugin;
    private final NamespacedKey wishKey;

    Plaza(NetworkSurvival plugin) {
        this.plugin = plugin;
        this.wishKey = new NamespacedKey(plugin, "deseo");
    }

    // ---------------------------------------------------------------- taberna

    private ConfigurationSection drinks() {
        return plugin.getConfig().getConfigurationSection("taberna.bebidas");
    }

    private static PotionEffectType effectType(String name) {
        return switch (name) {
            case "prisa" -> PotionEffectType.HASTE;
            case "velocidad" -> PotionEffectType.SPEED;
            case "vision-nocturna" -> PotionEffectType.NIGHT_VISION;
            case "respiracion" -> PotionEffectType.WATER_BREATHING;
            case "salto" -> PotionEffectType.JUMP_BOOST;
            case "resistencia-fuego" -> PotionEffectType.FIRE_RESISTANCE;
            case "resistencia" -> PotionEffectType.RESISTANCE;
            case "fuerza" -> PotionEffectType.STRENGTH;
            case "regeneracion" -> PotionEffectType.REGENERATION;
            case "suerte" -> PotionEffectType.LUCK;
            default -> null;
        };
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] args) {
        if (!(s instanceof Player p)) {
            plugin.send(s, "only-players");
            return true;
        }
        if (cmd.getName().equalsIgnoreCase("pueblo")) {
            openGuide(p);
            return true;
        }
        ConfigurationSection all = drinks();
        if (args.length == 0 || all == null || !all.isConfigurationSection(args[0].toLowerCase(Locale.ROOT))) {
            // sin bebida: el menú del tabernero si existe, si no la lista
            ConfigurationSection npc = plugin.getConfig().getConfigurationSection("npcs.tabernero");
            if (NpcMenu.hasMenu(npc)) {
                plugin.npcMenu().open(p, npc);
            } else if (all != null) {
                plugin.send(p, "tavern-list", "list", String.join(", ", all.getKeys(false)));
            }
            return true;
        }
        String id = args[0].toLowerCase(Locale.ROOT);
        ConfigurationSection d = all.getConfigurationSection(id);
        double price = d.getDouble("precio", 0);
        int minutes = Math.max(1, d.getInt("minutos", 5));
        List<PotionEffect> effects = new ArrayList<>();
        for (String e : d.getStringList("efectos")) {
            String[] parts = e.trim().split(" ");
            PotionEffectType t = effectType(parts[0].toLowerCase(Locale.ROOT));
            int amp = parts.length > 1 ? Math.max(0, Integer.parseInt(parts[1])) : 0;
            if (t != null) {
                effects.add(new PotionEffect(t, minutes * 60 * 20, amp, true, true, true));
            }
        }
        if (effects.isEmpty()) {
            return true;
        }
        if (price > 0 && !plugin.shop().withdraw(p, price, "taberna", id)) {
            plugin.send(p, "shop-no-money", "price", plugin.shop().money(price), "balance", plugin.shop().money(plugin.shop().balance(p)));
            return true;
        }
        for (PotionEffect e : effects) {
            p.addPotionEffect(e);
        }
        p.playSound(p.getLocation(), Sound.ENTITY_GENERIC_DRINK, 1f, 1f);
        p.sendActionBar(plugin.text("tavern-drink", "drink", Botanic.MM.stripTags(d.getString("nombre", id)),
                "minutes", String.valueOf(minutes), "price", plugin.shop().money(price)));
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String l, String[] a) {
        ConfigurationSection all = drinks();
        if (a.length != 1 || all == null) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String k : all.getKeys(false)) {
            if (k.startsWith(a[0].toLowerCase(Locale.ROOT))) {
                out.add(k);
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- guía del pueblo

    /** /pueblo: libro con la guía del pueblo (guia-libro.paginas; cada página en MiniMessage). */
    void openGuide(Player p) {
        List<net.kyori.adventure.text.Component> pages = new ArrayList<>();
        for (String page : plugin.getConfig().getStringList("guia-libro.paginas")) {
            pages.add(Botanic.MM.deserialize(page));
        }
        if (pages.isEmpty()) {
            return;
        }
        p.openBook(net.kyori.adventure.inventory.Book.book(Botanic.MM.deserialize("Guía del pueblo"),
                Botanic.MM.deserialize("Botanic"), pages));
    }

    // ---------------------------------------------------------------- fuente de los deseos

    private Material coin() {
        Material m = Material.matchMaterial(plugin.getConfig().getString("fuente.moneda", "gold_ingot"));
        return m == null ? Material.GOLD_INGOT : m;
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR)
    public void onDrop(PlayerDropItemEvent e) {
        Item item = e.getItemDrop();
        if (!plugin.getConfig().getBoolean("fuente.activo", true) || item.getItemStack().getType() != coin()) {
            return;
        }
        Village.Placed v = plugin.placedVillage();
        if (v == null || !v.contains(e.getPlayer().getLocation())) {
            return;
        }
        Player p = e.getPlayer();
        // se sigue la moneda unos segundos: si cae al agua de la fuente, se pide el deseo
        new BukkitRunnable() {
            int ticks;

            @Override
            public void run() {
                ticks += 5;
                if (!item.isValid() || !p.isOnline() || ticks > 100) {
                    cancel();
                    return;
                }
                Location l = item.getLocation();
                double dx = l.getX() - (v.cx() + 0.5), dz = l.getZ() - (v.cz() + 0.5);
                if (item.isInWater() && dx * dx + dz * dz <= 5 * 5) {
                    cancel();
                    wish(p, item);
                }
            }
        }.runTaskTimer(plugin, 5L, 5L);
    }

    private void wish(Player p, Item item) {
        long now = System.currentTimeMillis();
        long every = Math.max(1, plugin.getConfig().getLong("fuente.cada-horas", 20)) * 3_600_000L;
        Long last = p.getPersistentDataContainer().get(wishKey, PersistentDataType.LONG);
        if (last != null && now - last < every) {
            long left = every - (now - last);
            p.sendActionBar(plugin.text("wish-wait", "time", (left / 3_600_000L) + " h " + (left / 60_000L % 60) + " min"));
            return;   // la moneda se queda flotando: la puede recoger
        }
        if (!plugin.antiAlt().faucet(p, true)) {
            return;   // T1.3: tiempo activo y límite por conexión; la moneda se queda
        }
        long minTotal = plugin.getConfig().getLong("fuente.tiempo-activo-total-minimo-horas", 5) * 3600;
        if (plugin.antiAlt().totalActive(p) < minTotal && !p.hasPermission(Commands.ADMIN)) {
            plugin.send(p, "wish-too-new", "horas", String.valueOf(minTotal / 3600));
            return;   // T1.5: cuentas nuevas no usan la fuente
        }
        org.bukkit.inventory.ItemStack st = item.getItemStack();
        if (st.getAmount() > 1) {
            st.setAmount(st.getAmount() - 1);
            item.setItemStack(st);
        } else {
            item.remove();
        }
        p.getPersistentDataContainer().set(wishKey, PersistentDataType.LONG, now);
        Map<?, ?> prize = pick();
        String text = prize == null ? "" : give(p, prize);
        Location l = item.getLocation();
        l.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, l, 30, 0.8, 0.6, 0.8, 0.1);
        l.getWorld().spawnParticle(Particle.ENCHANT, l.clone().add(0, 1, 0), 60, 1, 1, 1, 0.6);
        p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1f, 1.2f);
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.6f, 1.6f);
        p.showTitle(net.kyori.adventure.title.Title.title(plugin.text("wish-title"),
                Botanic.MM.deserialize(text.isEmpty() ? "<gray>El agua brilla un momento..." : text)));
    }

    /** Premio al azar: usa prob (suman 1) o, en configs viejas, peso. */
    private Map<?, ?> pick() {
        List<Map<?, ?>> list = plugin.getConfig().getMapList("fuente.premios");
        List<Double> w = new java.util.ArrayList<>();
        for (Map<?, ?> m : list) {
            w.add(m.containsKey("prob") ? num(m.get("prob"), 0) : num(m.get("peso"), 1));
        }
        int i = WishTable.pick(w, ThreadLocalRandom.current().nextDouble());
        return i < 0 ? null : list.get(i);
    }

    private static double num(Object o, double def) {
        if (o instanceof Number n) {
            return n.doubleValue();
        }
        try {
            return o == null ? def : Double.parseDouble(String.valueOf(o));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    /** Entrega un premio de la fuente y devuelve el texto que se muestra. */
    private String give(Player p, Map<?, ?> m) {
        double money = num(m.get("dinero"), 0);
        if (money > 0) {
            plugin.shop().pay(p, money, "fuente", "deseo");
        }
        Object ess = m.get("esencia");
        if (ess != null && plugin.items() != null) {
            String[] parts = String.valueOf(ess).trim().split(" ");
            String id = parts[0];
            if (id.equals("aleatoria")) {
                List<String> base = List.of("piedra", "bosque", "cosecha", "mar", "sombra");
                id = base.get(ThreadLocalRandom.current().nextInt(base.size()));
            }
            plugin.items().giveEssence(p, id, parts.length > 1 ? (int) num(parts[1], 1) : 1);
        }
        Object key = m.get("llave");
        if (key != null && plugin.crates() != null) {
            String[] parts = String.valueOf(key).trim().split(" ");
            plugin.crates().giveKeys(p.getUniqueId(), parts[0], parts.length > 1 ? (int) num(parts[1], 1) : 1);
        }
        Object msg = m.get("mensaje");
        return msg == null ? "" : String.valueOf(msg).replace("<dinero>", plugin.shop().money(money));
    }
}
