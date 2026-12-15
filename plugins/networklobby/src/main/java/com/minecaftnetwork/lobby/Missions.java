package com.minecaftnetwork.lobby;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * Misiones diarias: cada jugador recibe 3 al día (las mismas todo el día), dan pétalos al completarlas
 * y una caja misteriosa si termina las 3. Se reinician a medianoche, como la recompensa diaria.
 * Solo cuentan cosas que pasan en el lobby (parkour, gadgets, PvP, doble salto...) y entrar a una modalidad.
 */
public final class Missions {

    public record Mission(String id, String text, int target, long petals, boolean christmas) {}

    /** Una misión de hoy con su progreso. */
    public record Today(Mission mission, int progress, boolean done) {}

    public static final List<Mission> POOL = List.of(
            new Mission("parkour", "Termina el tobogán (parkour)", 1, 80, false),
            new Mission("gadget", "Usa tu gadget 10 veces", 10, 50, false),
            new Mission("pvp", "Gana 3 peleas en el PvP del lobby", 3, 70, false),
            new Mission("reward", "Reclama la recompensa diaria", 1, 30, false),
            new Mission("play", "Entra a Survival o SkyWars", 1, 40, false),
            new Mission("box", "Abre una caja misteriosa", 1, 40, false),
            new Mission("jump", "Usa el doble salto 25 veces", 25, 40, false),
            new Mission("time", "Pasa 10 minutos en el lobby", 10, 50, false),
            new Mission("gift", "Encuentra 2 regalos de Navidad", 2, 80, true));

    private final NetworkLobby plugin;

    public Missions(NetworkLobby plugin) {
        this.plugin = plugin;
    }

    private ConfigurationSection cfg() {
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("missions");
        if (s == null && plugin.getConfig().getDefaults() != null) {
            s = plugin.getConfig().getDefaults().getConfigurationSection("missions");
        }
        return s;
    }

    public boolean enabled() {
        ConfigurationSection s = cfg();
        return s == null || s.getBoolean("enabled", true);
    }

    private int perDay() {
        ConfigurationSection s = cfg();
        return Math.max(1, Math.min(POOL.size(), s == null ? 3 : s.getInt("per-day", 3)));
    }

    private int bonusBoxes() {
        ConfigurationSection s = cfg();
        return s == null ? 1 : Math.max(0, s.getInt("bonus-boxes", 1));
    }

    private static Mission find(String id) {
        for (Mission m : POOL) {
            if (m.id().equals(id)) {
                return m;
            }
        }
        return null;
    }

    private String today() {
        return LocalDate.now().toString();
    }

    /** Si cambió el día, elige las misiones nuevas (siempre las mismas para ese jugador y ese día). */
    private PlayerPrefs.Prefs ensureDay(Player p) {
        PlayerPrefs.Prefs pr = plugin.prefs().get(p.getUniqueId());
        String day = today();
        if (day.equals(pr.missionsDay) && !pr.missionProgress.isEmpty()) {
            return pr;
        }
        List<Mission> pool = new ArrayList<>();
        boolean christmas = plugin.christmas().active() && !plugin.christmas().foundAll(p);
        for (Mission m : POOL) {
            if (!m.christmas() || christmas) {
                pool.add(m);
            }
        }
        Collections.shuffle(pool, new Random(p.getUniqueId().hashCode() * 31L + day.hashCode()));
        pr.missionsDay = day;
        pr.missionProgress.clear();
        pr.missionsDone.clear();
        pr.missionsBonus = false;
        for (int i = 0; i < perDay() && i < pool.size(); i++) {
            pr.missionProgress.put(pool.get(i).id(), 0);
        }
        plugin.prefs().changed();
        return pr;
    }

    public List<Today> today(Player p) {
        List<Today> out = new ArrayList<>();
        if (!enabled()) {
            return out;
        }
        PlayerPrefs.Prefs pr = ensureDay(p);
        for (var e : pr.missionProgress.entrySet()) {
            Mission m = find(e.getKey());
            if (m != null) {
                out.add(new Today(m, Math.min(m.target(), e.getValue()), pr.missionsDone.contains(m.id())));
            }
        }
        return out;
    }

