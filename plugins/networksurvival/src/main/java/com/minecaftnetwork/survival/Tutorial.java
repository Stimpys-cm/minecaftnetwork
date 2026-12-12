package com.minecaftnetwork.survival;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;

/**
 * Tutorial "Brote" (T2.8): 10 pasos con el Guía de viajes por todos los aldeanos del pueblo ({@code tutorial.pasos}).
 * Empieza solo la primera vez que alguien entra; los demás pueden empezarlo con /brote. Se guarda en
 * {@code missions_active} (ranura 20, clave "brote", progress = pasos hechos). Cada paso paga un poco; al terminar se da
 * la primera herramienta. Los disparadores son "npc:&lt;id&gt;" (tocar ese aldeano) y "accion:habilidad" / "accion:vender".
 */
final class Tutorial implements Listener, TabExecutor {

    static final int SLOT = 20;
    static final String KEY = "brote";

    record Step(String trigger, String text, double money) {}

    private final NetworkSurvival plugin;
    /** Progreso de los jugadores cargados que tienen la cadena (sin fila = no la empezó). */
    private final Map<UUID, Integer> progress = new ConcurrentHashMap<>();
    private final Set<UUID> loaded = ConcurrentHashMap.newKeySet();
    private final Set<UUID> busy = new HashSet<>();

