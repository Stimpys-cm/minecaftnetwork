package com.minecaftnetwork.survival;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;

/**
 * Reputación y mentoría (T3.7).
 *
 * <ul>
 *   <li><b>/gracias &lt;jugador&gt;</b>: una vez al día por persona; suma reputación visible (nunca da poder). No vale
 *   consigo mismo ni entre cuentas que parecen de la misma persona. Tabla {@code reputation_thanks}.</li>
 *   <li><b>/mentor</b>: un veterano ({@code mentoria.horas-mentor}) apadrina hasta {@code mentoria.maximo-ahijados}
 *   novatos. Hitos del novato: primera herramienta nivel II, primera mazmorra ganada y ciudadanía; cada hito paga al
 *   mentor y, con un ahijado que los cumpla todos, gana el título de mentor. Tabla {@code mentorships}.</li>
 * </ul>
 */
final class Social implements Listener, TabExecutor {

    static final List<String> MILESTONES = List.of("tool", "dungeon", "city");

    private final NetworkSurvival plugin;
    private final Map<UUID, Integer> reputation = new ConcurrentHashMap<>();
    /** novato conectado con hitos pendientes → los que le faltan. */
    private final Map<UUID, Set<String>> pending = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> invites = new HashMap<>();   // novato → mentor
    private final Map<UUID, Long> inviteTime = new HashMap<>();
    private final Set<UUID> busy = new HashSet<>();
    private BukkitTask task;

