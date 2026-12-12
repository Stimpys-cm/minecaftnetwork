package com.minecaftnetwork.survival;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Monster;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

/**
 * Reliquias y Runas (GDD › Capa RPG). Una reliquia es una pieza vanilla (casco, peto, pantalones, botas, arco o espada)
 * con una Runa fija guardada en el PDC ({@code networksurvival:relic-rune}). Las runas dan efectos de utilidad, nunca
 * daño: cuentan como mucho {@code reliquias.max-activas} (2) y se apagan en PvP (con marca de combate). Caen en la
 * Pesadilla, de los jefes y en la raid de temporada; si el inventario está lleno van al buzón.
 *
 * <p>Runas: raices (botas: los monstruos no te empujan), luciernaga (casco: brillas 5 s al recibir daño de un
 * monstruo), eco (arco: la flecha marca al objetivo 3 s), savia (peto: matar un monstruo cura un poco), pluma
 * (pantalones: mitad de daño por caída), guia (espada: matar un monstruo marca a los monstruos cercanos).
 */
final class Relics implements Listener, TabExecutor {

    static final List<String> PIECES = List.of("casco", "peto", "pantalones", "botas", "arco", "espada");

    private final NetworkSurvival plugin;
    private final NamespacedKey runeKey;
    private final NamespacedKey ecoKey;
    private final Map<String, Long> cooldowns = new HashMap<>();
    private final Map<UUID, Long> warned = new HashMap<>();

    Relics(NetworkSurvival plugin) {
        this.plugin = plugin;
        this.runeKey = new NamespacedKey(plugin, "relic-rune");
        this.ecoKey = new NamespacedKey(plugin, "relic-eco");
    }

    private ConfigurationSection cfg() {
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("reliquias");
        return c == null ? plugin.getConfig().createSection("reliquias") : c;
    }

    boolean enabled() {
        return cfg().getBoolean("activado", true);
    }

    List<String> ids() {
        ConfigurationSection r = cfg().getConfigurationSection("runas");
        return r == null ? List.of() : new ArrayList<>(r.getKeys(false));
    }

    private ConfigurationSection rune(String id) {
        return id == null ? null : cfg().getConfigurationSection("runas." + id);
    }

