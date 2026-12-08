package com.minecaftnetwork.lobby;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Cajas misteriosas: se compran con pétalos o se ganan (misiones, racha, logros, Navidad, la guía).
 * Al abrirlas dan un premio al azar: pétalos, un cosmético que no tengas o un premio legendario.
 * En Java se abren con una ruleta en un cofre; en Bedrock con títulos que van cambiando.
 * El premio se entrega al empezar la animación: si alguien se va a mitad, no lo pierde.
 */
public final class MysteryBoxes {

    public enum Rarity {
        COMUN("comun", "Común", "<white>", Material.WHITE_STAINED_GLASS_PANE, 60),
        RARO("raro", "Raro", "<color:#7EB8D4>", Material.LIGHT_BLUE_STAINED_GLASS_PANE, 25),
        EPICO("epico", "Épico", "<color:#B57EDC>", Material.PURPLE_STAINED_GLASS_PANE, 12),
        LEGENDARIO("legendario", "Legendario", "<color:#F4C430>", Material.ORANGE_STAINED_GLASS_PANE, 3);

        public final String key;
        public final String title;
        public final String color;
        public final Material glass;
        public final int defaultWeight;

        Rarity(String key, String title, String color, Material glass, int defaultWeight) {
            this.key = key;
            this.title = title;
            this.color = color;
            this.glass = glass;
            this.defaultWeight = defaultWeight;
        }
    }

    /** Lo que sale de una caja. cosmetic es null si el premio son pétalos. */
    public record Prize(Rarity rarity, long petals, Cosmetics.Item cosmetic, int extraBoxes) {
        String name() {
            if (cosmetic != null) {
                return cosmetic.name();
            }
            String s = "<color:#F4B6C8>" + petals + " pétalos ❀";
            return extraBoxes > 0 ? s + " <gray>+ <color:#F4C430>" + extraBoxes + " caja" : s;
        }

        Material icon() {
            if (cosmetic != null) {
                return cosmetic.icon();
            }
            return extraBoxes > 0 ? Material.NETHER_STAR : Material.PINK_PETALS;
        }
    }

    private static final int[] DELAYS = {1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 2, 2, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 5, 6, 7, 9};

    private final NetworkLobby plugin;
    private final Set<UUID> opening = ConcurrentHashMap.newKeySet();
    private final Map<UUID, BukkitTask> tasks = new HashMap<>();
    private LivingEntity npc;
    private Hologram hologram;

    public MysteryBoxes(NetworkLobby plugin) {
        this.plugin = plugin;
    }

    private ConfigurationSection cfg() {
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("boxes");
        if (s == null && plugin.getConfig().getDefaults() != null) {
            s = plugin.getConfig().getDefaults().getConfigurationSection("boxes");
        }
        return s;
    }

    public boolean enabled() {
        ConfigurationSection s = cfg();
        return s == null || s.getBoolean("enabled", true);
    }

    public long price() {
        ConfigurationSection s = cfg();
        return s == null ? 400 : Math.max(0, s.getLong("price", 400));
    }

    private int weight(Rarity r) {
        ConfigurationSection s = cfg();
        return s == null ? r.defaultWeight : Math.max(0, s.getInt("weights." + r.key, r.defaultWeight));
    }

    public int count(Player p) {
        return plugin.prefs().get(p.getUniqueId()).boxes;
    }

    /** Da cajas (misiones, racha, logros, Navidad, la guía o un admin). */
    public void give(Player p, int amount, boolean notify) {
        if (amount == 0) {
            return;
        }
        PlayerPrefs.Prefs pr = plugin.prefs().get(p.getUniqueId());
        pr.boxes = Math.max(0, pr.boxes + amount);
        plugin.prefs().changed();
        if (notify && amount > 0) {
            Msg.send(p, "box-received", "amount", String.valueOf(amount), "total", String.valueOf(pr.boxes));
            p.playSound(p.getLocation(), Sound.BLOCK_ENDER_CHEST_OPEN, 0.6f, 1.4f);
        }
    }

    // ------------------------------------------------------------------ comprar