    Tutorial(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    private AsyncDb db() {
        return plugin.dataLayer() == null ? null : plugin.dataLayer().db();
    }

    private boolean enabled() {
        return plugin.getConfig().getBoolean("tutorial.activo", true) && db() != null;
    }

    void start() {
        Bukkit.getOnlinePlayers().forEach(p -> load(p, false));
    }

    List<Step> steps() {
        List<Step> out = new ArrayList<>();
        for (Map<?, ?> m : plugin.getConfig().getMapList("tutorial.pasos")) {
            Object t = m.get("disparador");
            Object x = m.get("texto");
            Object d = m.get("dinero");
            if (t != null && x != null) {
                out.add(new Step(String.valueOf(t), String.valueOf(x), d instanceof Number n ? n.doubleValue() : 0));
            }
        }
        return out;
    }

    private List<String> triggers() {
        return steps().stream().map(Step::trigger).toList();
    }

    // ------------------------------------------------------------------ cargar

    private void load(Player p, boolean firstJoin) {
        AsyncDb db = db();
        UUID id = p.getUniqueId();
        if (db == null) {
            return;
        }
        db.onMain(db.query(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT progress FROM missions_active WHERE uuid = ? AND slot = ? AND mission_key = ?")) {
                ps.setBytes(1, EconomyStore.bytes(id));
                ps.setInt(2, SLOT);
                ps.setString(3, KEY);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getInt(1) : -1;
                }
            }
        }), prog -> {
            if (!p.isOnline()) {
                return;
            }
            loaded.add(id);
            if (prog >= 0) {
                progress.put(id, prog);
                if (!TutorialRules.done(prog, steps().size())) {
                    remind(p, prog);
                }
            } else if (TutorialRules.autoStart(false, !firstJoin, enabled())) {
                begin(p);
            }
        }, "tutorial de " + id);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        boolean first = !p.hasPlayedBefore();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline()) {
                load(p, first);
            }
        }, 60L);   // que vea primero el mensaje de bienvenida
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        progress.remove(e.getPlayer().getUniqueId());
        loaded.remove(e.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ empezar, avanzar, saltar

    private void begin(Player p) {
        UUID id = p.getUniqueId();
        if (!enabled() || progress.containsKey(id) || !loaded.contains(id) || !busy.add(id)) {
            return;
        }
        int total = steps().size();
        long now = System.currentTimeMillis();
        db().query(c -> {
            try (PreparedStatement ps = c.prepareStatement("INSERT IGNORE INTO missions_active (uuid, slot, mission_key, progress, target, reward, assigned_at) "
                    + "VALUES (?, ?, ?, 0, ?, 0, ?)")) {
                ps.setBytes(1, EconomyStore.bytes(id));
                ps.setInt(2, SLOT);
                ps.setString(3, KEY);
                ps.setInt(4, total);
                ps.setTimestamp(5, new Timestamp(now));
                return ps.executeUpdate();
            }
        }).whenComplete((n, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            busy.remove(id);
            if (err != null || n == null || n != 1) {
                if (err != null) {
                    plugin.getLogger().warning("Tutorial: no se pudo empezar el de " + p.getName() + ": " + AsyncDb.unwrap(err).getMessage());
                }
                return;
            }
            progress.put(id, 0);
            if (p.isOnline()) {
                plugin.send(p, "tutorial-start");
                remind(p, 0);
            }
        }));
    }

    private void remind(Player p, int prog) {
        List<Step> s = steps();
        if (prog >= 0 && prog < s.size()) {
            plugin.send(p, "tutorial-step", "n", String.valueOf(prog + 1), "total", String.valueOf(s.size()), "text", s.get(prog).text());
        }
    }

    /** Lo llaman Npcs (npc:&lt;id&gt;), Progress (accion:habilidad) y Fun (accion:vender). Barato si no aplica. */
    void event(Player p, String event) {
        UUID id = p.getUniqueId();
        Integer prog = progress.get(id);
        if (prog == null || busy.contains(id) || !enabled()) {
            return;
        }
        List<Step> s = steps();
        int next = TutorialRules.advance(prog, event, triggers());
        if (next < 0) {
            return;
        }
        busy.add(id);
        boolean finished = TutorialRules.done(next, s.size());
        long now = System.currentTimeMillis();
        db().query(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE missions_active SET progress = ?, completed_at = ? "
                    + "WHERE uuid = ? AND slot = ? AND mission_key = ? AND progress = ?")) {
                ps.setInt(1, next);
                ps.setTimestamp(2, finished ? new Timestamp(now) : null);
                ps.setBytes(3, EconomyStore.bytes(id));
                ps.setInt(4, SLOT);
                ps.setString(5, KEY);
                ps.setInt(6, prog);
                return ps.executeUpdate();
            }
        }).whenComplete((n, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            busy.remove(id);
            if (err != null || n == null || n != 1) {
                if (err != null) {
                    plugin.getLogger().warning("Tutorial: no se pudo guardar el paso de " + p.getName() + ": " + AsyncDb.unwrap(err).getMessage());
                }
                return;
            }
            progress.put(id, next);
            if (!p.isOnline()) {
                return;
            }
            Step done = s.get(prog);
            double paid = 0;
            if (done.money() > 0 && !plugin.antiAlt().earningPaused(p)) {
                paid = plugin.shop().pay(p, done.money(), "tutorial", KEY + ":" + (prog + 1));
            }
            p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
            plugin.send(p, "tutorial-step-done", "n", String.valueOf(prog + 1), "total", String.valueOf(s.size()),
                    "money", paid > 0 ? "+" + plugin.shop().money(paid) : "");
            if (finished) {
                finish(p);
            } else {
                remind(p, next);
            }
        }));
    }

    private void finish(Player p) {
        ConfigurationSection r = plugin.getConfig().getConfigurationSection("tutorial.premio-final");
        double paid = 0;
        String tool = "";
        if (r != null) {
            if (r.getDouble("dinero", 0) > 0 && !plugin.antiAlt().earningPaused(p)) {
                paid = plugin.shop().pay(p, r.getDouble("dinero"), "tutorial", KEY + ":final");
            }
            tool = r.getString("herramienta", "");
            if (!tool.isEmpty() && plugin.tools() != null && Tools.IDS.contains(tool)) {
                ItemStack it = plugin.tools().create(tool);
                if (it != null) {
                    UUID id = p.getUniqueId();
                    p.getInventory().addItem(it).values().forEach(left -> plugin.mailbox().send(id, left, "tutorial"));
                }
            }
        }
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
        plugin.send(p, "tutorial-finished", "money", plugin.shop().money(paid), "tool", tool.isEmpty() ? "-" : tool);
    }

    private void skip(Player p) {
        UUID id = p.getUniqueId();
        Integer prog = progress.get(id);
        int total = steps().size();
        if (prog == null || TutorialRules.done(prog, total) || !busy.add(id)) {
            return;
        }
        long now = System.currentTimeMillis();
        db().query(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE missions_active SET progress = ?, completed_at = ? "
                    + "WHERE uuid = ? AND slot = ? AND mission_key = ?")) {
                ps.setInt(1, total);
                ps.setTimestamp(2, new Timestamp(now));
                ps.setBytes(3, EconomyStore.bytes(id));
                ps.setInt(4, SLOT);
                ps.setString(5, KEY);
                return ps.executeUpdate();
            }
        }).whenComplete((n, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            busy.remove(id);
            if (err == null) {
                progress.put(id, total);
                if (p.isOnline()) {
                    plugin.send(p, "tutorial-skipped");
                }
            }
        }));
    }

    // ------------------------------------------------------------------ menú y comando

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
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        return List.of();
    }

    void open(Player p) {
        if (!enabled()) {
            plugin.send(p, "tutorial-off");
            return;
        }
        UUID id = p.getUniqueId();
        if (!loaded.contains(id)) {
            load(p, false);
            plugin.send(p, "accessory-loading");
            return;
        }
        List<Step> s = steps();
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<green>Tutorial Brote";
            }

            @Override
            List<String> text(Player viewer) {
                Integer prog = progress.get(viewer.getUniqueId());
                List<String> out = new ArrayList<>();
                if (prog == null) {
                    out.add("10 pasos por el pueblo con el Guía de viajes. Cada paso paga y al final te llevas tu primera herramienta.");
                }
                for (int i = 0; i < s.size(); i++) {
                    String mark = prog == null ? "• " : i < prog ? "✔ " : i == prog ? "➤ " : "• ";
                    out.add(mark + (i + 1) + ". " + s.get(i).text());
                }
                return out;
            }

            @Override
            List<Button> buttons(Player viewer) {
                Integer prog = progress.get(viewer.getUniqueId());
                List<Button> out = new ArrayList<>();
                if (prog == null) {
                    out.add(new Button("<green>Empezar el tutorial", Material.OAK_SAPLING, List.of("Paso 1: habla con el Guía de viajes"),
                            Tutorial.this::begin));
                } else if (TutorialRules.done(prog, s.size())) {
                    out.add(new Button("<green>✔ Tutorial completado", Material.LIME_DYE, List.of("¡Bienvenido a Botanic!"), v -> { }));
                } else {
                    out.add(new Button("<yellow>Paso " + (prog + 1) + " de " + s.size(), Material.COMPASS,
                            List.of(s.get(prog).text()), v -> remind(v, progress.getOrDefault(v.getUniqueId(), 0))));
                    out.add(new Button("<red>Saltar el tutorial", Material.BARRIER, List.of("Ya conozco el pueblo", "(no paga lo que falta)"),
                            Tutorial.this::confirmSkip));
                }
                return out;
            }
        });
    }

    private void confirmSkip(Player p) {
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<red>¿Saltar el tutorial?";
            }

            @Override
            List<String> text(Player viewer) {
                return List.of("No recibirás los premios de los pasos que faltan ni la herramienta final.");
            }

            @Override
            List<Button> buttons(Player viewer) {
                return List.of(new Button("<red>Sí, saltarlo", Material.BARRIER, List.of(), Tutorial.this::skip),
                        new Button("<green>No, seguir", Material.OAK_SAPLING, List.of(), Tutorial.this::open));
            }
        });
    }
}