    String runeOf(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) {
            return null;
        }
        return item.getItemMeta().getPersistentDataContainer().get(runeKey, PersistentDataType.STRING);
    }

    /** Runas que cuentan ahora (máximo 2; ninguna con marca de combate ni con las reliquias apagadas). */
    List<String> active(Player p) {
        if (!enabled() || (plugin.combat() != null && plugin.combat().tagged(p.getUniqueId()))) {
            return List.of();
        }
        List<String> slots = worn(p);
        int max = cfg().getInt("max-activas", 2);
        if (RelicRules.over(slots, max)) {
            long now = System.currentTimeMillis();
            if (RelicRules.ready(warned.getOrDefault(p.getUniqueId(), 0L), now, 60_000L)) {
                warned.put(p.getUniqueId(), now);
                plugin.send(p, "relic-too-many", "max", String.valueOf(max));
            }
        }
        return RelicRules.active(slots, max);
    }

    /** Runas puestas en orden: casco, peto, pantalones, botas y lo que tiene en la mano (arco o espada). */
    private List<String> worn(Player p) {
        PlayerInventory inv = p.getInventory();
        List<String> out = new ArrayList<>();
        out.add(runeOf(inv.getHelmet()));
        out.add(runeOf(inv.getChestplate()));
        out.add(runeOf(inv.getLeggings()));
        out.add(runeOf(inv.getBoots()));
        out.add(runeOf(inv.getItemInMainHand()));
        return out;
    }

    private boolean has(Player p, String rune) {
        return active(p).contains(rune);
    }

    private boolean cooldown(Player p, String rune, long ms) {
        String k = p.getUniqueId() + ":" + rune;
        long now = System.currentTimeMillis();
        if (!RelicRules.ready(cooldowns.getOrDefault(k, 0L), now, ms)) {
            return false;
        }
        cooldowns.put(k, now);
        return true;
    }

    // ---------------------------------------------------------------- crear y dar

    /** La reliquia de esa runa: la pieza vanilla del config con nombre, descripción y la runa en el PDC. */
    ItemStack create(String id) {
        ConfigurationSection r = rune(id);
        if (r == null) {
            return null;
        }
        Material m = Material.matchMaterial(r.getString("material", "IRON_BOOTS"));
        if (m == null || m.isAir()) {
            plugin.getLogger().warning("Reliquias: material no válido en reliquias.runas." + id);
            return null;
        }
        ItemStack item = new ItemStack(m);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Botanic.MM.deserialize(r.getString("reliquia", id)).decoration(TextDecoration.ITALIC, false));
        List<Component> lore = new ArrayList<>();
        lore.add(Botanic.MM.deserialize("<gold>Runa: " + r.getString("nombre", id)).decoration(TextDecoration.ITALIC, false));
        for (String line : r.getStringList("descripcion")) {
            lore.add(Botanic.MM.deserialize("<gray>" + line).decoration(TextDecoration.ITALIC, false));
        }
        lore.add(Component.empty());
        lore.add(Botanic.MM.deserialize("<dark_gray>Reliquia · máximo " + cfg().getInt("max-activas", 2) + " runas a la vez · no funciona en PvP")
                .decoration(TextDecoration.ITALIC, false));
        meta.lore(lore);
        meta.getPersistentDataContainer().set(runeKey, PersistentDataType.STRING, id);
        item.setItemMeta(meta);
        return item;
    }

    /** Da una reliquia: al inventario y, si no cabe, al buzón. */
    void give(Player p, String id, String source) {
        ItemStack item = create(id);
        if (item == null) {
            return;
        }
        Map<Integer, ItemStack> left = p.getInventory().addItem(item);
        if (!left.isEmpty() && plugin.mailbox() != null) {
            left.values().forEach(i -> plugin.mailbox().send(p.getUniqueId(), i, "reliquia"));
        }
        String name = Botanic.MM.stripTags(cfg().getString("runas." + id + ".reliquia", id));
        plugin.send(p, "relic-found", "relic", name);
        if (cfg().getBoolean("anunciar", true)) {
            for (Player o : Bukkit.getOnlinePlayers()) {
                if (!o.equals(p)) {
                    plugin.send(o, "relic-found-all", "player", p.getName(), "relic", name, "source", source);
                }
            }
        }
    }

    /**
     * Tirada de una fuente (pesadilla, jefe, raid). level: nivel de Pesadilla (0 en las demás). Las runas posibles
     * son las de {@code reliquias.fuentes.<fuente>.runas} o, si está vacío, todas.
     */
    void roll(Player p, String source, int level) {
        if (!enabled() || p == null || !p.isOnline()) {
            return;
        }
        ConfigurationSection s = cfg().getConfigurationSection("fuentes." + source);
        if (s == null) {
            return;
        }
        double chance = "pesadilla".equals(source)
                ? RelicRules.nightmareChance(s.getDouble("probabilidad", 0.10), s.getDouble("por-nivel", 0.03), level)
                : s.getDouble("probabilidad", 0.10);
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        if (!RelicRules.drops(chance, rnd.nextDouble())) {
            return;
        }
        List<String> pool = new ArrayList<>(s.getStringList("runas"));
        pool.removeIf(r -> rune(r) == null);
        if (pool.isEmpty()) {
            pool = ids();
        }
        String id = RelicRules.pick(pool, rnd.nextDouble());
        if (id != null) {
            give(p, id, s.getString("nombre", source));
        }
    }

    // ---------------------------------------------------------------- efectos (solo PvE)

    private static Player playerOf(Entity damager) {
        if (damager instanceof Player p) {
            return p;
        }
        if (damager instanceof Projectile pr && pr.getShooter() instanceof Player p) {
            return p;
        }
        return null;
    }

    /** raices y luciernaga: golpes de monstruos (nunca de jugadores). */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHurt(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof Player p) || playerOf(e.getDamager()) != null) {
            return;
        }
        List<String> act = active(p);
        if (act.isEmpty()) {
            return;
        }
        if (act.contains("raices")) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (p.isOnline()) {
                    Vector v = p.getVelocity();
                    p.setVelocity(new Vector(0, Math.min(0, v.getY()), 0));
                }
            });
        }
        if (act.contains("luciernaga") && cooldown(p, "luciernaga", cfg().getLong("luciernaga.espera-segundos", 10) * 1000L)) {
            p.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, cfg().getInt("luciernaga.segundos", 5) * 20, 0, false, false, true));
            p.getWorld().spawnParticle(Particle.GLOW, p.getLocation().add(0, 1, 0), 12, 0.4, 0.6, 0.4, 0);
        }
    }

    /** eco: la flecha de un arco con la runa queda marcada; si da a un mob (no jugador), lo marca. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onShoot(EntityShootBowEvent e) {
        if (e.getEntity() instanceof Player p && "eco".equals(runeOf(e.getBow())) && active(p).contains("eco")) {
            e.getProjectile().getPersistentDataContainer().set(ecoKey, PersistentDataType.BYTE, (byte) 1);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEcoHit(EntityDamageByEntityEvent e) {
        if (e.getDamager() instanceof Projectile pr && pr.getPersistentDataContainer().has(ecoKey)
                && e.getEntity() instanceof LivingEntity le && !(le instanceof Player)) {
            le.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, cfg().getInt("eco.segundos", 3) * 20, 0, false, false, false));
        }
    }

    /** savia y guia: al matar un monstruo. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onKill(EntityDeathEvent e) {
        if (!(e.getEntity() instanceof Monster m) || !(m.getKiller() instanceof Player p)) {
            return;
        }
        List<String> act = active(p);
        if (act.isEmpty()) {
            return;
        }
        if (act.contains("savia") && cooldown(p, "savia", cfg().getLong("savia.espera-segundos", 5) * 1000L)) {
            AttributeInstance max = p.getAttribute(Attribute.MAX_HEALTH);
            double cap = max == null ? 20 : max.getValue();
            p.setHealth(Math.min(cap, p.getHealth() + cfg().getDouble("savia.curacion", 2)));
            p.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, p.getLocation().add(0, 1, 0), 8, 0.4, 0.5, 0.4, 0);
        }
        if (act.contains("guia") && cooldown(p, "guia", cfg().getLong("guia.espera-segundos", 8) * 1000L)) {
            double r = cfg().getDouble("guia.radio", 16);
            for (Entity near : m.getNearbyEntities(r, r / 2, r)) {
                if (near instanceof Monster other && !other.isDead()) {
                    other.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, cfg().getInt("guia.segundos", 3) * 20, 0, false, false, false));
                }
            }
        }
    }

    /** pluma: mitad del daño por caída (con marca de combate no cuenta). */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFall(EntityDamageEvent e) {
        if (e.getCause() == EntityDamageEvent.DamageCause.FALL && e.getEntity() instanceof Player p && has(p, "pluma")) {
            e.setDamage(e.getDamage() * Math.max(0, Math.min(1, cfg().getDouble("pluma.multiplicador", 0.5))));
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        warned.remove(id);
        cooldowns.keySet().removeIf(k -> k.startsWith(id + ":"));
    }

    // ---------------------------------------------------------------- /reliquias

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] args) {
        if (!(s instanceof Player p)) {
            plugin.send(s, "only-players");
            return true;
        }
        if (!enabled()) {
            plugin.send(p, "relic-off");
            return true;
        }
        List<String> act = active(p);
        List<String> worn = worn(p);
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<gold>Reliquias y Runas";
            }

            @Override
            List<String> text(Player viewer) {
                List<String> out = new ArrayList<>();
                out.add("Las runas dan ayudas, nunca más daño. Cuentan " + cfg().getInt("max-activas", 2) + " a la vez y no funcionan en PvP.");
                out.add("Caen en la Pesadilla, de los jefes y en la raid.");
                for (String id : ids()) {
                    ConfigurationSection r = rune(id);
                    out.add(Botanic.MM.stripTags(r.getString("nombre", id)) + " (" + r.getString("pieza", "?") + "): "
                            + String.join(" ", r.getStringList("descripcion")));
                }
                return out;
            }

            @Override
            List<Button> buttons(Player viewer) {
                List<Button> out = new ArrayList<>();
                for (String id : worn) {
                    if (id == null || rune(id) == null || out.stream().anyMatch(b -> b.label().contains(rune(id).getString("nombre", id)))) {
                        continue;
                    }
                    boolean on = act.contains(id);
                    ItemStack icon = create(id);
                    out.add(new Button((on ? "<green>" : "<gray>") + rune(id).getString("nombre", id), icon == null ? Material.PAPER : icon.getType(),
                            List.of(on ? "Activa" : "No cuenta ahora (máximo o combate)"), x -> plugin.send(x, "relic-rune",
                                    "rune", Botanic.MM.stripTags(rune(id).getString("nombre", id)), "text", String.join(" ", rune(id).getStringList("descripcion")))));
                }
                if (out.isEmpty()) {
                    out.add(new Button("<gray>No llevas reliquias", Material.BARRIER, List.of("Póntelas en la armadura o en la mano"), x -> { }));
                }
                return out;
            }
        });
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] args) {
        return List.of();
    }

    /** /ns reliquia &lt;jugador&gt; &lt;runa&gt;: null si se dio, o el motivo. */
    String adminGive(String playerName, String runeId) {
        Player p = Bukkit.getPlayerExact(playerName);
        String id = runeId.toLowerCase(Locale.ROOT);
        if (p == null) {
            return "el jugador no está conectado";
        }
        if (rune(id) == null) {
            return "runa desconocida (" + String.join(", ", ids()) + ")";
        }
        give(p, id, "staff");
        return null;
    }
}