    public void buy(Player p) {
        if (!enabled()) {
            Msg.send(p, "box-disabled");
            return;
        }
        long price = price();
        if (price <= 0) {
            Msg.send(p, "box-not-for-sale");
            return;
        }
        PlayerPrefs.Prefs pr = plugin.prefs().get(p.getUniqueId());
        if (pr.petals < price) {
            Msg.send(p, "buy-no-petals", "price", String.valueOf(price), "petals", String.valueOf(pr.petals));
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.6f, 1.0f);
            return;
        }
        pr.petals -= price;
        pr.boxes++;
        plugin.prefs().changed();
        plugin.getLogger().info(p.getName() + " compró una caja misteriosa por " + price + " pétalos");
        Msg.send(p, "box-bought", "price", String.valueOf(price), "total", String.valueOf(pr.boxes));
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.6f, 1.4f);
    }

    // ------------------------------------------------------------------ premio

    private Rarity pickRarity() {
        int total = 0;
        for (Rarity r : Rarity.values()) {
            total += weight(r);
        }
        if (total <= 0) {
            return Rarity.COMUN;
        }
        int roll = ThreadLocalRandom.current().nextInt(total);
        for (Rarity r : Rarity.values()) {
            roll -= weight(r);
            if (roll < 0) {
                return r;
            }
        }
        return Rarity.COMUN;
    }

    /** Cosmético al azar del nivel indicado que el jugador todavía no tenga. */
    private Cosmetics.Item missing(Player p, String tier) {
        List<Cosmetics.Item> pool = new ArrayList<>();
        for (Cosmetics.Category c : Cosmetics.Category.values()) {
            for (Cosmetics.Item it : Cosmetics.all(c)) {
                if (tier.equals(it.tier()) && !plugin.cosmetics().unlocked(p, it)) {
                    pool.add(it);
                }
            }
        }
        return pool.isEmpty() ? null : pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
    }

    private long num(String path, long def) {
        ConfigurationSection s = cfg();
        return s == null ? def : s.getLong(path, def);
    }

    Prize roll(Player p) {
        Rarity r = pickRarity();
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        switch (r) {
            case RARO, EPICO -> {
                Cosmetics.Item it = missing(p, r == Rarity.RARO ? "VIP" : "MVP");
                if (it != null) {
                    return new Prize(r, 0, it, 0);
                }
                return new Prize(r, num("duplicate-petals." + r.key, r == Rarity.RARO ? 300 : 600), null, 0);
            }
            case LEGENDARIO -> {
                return new Prize(r, num("legendary-petals", 1000), null, (int) num("legendary-boxes", 1));
            }
            default -> {
                long min = num("common-petals.min", 50);
                long max = Math.max(min, num("common-petals.max", 150));
                long amount = min + rnd.nextLong(max - min + 1);
                return new Prize(Rarity.COMUN, amount - amount % 5, null, 0);
            }
        }
    }

    private void grant(Player p, Prize prize) {
        PlayerPrefs.Prefs pr = plugin.prefs().get(p.getUniqueId());
        if (prize.cosmetic() != null) {
            pr.owned.add(prize.cosmetic().key());
        }
        if (prize.petals() > 0) {
            pr.petals += prize.petals();
            pr.petalsEarned += prize.petals();
        }
        pr.boxes += prize.extraBoxes();
        pr.boxesOpened++;
        pr.name = p.getName();
        plugin.prefs().changed();
        plugin.getLogger().info(p.getName() + " abrió una caja: " + prize.rarity().key + " "
                + (prize.cosmetic() != null ? prize.cosmetic().key() : prize.petals() + " pétalos"));
    }

    // ------------------------------------------------------------------ abrir

    public boolean isOpening(Player p) {
        return opening.contains(p.getUniqueId());
    }

    public void open(Player p) {
        if (!enabled()) {
            Msg.send(p, "box-disabled");
            return;
        }
        if (isOpening(p)) {
            return;
        }
        PlayerPrefs.Prefs pr = plugin.prefs().get(p.getUniqueId());
        if (pr.boxes <= 0) {
            Msg.send(p, "box-none", "price", String.valueOf(price()));
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.6f, 1.0f);
            return;
        }
        pr.boxes--;
        Prize prize = roll(p);
        grant(p, prize);
        opening.add(p.getUniqueId());
        plugin.missions().progress(p, "box", 1);
        if (plugin.menus().bedrock(p)) {
            animateTitles(p, prize);
        } else {
            animateChest(p, prize);
        }
    }

    private ItemStack icon(Material mat, String name, List<String> lore) {
        ItemStack it = new ItemStack(mat);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(Msg.item(name));
        if (lore != null) {
            meta.lore(Msg.lore(lore));
        }
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
        it.setItemMeta(meta);
        return it;
    }

    private ItemStack prizeIcon(Prize prize) {
        return icon(prize.icon(), prize.name(), List.of(prize.rarity().color + "<bold>" + prize.rarity().title.toUpperCase()));
    }

    /** Ruleta en un cofre: la fila del medio corre y frena; el premio queda en el centro. */
    private void animateChest(Player p, Prize prize) {
        Menu m = new Menu(3, Msg.raw("box-title")).fill(icon(Material.GRAY_STAINED_GLASS_PANE, " ", null));
        m.set(4, icon(Material.HOPPER, "<color:#F4C430>▼", null), null);
        m.set(22, icon(Material.LIGHTNING_ROD, "<color:#F4C430>▲", null), null);
        int steps = DELAYS.length;
        List<ItemStack> strip = new ArrayList<>();
        for (int i = 0; i < steps + 9; i++) {
            strip.add(prizeIcon(roll(p)));
        }
        strip.set(steps + 4, prizeIcon(prize));
        for (int i = 0; i < 9; i++) {
            m.getInventory().setItem(9 + i, strip.get(i));
        }
        p.openInventory(m.getInventory());
        p.playSound(p.getLocation(), Sound.BLOCK_ENDER_CHEST_OPEN, 0.7f, 1.0f);
        step(p, m, strip, prize, 0);
    }

    private void step(Player p, Menu m, List<ItemStack> strip, Prize prize, int i) {
        if (!p.isOnline()) {
            finishQuietly(p);
            return;
        }
        if (i >= DELAYS.length) {
            reveal(p, prize, m);
            return;
        }
        BukkitTask t = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            for (int s = 0; s < 9; s++) {
                m.getInventory().setItem(9 + s, strip.get(i + 1 + s));
            }
            if (p.getOpenInventory().getTopInventory().getHolder() == m) {
                p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.35f, 1.0f + i * 0.03f);
            }
            step(p, m, strip, prize, i + 1);
        }, DELAYS[i]);
        tasks.put(p.getUniqueId(), t);
    }

    /** Bedrock: el nombre del premio va cambiando en el título y frena. */
    private void animateTitles(Player p, Prize prize) {
        p.playSound(p.getLocation(), Sound.BLOCK_ENDER_CHEST_OPEN, 0.7f, 1.0f);
        titleStep(p, prize, 0);
    }

    private void titleStep(Player p, Prize prize, int i) {
        if (!p.isOnline()) {
            finishQuietly(p);
            return;
        }
        int frames = 14;
        if (i >= frames) {
            reveal(p, prize, null);
            return;
        }
        Prize fake = roll(p);
        p.showTitle(Title.title(Msg.get("box-rolling"), Msg.MM.deserialize(fake.rarity().color + fake.name()),
                Title.Times.times(Duration.ZERO, Duration.ofMillis(1500), Duration.ZERO)));
        p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.35f, 1.0f + i * 0.05f);
        long delay = i < 6 ? 2 : i < 10 ? 4 : 7;
        tasks.put(p.getUniqueId(), Bukkit.getScheduler().runTaskLater(plugin, () -> titleStep(p, prize, i + 1), delay));
    }

    private void reveal(Player p, Prize prize, Menu m) {
        opening.remove(p.getUniqueId());
        tasks.remove(p.getUniqueId());
        if (m != null) {
            ItemStack glass = icon(prize.rarity().glass, " ", null);
            for (int s = 0; s < 27; s++) {
                if (s != 13) {
                    m.getInventory().setItem(s, glass);
                }
            }
            m.getInventory().setItem(13, prizeIcon(prize));
            if (count(p) > 0) {
                m.set(26, icon(Material.ENDER_CHEST, "<color:#F4C430><bold>Abrir otra", List.of("<gray>Te quedan <white>" + count(p))), pl -> open(pl));
            }
        }
        String rarity = prize.rarity().color + "<bold>" + prize.rarity().title.toUpperCase();
        p.showTitle(Title.title(Msg.MM.deserialize(rarity), Msg.MM.deserialize(prize.name()),
                Title.Times.times(Duration.ofMillis(100), Duration.ofMillis(2500), Duration.ofMillis(600))));
        Msg.sendRich(p, "box-prize", "rarity", rarity, "prize", prize.name());
        if (prize.cosmetic() != null) {
            Msg.send(p, "box-prize-cosmetic");
        }
        Sound sound = switch (prize.rarity()) {
            case LEGENDARIO -> Sound.UI_TOAST_CHALLENGE_COMPLETE;
            case EPICO -> Sound.ENTITY_PLAYER_LEVELUP;
            case RARO -> Sound.BLOCK_NOTE_BLOCK_CHIME;
            default -> Sound.ENTITY_EXPERIENCE_ORB_PICKUP;
        };
        p.playSound(p.getLocation(), sound, 0.8f, 1.2f);
        Location at = p.getLocation().add(0, 1, 0);
        p.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, at, prize.rarity() == Rarity.COMUN ? 10 : 40, 0.4, 0.6, 0.4, 0.3);
        if (prize.rarity() == Rarity.EPICO || prize.rarity() == Rarity.LEGENDARIO) {
            Component line = Msg.rich("box-announce", "player", p.getName(), "rarity", rarity, "prize", prize.name());
            for (Player other : plugin.world().getPlayers()) {
                if (!other.equals(p)) {
                    other.sendMessage(line);
                }
            }
        }
        plugin.achievements().check(p);
    }

    private void finishQuietly(Player p) {
        opening.remove(p.getUniqueId());
        BukkitTask t = tasks.remove(p.getUniqueId());
        if (t != null) {
            t.cancel();
        }
    }

    public void forget(UUID id) {
        opening.remove(id);
        BukkitTask t = tasks.remove(id);
        if (t != null) {
            t.cancel();
        }
    }

    // ------------------------------------------------------------------ menú

    public List<String> oddsLore() {
        int total = 0;
        for (Rarity r : Rarity.values()) {
            total += weight(r);
        }
        List<String> lore = new ArrayList<>();
        for (Rarity r : Rarity.values()) {
            int pct = total == 0 ? 0 : Math.round(weight(r) * 100f / total);
            String what = switch (r) {
                case COMUN -> num("common-petals.min", 50) + "-" + num("common-petals.max", 150) + " pétalos";
                case RARO -> "cosmético VIP";
                case EPICO -> "cosmético MVP";
                case LEGENDARIO -> num("legendary-petals", 1000) + " pétalos y otra caja";
            };
            lore.add(r.color + r.title + " <dark_gray>(" + pct + "%) <gray>" + what);
        }
        lore.add("");
        lore.add("<gray>Si ya tienes el cosmético, recibes pétalos.");
        return lore;
    }

    public void openMenu(Player p) {
        if (!enabled()) {
            Msg.send(p, "box-disabled");
            return;
        }
        if (plugin.menus().bedrock(p)) {
            BedrockForms.boxes(plugin, p);
            return;
        }
        PlayerPrefs.Prefs pr = plugin.prefs().get(p.getUniqueId());
        Menu m = new Menu(3, Msg.raw("box-title")).fill(icon(Material.BLACK_STAINED_GLASS_PANE, " ", null));
        long price = price();
        m.set(11, icon(Material.GOLD_INGOT, "<color:#F4C430><bold>Comprar una caja", price > 0
                ? List.of("<gray>Precio: <color:#F4B6C8>" + price + " pétalos ❀", "<gray>Tienes: <white>" + pr.petals, "", "<yellow>Clic para comprar")
                : List.of("<gray>No se venden: se ganan con misiones,", "<gray>la racha diaria y los logros.")), pl -> {
            buy(pl);
            openMenu(pl);
        });
        ItemStack chest = icon(Material.ENDER_CHEST, "<color:#B57EDC><bold>Abrir caja misteriosa", List.of(
                "<gray>Tienes: <white>" + pr.boxes + (pr.boxes == 1 ? " caja" : " cajas"),
                "<gray>Abiertas: <white>" + pr.boxesOpened,
                "",
                pr.boxes > 0 ? "<yellow>Clic para abrir" : "<dark_gray>Gánalas con misiones o cómpralas"));
        if (pr.boxes > 0) {
            ItemMeta meta = chest.getItemMeta();
            meta.setEnchantmentGlintOverride(true);
            chest.setItemMeta(meta);
        }
        m.set(13, chest, pl -> open(pl));
        m.set(15, icon(Material.BOOK, "<color:#7EB8D4><bold>Premios posibles", oddsLore()), null);
        m.set(18, icon(Material.ARROW, "<gray>Volver", null), pl -> plugin.menus().openProfile(pl));
        m.set(26, icon(Material.PINK_PETALS, "<color:#F4B6C8><bold>" + pr.petals + " pétalos ❀", null), null);
        p.openInventory(m.getInventory());
        p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.3f);
    }

    // ------------------------------------------------------------------ NPC

    public void spawnNpc() {
        despawnNpc();
        ConfigurationSection s = cfg();
        if (!enabled() || s == null) {
            return;
        }
        Location at = Rewards.parse(plugin, s.getString("npc.location", ""));
        if (at == null) {
            return;
        }
        at.getChunk().addPluginChunkTicket(plugin);
        npc = plugin.npcs().spawnBody(at, "boxes", s.getString("npc.skin", ""));
        hologram = new Hologram(plugin.npcs().tag(), at.clone().add(0, 2.55, 0));
        List<String> lines = s.getStringList("npc.lines");
        if (lines.isEmpty()) {
            lines = List.of("<color:#B57EDC><bold>CAJAS MISTERIOSAS", "<gray>Cosméticos y pétalos al azar", "<yellow><bold>¡CLIC PARA ABRIR!");
        }
        hologram.set(lines.stream().map(l -> (Component) Msg.MM.deserialize(l)).toList());
    }

    public void despawnNpc() {
        if (npc != null) {
            npc.remove();
            npc = null;
        }
        if (hologram != null) {
            hologram.remove();
            hologram = null;
        }
    }

    public void shutdown() {
        for (BukkitTask t : tasks.values()) {
            t.cancel();
        }
        tasks.clear();
        opening.clear();
        despawnNpc();
    }
}