    /** Suma progreso a una misión de hoy (si la tiene) y la paga al completarla. */
    public void progress(Player p, String id, int amount) {
        if (!enabled() || amount <= 0 || p == null || !p.isOnline()) {
            return;
        }
        PlayerPrefs.Prefs pr = ensureDay(p);
        Integer now = pr.missionProgress.get(id);
        Mission m = find(id);
        if (now == null || m == null || pr.missionsDone.contains(id)) {
            return;
        }
        int value = Math.min(m.target(), now + amount);
        pr.missionProgress.put(id, value);
        plugin.prefs().changed();
        if (value < m.target()) {
            if (m.target() > 1 && (value == m.target() / 2 || m.target() - value <= 2)) {
                p.sendActionBar(Msg.get("mission-progress", "mission", m.text(),
                        "value", String.valueOf(value), "target", String.valueOf(m.target())));
            }
            return;
        }
        pr.missionsDone.add(id);
        pr.missionsTotal++;
        pr.petals += m.petals();
        pr.petalsEarned += m.petals();
        Msg.send(p, "mission-done", "mission", m.text(), "petals", String.valueOf(m.petals()));
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.6f, 1.6f);
        if (!pr.missionsBonus && pr.missionsDone.size() >= pr.missionProgress.size()) {
            pr.missionsBonus = true;
            int boxes = bonusBoxes();
            Msg.send(p, "missions-all-done", "boxes", Msg.boxes(boxes));
            plugin.boxes().give(p, boxes, false);
            p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.6f, 1.2f);
        }
        plugin.prefs().changed();
        plugin.achievements().check(p);
    }

    /** Cada minuto: misión de tiempo en el lobby. */
    public void tickMinute() {
        for (Player p : plugin.world().getPlayers()) {
            progress(p, "time", 1);
        }
    }

    public String summary(Player p) {
        List<Today> list = today(p);
        long done = list.stream().filter(Today::done).count();
        return done + "/" + list.size();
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
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
        it.setItemMeta(meta);
        return it;
    }

    static String bar(int value, int target) {
        int filled = target <= 0 ? 10 : Math.round(value * 10f / target);
        return "<green>" + "■".repeat(filled) + "<dark_gray>" + "■".repeat(10 - filled);
    }

    public void open(Player p) {
        if (plugin.menus().bedrock(p)) {
            BedrockForms.missions(plugin, p);
            return;
        }
        List<Today> list = today(p);
        PlayerPrefs.Prefs pr = plugin.prefs().get(p.getUniqueId());
        Menu m = new Menu(4, Msg.raw("missions-title")).fill(item(Material.BLACK_STAINED_GLASS_PANE, " ", null, false));
        m.set(4, item(Material.CLOCK, "<color:#F4C430><bold>Misiones de hoy", List.of(
                "<gray>Completadas: <white>" + summary(p),
                "<gray>Cambian en <white>" + plugin.rewards().timeLeft(),
                "<gray>Si haces las " + list.size() + ": <color:#B57EDC>" + Msg.boxes(bonusBoxes()),
                "",
                "<gray>Misiones completadas en total: <white>" + pr.missionsTotal), false), null);
        int[] slots = list.size() <= 3 ? new int[]{11, 13, 15} : new int[]{10, 12, 14, 16, 22};
        for (int i = 0; i < list.size() && i < slots.length; i++) {
            Today t = list.get(i);
            m.set(slots[i], item(t.done() ? Material.LIME_DYE : Material.PAPER,
                    (t.done() ? "<green><bold>✔ " : "<white><bold>") + t.mission().text(), List.of(
                            bar(t.progress(), t.mission().target()) + " <gray>" + t.progress() + "/" + t.mission().target(),
                            "<gray>Premio: <color:#F4B6C8>" + t.mission().petals() + " pétalos ❀",
                            "",
                            t.done() ? "<green>¡Completada!" : "<dark_gray>Se completa sola al hacerla"), t.done()), null);
        }
        int have = plugin.achievements().unlockedCount(p);
        m.set(31, item(Material.GOLDEN_APPLE, "<color:#F4C430><bold>Logros", List.of(
                "<gray>Conseguidos: <white>" + have + "/" + plugin.achievements().total(),
                "<gray>Cada logro da pétalos y algunos, cajas.",
                "",
                "<yellow>Clic para verlos"), false), pl -> plugin.achievements().open(pl));
        m.set(27, item(Material.ARROW, "<gray>Volver", null, false), pl -> plugin.menus().openProfile(pl));
        p.openInventory(m.getInventory());
        p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.3f);
    }

    /** Recordatorio al entrar si tiene misiones pendientes. */
    public void remind(Player p) {
        if (!enabled()) {
            return;
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!p.isOnline()) {
                return;
            }
            List<Today> list = today(p);
            long pending = list.stream().filter(t -> !t.done()).count();
            if (pending > 0) {
                plugin.joinDigest().add(p, "missions-reminder", "pending", Msg.count(pending, "misión pendiente", "misiones pendientes"));
            }
        }, 100L);
    }
}
