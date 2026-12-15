package com.minecaftnetwork.survival;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.persistence.PersistentDataType;

/**
 * Árbol de talentos (T2.3). Cada 5 niveles de una habilidad se elige 1 de 2 talentos ({@code talentos.arbol}).
 * Las elecciones van en la tabla {@code talents}; se pueden reiniciar todas gratis una vez por temporada o pagando
 * {@code talentos.costo-reinicio}. /talentos abre el menú (cofre en Java, formulario en Bedrock). Los efectos de los
 * talentos con efecto están en {@link TalentEffects}; los demás son de texto (configurables) hasta su tarea.
 */
final class Talents implements Listener, TabExecutor {

    record Option(String id, String name, String description) {}

    private static final Map<String, Material> ICONS = Map.of("mineria", Material.IRON_PICKAXE, "tala", Material.IRON_AXE,
            "agricultura", Material.WHEAT, "pesca", Material.FISHING_ROD, "combate", Material.IRON_SWORD, "excavacion", Material.IRON_SHOVEL);

    private final NetworkSurvival plugin;
    private final Map<UUID, Map<String, Map<Integer, Character>>> chosen = new HashMap<>();
    private final Map<UUID, Set<String>> active = new HashMap<>();
    private final Set<UUID> busy = new HashSet<>();
    private final NamespacedKey engineerKey;

    Talents(NetworkSurvival plugin) {
        this.plugin = plugin;
        this.engineerKey = new NamespacedKey(plugin, "talento-ingeniero-pala");
    }

    private AsyncDb db() {
        return plugin.dataLayer() == null ? null : plugin.dataLayer().db();
    }

    private boolean enabled() {
        return plugin.getConfig().getBoolean("talentos.activo", true) && db() != null;
    }

    void start() {
        Bukkit.getOnlinePlayers().forEach(p -> load(p.getUniqueId()));
    }

    /** ¿Tiene este talento elegido? (lo usan los efectos; barato, en memoria). */
    boolean has(Player p, String id) {
        Set<String> s = active.get(p.getUniqueId());
        return s != null && s.contains(id);
    }

    // ------------------------------------------------------------------ configuración

    private ConfigurationSection skillCfg(String skill) {
        return plugin.getConfig().getConfigurationSection("talentos.arbol." + skill);
    }

    Set<Integer> tiers(String skill) {
        Set<Integer> out = new TreeSet<>();
        ConfigurationSection s = skillCfg(skill);
        if (s != null) {
            for (String k : s.getKeys(false)) {
                try {
                    int t = Integer.parseInt(k);
                    if (TalentRules.isTierLevel(t, Progress.MAX_LEVEL) && option(skill, t, 'A') != null) {
                        out.add(t);
                    }
                } catch (NumberFormatException ignored) {
                    // clave que no es un nivel
                }
            }
        }
        return out;
    }

    Option option(String skill, int tier, char choice) {
        ConfigurationSection s = skillCfg(skill);
        ConfigurationSection o = s == null ? null : s.getConfigurationSection(tier + "." + Character.toLowerCase(choice));
        if (o == null) {
            return null;
        }
        return new Option(o.getString("id", skill + "-" + tier + choice), o.getString("nombre", "?"), o.getString("descripcion", ""));
    }

    private Map<Integer, Character> chosen(UUID id, String skill) {
        return chosen.getOrDefault(id, Map.of()).getOrDefault(skill, Map.of());
    }

    private void recompute(UUID id) {
        Set<String> ids = new HashSet<>();
        chosen.getOrDefault(id, Map.of()).forEach((skill, tiers) -> tiers.forEach((t, c) -> {
            Option o = option(skill, t, c);
            if (o != null) {
                ids.add(o.id());
            }
        }));
        active.put(id, ids);
    }

    // ------------------------------------------------------------------ cargar

