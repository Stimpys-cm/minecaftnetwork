package com.minecaftnetwork.lobby;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToLongFunction;

/**
 * Logros del lobby: se consiguen una sola vez y dan pétalos (algunos también cajas).
 * {@link #check(Player)} se llama después de cada cosa que puede desbloquear uno.
 */
public final class Achievements {

    public record Achievement(String id, String name, String description, Material icon,
                              long target, long petals, int boxes,
                              ToLongFunction<Ctx> value) {}

    /** Lo que necesitan los logros para medir el progreso de un jugador. */
    public record Ctx(NetworkLobby plugin, Player player, PlayerPrefs.Prefs prefs) {}

    public static final List<Achievement> ALL = List.of(
            new Achievement("parkour-1", "Primer descenso", "Termina el tobogán por primera vez",
                    Material.LEATHER_BOOTS, 1, 100, 0, c -> c.prefs().parkourRuns),
            new Achievement("parkour-10", "Rey del tobogán", "Termina el tobogán 10 veces",
                    Material.GOLDEN_BOOTS, 10, 300, 1, c -> c.prefs().parkourRuns),
            new Achievement("streak-7", "Una semana seguida", "Llega a una racha de 7 días",
                    Material.SUNFLOWER, 7, 200, 1, c -> c.prefs().bestStreak),
            new Achievement("streak-30", "Un mes en BOTÁNICA", "Llega a una racha de 30 días",
                    Material.TORCHFLOWER, 30, 1500, 3, c -> c.prefs().bestStreak),
            new Achievement("pvp-10", "Peleador", "Gana 10 peleas en el PvP del lobby",
                    Material.STONE_SWORD, 10, 150, 0, c -> c.prefs().pvpKills),
            new Achievement("pvp-50", "Campeón de la arena", "Gana 50 peleas en el PvP del lobby",
                    Material.DIAMOND_SWORD, 50, 600, 2, c -> c.prefs().pvpKills),
            new Achievement("boxes-1", "Curioso", "Abre tu primera caja misteriosa",
                    Material.CHEST, 1, 50, 0, c -> c.prefs().boxesOpened),
            new Achievement("boxes-25", "Coleccionista de cajas", "Abre 25 cajas misteriosas",
                    Material.ENDER_CHEST, 25, 500, 2, c -> c.prefs().boxesOpened),
            new Achievement("cosmetics-10", "Con estilo", "Ten 10 cosméticos desbloqueados",
                    Material.LEATHER_CHESTPLATE, 10, 200, 0, Achievements::cosmetics),
            new Achievement("cosmetics-25", "Pasarela botánica", "Ten 25 cosméticos desbloqueados",
                    Material.DIAMOND_CHESTPLATE, 25, 800, 2, Achievements::cosmetics),
            new Achievement("missions-10", "Trabajador", "Completa 10 misiones diarias",
                    Material.WRITABLE_BOOK, 10, 250, 1, c -> c.prefs().missionsTotal),
            new Achievement("missions-100", "Imparable", "Completa 100 misiones diarias",
                    Material.ENCHANTED_BOOK, 100, 2000, 5, c -> c.prefs().missionsTotal),
            new Achievement("gadgets-100", "Juguetón", "Usa gadgets 100 veces",
                    Material.FIREWORK_ROCKET, 100, 150, 0, c -> c.prefs().gadgetUses),
            new Achievement("petals-5000", "Jardinero", "Gana 5.000 pétalos en total",
                    Material.PINK_PETALS, 5000, 500, 1, c -> c.prefs().petalsEarned),
            new Achievement("christmas", "Espíritu navideño", "Encuentra todos los regalos de Navidad",
                    Material.SPRUCE_SAPLING, 1, 300, 1,
                    c -> c.plugin().christmas().foundAll(c.player()) ? 1 : 0));

    private final NetworkLobby plugin;

    public Achievements(NetworkLobby plugin) {
        this.plugin = plugin;
    }

    private static long cosmetics(Ctx c) {
        long n = 0;
        for (Cosmetics.Category cat : Cosmetics.Category.values()) {
            for (Cosmetics.Item it : Cosmetics.all(cat)) {
                if (c.plugin().cosmetics().unlocked(c.player(), it)) {
                    n++;
                }
            }
        }
        return n;
    }

    public boolean enabled() {
        return plugin.getConfig().getBoolean("achievements.enabled", true);
    }

    public int total() {
        return ALL.size();
    }

    public int unlockedCount(Player p) {
        PlayerPrefs.Prefs pr = plugin.prefs().get(p.getUniqueId());
        int n = 0;
        for (Achievement a : ALL) {
            if (pr.achievements.contains(a.id())) {
                n++;
            }
        }
        return n;
    }