    Social(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    private AsyncDb db() {
        return plugin.dataLayer() == null ? null : plugin.dataLayer().db();
    }

    void start() {
        Bukkit.getOnlinePlayers().forEach(this::load);
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::checkCities, 20L * 60, 20L * 60);
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    int reputation(Player p) {
        return reputation.getOrDefault(p.getUniqueId(), 0);
    }

    // ------------------------------------------------------------------ cargar

    private record Loaded(int rep, Set<String> missing, int mentorDone) {}

    private void load(Player p) {
        AsyncDb db = db();
        if (db == null) {
            return;
        }
        UUID id = p.getUniqueId();
        db.onMain(db.query(c -> {
            int rep;
            try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM reputation_thanks WHERE target = ?")) {
                ps.setBytes(1, EconomyStore.bytes(id));
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    rep = rs.getInt(1);
                }
            }
            Set<String> missing = null;
            try (PreparedStatement ps = c.prepareStatement("SELECT tool_at, dungeon_at, city_at FROM mentorships WHERE mentee = ?")) {
                ps.setBytes(1, EconomyStore.bytes(id));
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        missing = new HashSet<>();
                        for (int i = 0; i < 3; i++) {
                            if (rs.getTimestamp(i + 1) == null) {
                                missing.add(MILESTONES.get(i));
                            }
                        }
                    }
                }
            }
            int done;
            try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM mentorships WHERE mentor = ? AND tool_at IS NOT NULL "
                    + "AND dungeon_at IS NOT NULL AND city_at IS NOT NULL")) {
                ps.setBytes(1, EconomyStore.bytes(id));
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    done = rs.getInt(1);
                }
            }
            return new Loaded(rep, missing, done);
        }), l -> {
            if (!p.isOnline()) {
                return;
            }
            reputation.put(id, l.rep());
            if (l.missing() != null && !l.missing().isEmpty()) {
                pending.put(id, ConcurrentHashMap.newKeySet());
                pending.get(id).addAll(l.missing());
            }
            if (l.mentorDone() > 0 && plugin.titles() != null) {
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    if (p.isOnline()) {
                        plugin.titles().award(p, "mentor:guia", plugin.getConfig().getString("mentoria.titulo", "Mentor del Brote"));
                    }
                }, 40L);   // los títulos cargan a la vez
            }
        }, "reputación y mentoría de " + p.getName());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        load(e.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        reputation.remove(id);
        pending.remove(id);
    }

    // ------------------------------------------------------------------ /gracias

    private void thank(Player p, String targetName) {
        Player t = Bukkit.getPlayerExact(targetName);
        if (db() == null) {
            plugin.send(p, "social-off");
            return;
        }
        if (t == null) {
            plugin.send(p, "player-not-found", "player", targetName);
            return;
        }
        if (t.equals(p) || plugin.antiAlt().samePerson(p, t)) {
            plugin.send(p, "thanks-self");
            return;
        }
        long need = plugin.getConfig().getLong("reputacion.horas-minimas", 1) * 3600;
        long have = plugin.antiAlt().totalActive(p);
        if (have < need && !p.hasPermission(Commands.ADMIN)) {
            plugin.send(p, "thanks-new", "horas", String.valueOf(need / 3600));
            return;
        }
        if (!busy.add(p.getUniqueId())) {
            return;
        }
        UUID giver = p.getUniqueId();
        UUID target = t.getUniqueId();
        long now = System.currentTimeMillis();
        db().query(c -> {
            try (PreparedStatement ps = c.prepareStatement("INSERT IGNORE INTO reputation_thanks (giver, target, day, given_at) VALUES (?, ?, ?, ?)")) {
                ps.setBytes(1, EconomyStore.bytes(giver));
                ps.setBytes(2, EconomyStore.bytes(target));
                ps.setDate(3, java.sql.Date.valueOf(LocalDate.now()));
                ps.setTimestamp(4, new Timestamp(now));
                return ps.executeUpdate();
            }
        }).whenComplete((n, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            busy.remove(giver);
            if (err != null) {
                plugin.getLogger().warning("Gracias: no se pudo guardar: " + AsyncDb.unwrap(err).getMessage());
                return;
            }
            if (n == null || n != 1) {
                plugin.send(p, "thanks-already", "player", t.getName());
                return;
            }
            reputation.merge(target, 1, Integer::sum);
            plugin.send(p, "thanks-sent", "player", t.getName());
            if (plugin.pass() != null) {
                plugin.pass().xp(p, "gracias");   // T5.6: quien agradece
            }
            if (t.isOnline()) {
                plugin.send(t, "thanks-received", "player", p.getName(), "rep", String.valueOf(reputation.getOrDefault(target, 1)));
            }
        }));
    }

    // ------------------------------------------------------------------ mentoría

    private void invite(Player mentor, String name) {
        Player mentee = Bukkit.getPlayerExact(name);
        if (db() == null) {
            plugin.send(mentor, "social-off");
            return;
        }
        if (mentee == null || mentee.equals(mentor)) {
            plugin.send(mentor, "player-not-found", "player", name);
            return;
        }
        long mentorH = plugin.getConfig().getLong("mentoria.horas-mentor", 50) * 3600;
        long menteeMax = plugin.getConfig().getLong("mentoria.horas-novato-maximo", 10) * 3600;
        long mh = plugin.antiAlt().totalActive(mentor);
        long nh = plugin.antiAlt().totalActive(mentee);
        if (mh < mentorH && !mentor.hasPermission(Commands.ADMIN)) {
            plugin.send(mentor, "mentor-not-veteran", "horas", String.valueOf(mentorH / 3600));
            return;
        }
        if (nh >= menteeMax || plugin.antiAlt().samePerson(mentor, mentee)) {   // sin datos = MAX_VALUE: no
            plugin.send(mentor, "mentor-not-newbie", "horas", String.valueOf(menteeMax / 3600));
            return;
        }
        invites.put(mentee.getUniqueId(), mentor.getUniqueId());
        inviteTime.put(mentee.getUniqueId(), System.currentTimeMillis());
        plugin.send(mentor, "mentor-invited", "player", mentee.getName());
        plugin.send(mentee, "mentor-invite", "player", mentor.getName());
    }

    private void accept(Player mentee) {
        UUID id = mentee.getUniqueId();
        UUID mentor = invites.get(id);
        Long at = inviteTime.get(id);
        if (mentor == null || at == null || System.currentTimeMillis() - at > 5 * 60_000L) {
            plugin.send(mentee, "mentor-no-invite");
            return;
        }
        if (!busy.add(id)) {
            return;
        }
        invites.remove(id);
        inviteTime.remove(id);
        int max = plugin.getConfig().getInt("mentoria.maximo-ahijados", 3);
        long now = System.currentTimeMillis();
        db().transaction(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM mentorships WHERE mentor = ? AND "
                    + "(tool_at IS NULL OR dungeon_at IS NULL OR city_at IS NULL) FOR UPDATE")) {
                ps.setBytes(1, EconomyStore.bytes(mentor));
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    if (rs.getInt(1) >= max) {
                        return -1;
                    }
                }
            }
            try (PreparedStatement ps = c.prepareStatement("INSERT IGNORE INTO mentorships (mentee, mentor, started_at) VALUES (?, ?, ?)")) {
                ps.setBytes(1, EconomyStore.bytes(id));
                ps.setBytes(2, EconomyStore.bytes(mentor));
                ps.setTimestamp(3, new Timestamp(now));
                return ps.executeUpdate();
            }
        }).whenComplete((n, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            busy.remove(id);
            if (err != null) {
                plugin.getLogger().warning("Mentoría: no se pudo guardar: " + AsyncDb.unwrap(err).getMessage());
                return;
            }
            if (n == null || n == 0) {
                plugin.send(mentee, "mentor-already");
                return;
            }
            if (n < 0) {
                plugin.send(mentee, "mentor-full", "max", String.valueOf(max));
                return;
            }
            pending.put(id, ConcurrentHashMap.newKeySet());
            pending.get(id).addAll(MILESTONES);
            plugin.send(mentee, "mentor-accepted", "player", String.valueOf(Bukkit.getOfflinePlayer(mentor).getName()));
            Player m = Bukkit.getPlayer(mentor);
            if (m != null) {
                plugin.send(m, "mentor-accepted-mentor", "player", mentee.getName());
            }
        }));
    }

    /** Lo llaman Items (herramienta II → "tool"), Dungeons (victoria → "dungeon") y el chequeo de ciudad ("city"). */
    void milestone(Player mentee, String kind) {
        UUID id = mentee.getUniqueId();
        Set<String> miss = pending.get(id);
        if (miss == null || !miss.remove(kind) || db() == null) {
            return;
        }
        String col = switch (kind) {
            case "tool" -> "tool_at";
            case "dungeon" -> "dungeon_at";
            default -> "city_at";
        };
        long now = System.currentTimeMillis();
        db().transaction(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE mentorships SET " + col + " = ? WHERE mentee = ? AND " + col + " IS NULL")) {
                ps.setTimestamp(1, new Timestamp(now));
                ps.setBytes(2, EconomyStore.bytes(id));
                if (ps.executeUpdate() != 1) {
                    return null;
                }
            }
            try (PreparedStatement ps = c.prepareStatement("SELECT mentor, tool_at IS NOT NULL AND dungeon_at IS NOT NULL AND city_at IS NOT NULL "
                    + "FROM mentorships WHERE mentee = ?")) {
                ps.setBytes(1, EconomyStore.bytes(id));
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? new Object[]{EconomyStore.uuid(rs.getBytes(1)), rs.getBoolean(2)} : null;
                }
            }
        }).whenComplete((r, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (err != null) {
                miss.add(kind);   // se reintenta la próxima vez
                plugin.getLogger().warning("Mentoría: no se pudo guardar el hito: " + AsyncDb.unwrap(err).getMessage());
                return;
            }
            if (r == null) {
                return;
            }
            UUID mentor = (UUID) r[0];
            boolean all = (Boolean) r[1];
            if (miss.isEmpty()) {
                pending.remove(id);
            }
            double money = plugin.getConfig().getDouble("mentoria.pago-por-hito", 500);
            Player m = Bukkit.getPlayer(mentor);
            if (money > 0) {
                // es un grifo: conectado pasa por el factor de inflación; desconectado, sin él (no hay jugador)
                money = m != null ? plugin.shop().pay(m, money, "mentoria", mentee.getName() + ":" + kind)
                        : plugin.shop().payOffline(Bukkit.getOfflinePlayer(mentor), money, "mentoria", mentee.getName() + ":" + kind) ? money : 0;
            }
            if (m != null) {
                plugin.send(m, "mentor-milestone", "player", mentee.getName(), "milestone", milestoneName(kind),
                        "money", plugin.shop().money(money));
                if (plugin.pass() != null) {
                    plugin.pass().xp(m, "mentoria");   // T5.6
                }
                if (all && plugin.titles() != null) {
                    plugin.titles().award(m, "mentor:guia", plugin.getConfig().getString("mentoria.titulo", "Mentor del Brote"));
                }
            }
            if (mentee.isOnline()) {
                plugin.send(mentee, "mentee-milestone", "milestone", milestoneName(kind));
            }
        }));
    }

    private static String milestoneName(String kind) {
        return switch (kind) {
            case "tool" -> "primera herramienta nivel II";
            case "dungeon" -> "primera mazmorra";
            default -> "ciudadanía";
        };
    }

    /** Cada minuto: ¿algún ahijado conectado ya es ciudadano? */
    private void checkCities() {
        for (UUID id : List.copyOf(pending.keySet())) {
            Set<String> miss = pending.get(id);
            Player p = Bukkit.getPlayer(id);
            if (p == null || miss == null || !miss.contains("city")) {
                continue;
            }
            boolean citizen = (plugin.cities() != null && plugin.cities().cityOf(id) != null)
                    || (plugin.cityLands() != null && plugin.cityLands().isMember(id));
            if (citizen) {
                milestone(p, "city");
            }
        }
    }

    private void showMentor(Player p) {
        if (db() == null) {
            plugin.send(p, "social-off");
            return;
        }
        UUID id = p.getUniqueId();
        db().onMain(db().query(c -> {
            List<String> lines = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT mentor, mentee, tool_at, dungeon_at, city_at FROM mentorships WHERE mentor = ? OR mentee = ?")) {
                ps.setBytes(1, EconomyStore.bytes(id));
                ps.setBytes(2, EconomyStore.bytes(id));
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        UUID mentor = EconomyStore.uuid(rs.getBytes(1));
                        UUID mentee = EconomyStore.uuid(rs.getBytes(2));
                        String marks = (rs.getTimestamp(3) != null ? "✔" : "•") + " herramienta II  "
                                + (rs.getTimestamp(4) != null ? "✔" : "•") + " mazmorra  " + (rs.getTimestamp(5) != null ? "✔" : "•") + " ciudad";
                        lines.add((mentor.equals(id) ? "Ahijado: " + Bukkit.getOfflinePlayer(mentee).getName()
                                : "Tu mentor: " + Bukkit.getOfflinePlayer(mentor).getName()) + " · " + marks);
                    }
                }
            }
            return lines;
        }), lines -> {
            if (!p.isOnline()) {
                return;
            }
            plugin.menus().open(p, new Menu() {
                @Override
                String title() {
                    return "<green>Mentoría";
                }

                @Override
                List<String> text(Player viewer) {
                    List<String> out = new ArrayList<>(lines.isEmpty() ? List.of("Aún no tienes mentor ni ahijados.") : lines);
                    out.add("Veteranos (" + plugin.getConfig().getLong("mentoria.horas-mentor", 50) + " h o más): /mentor apadrinar <jugador>.");
                    out.add("Reputación: " + reputation(viewer) + " · /gracias <jugador> una vez al día.");
                    return out;
                }

                @Override
                List<Button> buttons(Player viewer) {
                    List<Button> out = new ArrayList<>();
                    if (invites.containsKey(viewer.getUniqueId())) {
                        out.add(new Button("<green>Aceptar mentor", Material.LIME_DYE, List.of(), Social.this::accept));
                    }
                    out.add(new Button("<gray>Cerrar", Material.BARRIER, List.of(), v -> v.closeInventory()));
                    return out;
                }
            });
        }, "mentoría de " + p.getName());
    }

    // ------------------------------------------------------------------ comandos

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            plugin.send(sender, "only-players");
            return true;
        }
        if (command.getName().equals("gracias")) {
            if (args.length == 0) {
                plugin.send(p, "thanks-info", "rep", String.valueOf(reputation(p)));
            } else {
                thank(p, args[0]);
            }
            return true;
        }
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "apadrinar" -> {
                if (args.length < 2) {
                    plugin.send(p, "mentor-usage");
                } else {
                    invite(p, args[1]);
                }
            }
            case "aceptar" -> accept(p);
            default -> showMentor(p);
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equals("mentor") && args.length == 1) {
            return List.of("apadrinar", "aceptar");
        }
        if ((command.getName().equals("gracias") && args.length == 1) || (command.getName().equals("mentor") && args.length == 2)) {
            List<String> out = new ArrayList<>();
            String pre = args[args.length - 1].toLowerCase(Locale.ROOT);
            for (Player o : Bukkit.getOnlinePlayers()) {
                if (o.getName().toLowerCase(Locale.ROOT).startsWith(pre)) {
                    out.add(o.getName());
                }
            }
            return out;
        }
        return List.of();
    }
}