    private void load(UUID id) {
        AsyncDb db = db();
        if (db == null) {
            return;
        }
        db.onMain(db.query(c -> {
            Map<String, Map<Integer, Character>> out = new HashMap<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT skill, tier, choice FROM talents WHERE uuid = ?")) {
                ps.setBytes(1, EconomyStore.bytes(id));
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.computeIfAbsent(rs.getString(1).toLowerCase(Locale.ROOT), k -> new TreeMap<>())
                                .put(rs.getInt(2), rs.getString(3).charAt(0));
                    }
                }
            }
            return out;
        }), map -> {
            if (Bukkit.getPlayer(id) == null) {
                return;
            }
            chosen.put(id, map);
            recompute(id);
            Player p = Bukkit.getPlayer(id);
            if (p != null && anyPending(p)) {
                plugin.send(p, "talent-pending");
            }
        }, "talentos de " + id);
    }

    private boolean anyPending(Player p) {
        for (String skill : Progress.SKILLS.keySet()) {
            if (!TalentRules.pending(plugin.progress().level(p, skill), tiers(skill), chosen(p.getUniqueId(), skill)).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /** Al subir de nivel: aviso si se abrió una elección. */
    void levelUp(Player p, String skill, int level) {
        if (enabled() && tiers(skill).contains(level) && !chosen(p.getUniqueId(), skill).containsKey(level)) {
            plugin.send(p, "talent-unlocked", "habilidad", Progress.SKILLS.get(skill), "nivel", String.valueOf(level));
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        load(e.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        chosen.remove(e.getPlayer().getUniqueId());
        active.remove(e.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ elegir y reiniciar

    void choose(Player p, String skill, int tier, char choice) {
        UUID id = p.getUniqueId();
        Option o = option(skill, tier, choice);
        Map<Integer, Character> mine = chosen(id, skill);
        if (!enabled() || o == null || !TalentRules.validChoice(choice, option(skill, tier, 'B') != null)
                || !TalentRules.canChoose(plugin.progress().level(p, skill), tier, tiers(skill), mine) || !busy.add(id)) {
            plugin.send(p, "talent-cannot");
            return;
        }
        long now = System.currentTimeMillis();
        db().query(c -> {
            try (PreparedStatement ps = c.prepareStatement("INSERT IGNORE INTO talents (uuid, skill, tier, choice, chosen_at) VALUES (?, ?, ?, ?, ?)")) {
                ps.setBytes(1, EconomyStore.bytes(id));
                ps.setString(2, skill.toUpperCase(Locale.ROOT));
                ps.setInt(3, tier);
                ps.setString(4, String.valueOf(choice));
                ps.setTimestamp(5, new Timestamp(now));
                return ps.executeUpdate() == 1;
            }
        }).whenComplete((ok, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            busy.remove(id);
            if (err != null || !ok) {
                plugin.send(p, "talent-cannot");
                return;
            }
            chosen.computeIfAbsent(id, k -> new HashMap<>()).computeIfAbsent(skill, k -> new TreeMap<>()).put(tier, choice);
            recompute(id);
            if (p.isOnline()) {
                plugin.send(p, "talent-chosen", "talento", o.name(), "habilidad", Progress.SKILLS.get(skill));
                if ("ingeniero".equals(o.id())) {
                    giveEngineerShovel(p);
                }
            }
        }));
    }

    /** Ingeniero: una pala excavadora nivel II gratis, una sola vez por jugador (aunque reinicie). */
    private void giveEngineerShovel(Player p) {
        var pdc = p.getPersistentDataContainer();
        if (pdc.has(engineerKey) || plugin.tools() == null) {
            return;
        }
        pdc.set(engineerKey, PersistentDataType.BYTE, (byte) 1);
        var shovel = plugin.tools().withLevel(plugin.tools().create("pala"), "pala", 2);
        p.getInventory().addItem(shovel).values().forEach(left -> plugin.mailbox().send(p.getUniqueId(), left, "talento-ingeniero"));
        plugin.send(p, "talent-engineer-gift");
    }

    private long resetCostCents() {
        return EconomyService.cents(plugin.getConfig().getDouble("talentos.costo-reinicio", 5000));
    }

    /** Pregunta el costo (gratis si no usó el de esta temporada) y abre la confirmación. */
    private void askReset(Player p) {
        UUID id = p.getUniqueId();
        String season = plugin.progress().seasonName();
        db().onMain(db().query(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM talent_resets WHERE uuid = ? AND season = ? AND paid = 0 LIMIT 1")) {
                ps.setBytes(1, EconomyStore.bytes(id));
                ps.setString(2, season);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next();
                }
            }
        }), usedFree -> {
            long cost = TalentRules.resetCost(season, usedFree ? season : "", resetCostCents());
            if (p.isOnline()) {
                plugin.menus().open(p, confirmReset(cost));
            }
        }, "costo de reiniciar talentos");
    }

    private void reset(Player p, long cost) {
        UUID id = p.getUniqueId();
        if (!busy.add(id)) {
            return;
        }
        double dollars = EconomyService.dollars(cost);
        if (cost > 0 && !plugin.shop().withdraw(p, dollars, "talentos-reinicio", "")) {
            busy.remove(id);
            plugin.send(p, "shop-no-money", "price", plugin.shop().money(dollars), "balance", plugin.shop().money(plugin.shop().balance(p)));
            return;
        }
        String season = plugin.progress().seasonName();
        long now = System.currentTimeMillis();
        db().transaction(c -> {
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM talents WHERE uuid = ?")) {
                ps.setBytes(1, EconomyStore.bytes(id));
                ps.executeUpdate();
            }
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO talent_resets (uuid, season, reset_at, paid) VALUES (?, ?, ?, ?)")) {
                ps.setBytes(1, EconomyStore.bytes(id));
                ps.setString(2, season);
                ps.setTimestamp(3, new Timestamp(now));
                ps.setLong(4, cost);
                ps.executeUpdate();
            }
            return null;
        }).whenComplete((v, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            busy.remove(id);
            if (err != null) {
                if (cost > 0) {
                    plugin.shop().payOffline(p, dollars, "talentos-reembolso", "");
                }
                plugin.getLogger().warning("Talentos: no se pudo reiniciar a " + p.getName() + ": " + AsyncDb.unwrap(err).getMessage());
                plugin.send(p, "talent-cannot");
                return;
            }
            chosen.remove(id);
            active.remove(id);
            if (p.isOnline()) {
                chosen.put(id, new HashMap<>());
                recompute(id);
                plugin.send(p, "talent-reset", "costo", cost == 0 ? "gratis" : plugin.shop().money(dollars));
            }
        }));
    }

    // ------------------------------------------------------------------ menús

    void open(Player p) {
        if (!enabled()) {
            plugin.send(p, "talent-off");
            return;
        }
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<dark_green>Talentos";
            }

            @Override
            List<String> text(Player viewer) {
                return List.of("Cada 5 niveles de una habilidad eliges 1 de 2 talentos.",
                        "Puedes reiniciarlos gratis una vez por temporada.");
            }

            @Override
            List<Button> buttons(Player viewer) {
                List<Button> out = new ArrayList<>();
                for (Map.Entry<String, String> s : Progress.SKILLS.entrySet()) {
                    String skill = s.getKey();
                    int level = plugin.progress().level(viewer, skill);
                    boolean pending = !TalentRules.pending(level, tiers(skill), chosen(viewer.getUniqueId(), skill)).isEmpty();
                    List<String> desc = new ArrayList<>();
                    chosen(viewer.getUniqueId(), skill).forEach((t, c) -> {
                        Option o = option(skill, t, c);
                        desc.add("Nivel " + t + ": " + (o == null ? "?" : o.name()));
                    });
                    if (pending) {
                        desc.add("¡Tienes una elección pendiente!");
                    }
                    out.add(new Button((pending ? "<gold>" : "<green>") + s.getValue() + " <gray>(nivel " + level + ")",
                            ICONS.getOrDefault(skill, Material.BOOK), desc, pl -> openSkill(pl, skill)));
                }
                out.add(new Button("<red>Reiniciar talentos", Material.BARRIER, List.of("Gratis una vez por temporada"), Talents.this::askReset));
                return out;
            }
        });
    }

    private void openSkill(Player p, String skill) {
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<dark_green>Talentos de " + Progress.SKILLS.get(skill);
            }

            @Override
            List<String> text(Player viewer) {
                List<String> lines = new ArrayList<>();
                int level = plugin.progress().level(viewer, skill);
                lines.add("Nivel " + level + " de " + Progress.MAX_LEVEL + ".");
                Map<Integer, Character> mine = chosen(viewer.getUniqueId(), skill);
                for (int t : tiers(skill)) {
                    Character c = mine.get(t);
                    Option o = c == null ? null : option(skill, t, c);
                    lines.add("Nivel " + t + ": " + (o != null ? o.name() + " (elegido)" : level >= t ? "elige uno abajo" : "se abre en el nivel " + t));
                }
                return lines;
            }

            @Override
            List<Button> buttons(Player viewer) {
                List<Button> out = new ArrayList<>();
                List<Integer> pending = TalentRules.pending(plugin.progress().level(viewer, skill), tiers(skill), chosen(viewer.getUniqueId(), skill));
                if (!pending.isEmpty()) {
                    int t = pending.get(0);
                    for (char c : new char[] {'A', 'B'}) {
                        Option o = option(skill, t, c);
                        if (o != null) {
                            out.add(new Button("<gold>Nivel " + t + ": " + o.name(), c == 'A' ? Material.LIME_DYE : Material.LIGHT_BLUE_DYE,
                                    List.of(o.description(), "Toca para elegirlo (no se cambia hasta reiniciar)."), pl -> choose(pl, skill, t, c)));
                        }
                    }
                }
                out.add(new Button("<gray>Volver", Material.ARROW, List.of(), Talents.this::open));
                return out;
            }
        });
    }

    private Menu confirmReset(long cost) {
        return new Menu() {
            @Override
            String title() {
                return "<red>¿Reiniciar talentos?";
            }

            @Override
            List<String> text(Player viewer) {
                return List.of("Se borran todos tus talentos y vuelves a elegir.",
                        "Costo: " + (cost == 0 ? "gratis (el de esta temporada)" : plugin.shop().money(EconomyService.dollars(cost))) + ".");
            }

            @Override
            List<Button> buttons(Player viewer) {
                return List.of(new Button("<red>Sí, reiniciar", Material.RED_CONCRETE, List.of(), pl -> reset(pl, cost)),
                        new Button("<gray>No", Material.ARROW, List.of(), Talents.this::open));
            }
        };
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] args) {
        if (!(s instanceof Player p)) {
            plugin.send(s, "only-players");
            return true;
        }
        open(p);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] args) {
        return List.of();
    }
}