    public long value(Player p, Achievement a) {
        try {
            return a.value().applyAsLong(new Ctx(plugin, p, plugin.prefs().get(p.getUniqueId())));
        } catch (RuntimeException e) {
            return 0;
        }
    }

    /** Desbloquea (y paga) los logros que el jugador ya cumple. Se llama a menudo, es barato. */
    public void check(Player p) {
        if (!enabled() || p == null || !p.isOnline()) {
            return;
        }
        PlayerPrefs.Prefs pr = plugin.prefs().get(p.getUniqueId());
        List<Achievement> fresh = new ArrayList<>();
        for (Achievement a : ALL) {
            if (!pr.achievements.contains(a.id()) && value(p, a) >= a.target()) {
                fresh.add(a);
            }
        }
        if (fresh.isEmpty()) {
            return;
        }
        int boxes = 0;
        for (Achievement a : fresh) {
            pr.achievements.add(a.id());
            pr.petals += a.petals();
            pr.petalsEarned += a.petals();
            boxes += a.boxes();
            Msg.send(p, "achievement-unlocked", "achievement", a.name(), "description", a.description(),
                    "petals", String.valueOf(a.petals()),
                    "boxes", a.boxes() > 0 ? " y " + a.boxes() + (a.boxes() == 1 ? " caja" : " cajas") : "");
            p.showTitle(net.kyori.adventure.title.Title.title(
                    Msg.MM.deserialize("<color:#F4C430><bold>¡LOGRO!"),
                    Msg.MM.deserialize("<white>" + a.name())));
        }
        plugin.prefs().changed();
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.7f, 1f);
        if (boxes > 0) {
            int give = boxes;
            // fuera del bucle de logros: dar cajas puede volver a llamar a check()
            Bukkit.getScheduler().runTask(plugin, () -> plugin.boxes().give(p, give, false));
        }
        // ganar pétalos puede desbloquear "Jardinero"
        if (fresh.stream().anyMatch(a -> a.petals() > 0)) {
            Bukkit.getScheduler().runTask(plugin, () -> check(p));
        }
    }

    // ------------------------------------------------------------------ menú

    private ItemStack item(Material mat, String name, List<String> lore, boolean glow) {
        ItemStack it = new ItemStack(mat);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(Msg.item(name));
        if (lore != null) {
            meta.lore(Msg.lore(lore));
        }
        if (glow) {
            meta.setEnchantmentGlintOverride(true);
        }
        meta.addItemFlags(ItemFlag.values());
        it.setItemMeta(meta);
        return it;
    }

    public List<String> lore(Player p, Achievement a, boolean have) {
        long v = Math.min(a.target(), value(p, a));
        List<String> lore = new ArrayList<>();
        lore.add("<gray>" + a.description());
        if (!have && a.target() > 1) {
            lore.add(Missions.bar((int) Math.min(Integer.MAX_VALUE, v * 1000 / a.target()), 1000)
                    + " <gray>" + v + "/" + a.target());
        }
        lore.add("<gray>Premio: <color:#F4B6C8>" + a.petals() + " pétalos ❀"
                + (a.boxes() > 0 ? " <gray>+ <color:#B57EDC>" + a.boxes() + (a.boxes() == 1 ? " caja" : " cajas") : ""));
        lore.add("");
        lore.add(have ? "<green>✔ Conseguido" : "<red>✘ Aún no");
        return lore;
    }

    public void open(Player p) {
        if (plugin.menus().bedrock(p)) {
            BedrockForms.achievements(plugin, p);
            return;
        }
        PlayerPrefs.Prefs pr = plugin.prefs().get(p.getUniqueId());
        Menu m = new Menu(5, Msg.raw("achievements-title")).fill(item(Material.BLACK_STAINED_GLASS_PANE, " ", null, false));
        int[] slots = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25, 31};
        for (int i = 0; i < ALL.size() && i < slots.length; i++) {
            Achievement a = ALL.get(i);
            boolean have = pr.achievements.contains(a.id());
            m.set(slots[i], item(have ? a.icon() : Material.GRAY_DYE,
                    (have ? "<color:#F4C430><bold>" : "<gray><bold>") + a.name(), lore(p, a, have), have), null);
        }
        m.set(4, item(Material.GOLDEN_APPLE, "<color:#F4C430><bold>Logros", List.of(
                "<gray>Conseguidos: <white>" + unlockedCount(p) + "/" + total()), false), null);
        m.set(36, item(Material.ARROW, "<gray>Volver", null, false), pl -> plugin.missions().open(pl));
        p.openInventory(m.getInventory());
        p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.3f);
    }
}
