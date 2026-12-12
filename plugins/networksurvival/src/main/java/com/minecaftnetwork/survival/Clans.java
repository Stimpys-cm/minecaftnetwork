package com.minecaftnetwork.survival;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Botanic Social: clanes (grupos de jugadores con etiqueta, chat y sin fuego amigo), aparte de las ciudades.
 * Amigos y grupos (party) ya los da NetworkCore en el proxy para toda la network; aquí no se duplican.
 *
 * <p>También bloquea el daño entre aliados (mismo clan, misma ciudad o misma nación) si
 * {@code social.fuego-amigo} es false.
 */
final class Clans implements CommandExecutor, TabCompleter, Listener {

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{3,16}");
    private static final Pattern TAG = Pattern.compile("[A-Za-z0-9]{2,5}");

    static final class Clan {
        int id;
        String name;
        String tag;
        UUID leader;
        final Map<UUID, String> members = new LinkedHashMap<>();
        long created;
    }

    private final NetworkSurvival plugin;
    private final Map<Integer, Clan> clans = new HashMap<>();
    private final Map<UUID, Integer> clanOf = new HashMap<>();
    private final Map<UUID, Integer> invites = new HashMap<>();
    private final Map<UUID, Long> inviteTime = new HashMap<>();
    private boolean loaded;

    Clans(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    Clan clanOf(UUID p) {
        Integer id = clanOf.get(p);
        return id == null ? null : clans.get(id);
    }

    void start() {
        if (!plugin.db().available()) {
            return;
        }
        try {
            plugin.db().runSync(c -> {
                try (Statement st = c.createStatement()) {
                    st.executeUpdate("""
                            CREATE TABLE IF NOT EXISTS botanic_clans (
                              id INT NOT NULL PRIMARY KEY,
                              name VARCHAR(32) NOT NULL UNIQUE,
                              tag VARCHAR(8) NOT NULL,
                              leader CHAR(36) NOT NULL,
                              created BIGINT NOT NULL
                            ) CHARACTER SET utf8mb4""");
                    st.executeUpdate("""
                            CREATE TABLE IF NOT EXISTS botanic_clan_members (
                              clan INT NOT NULL,
                              uuid CHAR(36) NOT NULL PRIMARY KEY,
                              role VARCHAR(16) NOT NULL,
                              INDEX idx_clan (clan)
                            ) CHARACTER SET utf8mb4""");
                }
                load(c);
                return null;
            }, 30);
            loaded = true;
        } catch (SQLException e) {
            plugin.getLogger().severe("No se pudieron cargar los clanes: " + e.getMessage() + ". Clanes cerrados.");
        }
    }

    private void load(Connection c) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT id, name, tag, leader, created FROM botanic_clans")) {
            while (rs.next()) {
                Clan x = new Clan();
                x.id = rs.getInt(1);
                x.name = rs.getString(2);
                x.tag = rs.getString(3);
                x.leader = UUID.fromString(rs.getString(4));
                x.created = rs.getLong(5);
                clans.put(x.id, x);
            }
        }
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT clan, uuid, role FROM botanic_clan_members")) {
            while (rs.next()) {
                Clan x = clans.get(rs.getInt(1));
                if (x != null) {
                    UUID u = UUID.fromString(rs.getString(2));
                    x.members.put(u, rs.getString(3));
                    clanOf.put(u, x.id);
                }
            }
        }
    }

    private void save(Clan x) {
        int id = x.id;
        String name = x.name;
        String tag = x.tag;
        String leader = x.leader.toString();
        long created = x.created;
        Map<UUID, String> members = new HashMap<>(x.members);
        plugin.db().write("clan " + name, c -> BotanicDb.transaction(c, conn -> {
            try (PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO botanic_clans (id, name, tag, leader, created) VALUES (?, ?, ?, ?, ?)
                    ON DUPLICATE KEY UPDATE name = VALUES(name), tag = VALUES(tag), leader = VALUES(leader)""")) {
                ps.setInt(1, id);
                ps.setString(2, name);
                ps.setString(3, tag);
                ps.setString(4, leader);
                ps.setLong(5, created);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement("DELETE FROM botanic_clan_members WHERE clan = ?")) {
                ps.setInt(1, id);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement("INSERT INTO botanic_clan_members (clan, uuid, role) VALUES (?, ?, ?)")) {
                for (Map.Entry<UUID, String> m : members.entrySet()) {
                    ps.setInt(1, id);
                    ps.setString(2, m.getKey().toString());
                    ps.setString(3, m.getValue());
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            return null;
        }));
    }

    private void delete(int id) {
        plugin.db().write("borrar clan", c -> BotanicDb.transaction(c, conn -> {
            for (String sql : new String[]{"DELETE FROM botanic_clan_members WHERE clan = ?", "DELETE FROM botanic_clans WHERE id = ?"}) {
                try (PreparedStatement ps = conn.prepareStatement(sql)) {
                    ps.setInt(1, id);
                    ps.executeUpdate();
                }
            }
            return null;
        }));
    }

    private Clan byName(String n) {
        for (Clan c : clans.values()) {
            if (c.name.equalsIgnoreCase(n)) {
                return c;
            }
        }
        return null;
    }

    private static String nameOf(UUID id) {
        OfflinePlayer o = Bukkit.getOfflinePlayer(id);
        return o.getName() == null ? id.toString().substring(0, 8) : o.getName();
    }

    // ------------------------------------------------------------------ comandos

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] args) {
        if (!(s instanceof Player p)) {
            plugin.send(s, "only-players");
            return true;
        }
        if (!plugin.getConfig().getBoolean("clanes.activado", true) || !loaded) {
            plugin.send(p, "city-closed");
            return true;
        }
        if (cmd.getName().equalsIgnoreCase("cc")) {
            chat(p, args, 0);
            return true;
        }
        Clan mine = clanOf(p.getUniqueId());
        boolean leader = mine != null && mine.leader.equals(p.getUniqueId());
        String sub = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "info";
        switch (sub) {
            case "crear" -> {
                if (mine != null) {
                    plugin.send(p, "clan-already");
                    return true;
                }
                if (args.length < 3 || !NAME.matcher(args[1]).matches() || !TAG.matcher(args[2]).matches()) {
                    plugin.send(p, "clan-bad-name");
                    return true;
                }
                if (byName(args[1]) != null) {
                    plugin.send(p, "city-name-taken");
                    return true;
                }
                double price = Math.max(0, plugin.getConfig().getDouble("clanes.coste-fundar", 1000));
                if (price > 0 && !plugin.shop().withdraw(p, price, "clan-fundar", args[1])) {
                    plugin.send(p, "shop-no-money", "price", plugin.shop().money(price), "balance", plugin.shop().money(plugin.shop().balance(p)));
                    return true;
                }
                Clan x = new Clan();
                x.id = clans.keySet().stream().mapToInt(Integer::intValue).max().orElse(0) + 1;
                x.name = args[1];
                x.tag = args[2].toUpperCase(Locale.ROOT);
                x.leader = p.getUniqueId();
                x.members.put(p.getUniqueId(), "lider");
                x.created = System.currentTimeMillis();
                clans.put(x.id, x);
                clanOf.put(p.getUniqueId(), x.id);
                save(x);
                plugin.send(p, "clan-created", "clan", x.name, "tag", x.tag);
            }
            case "invitar" -> {
                if (!leader || args.length < 2) {
                    plugin.send(p, leader ? "usage" : "city-no-rights", "usage", "/clan invitar <jugador>");
                    return true;
                }
                Player t = Bukkit.getPlayerExact(args[1]);
                if (t == null) {
                    plugin.send(p, "player-not-found", "player", args[1]);
                    return true;
                }
                if (clanOf(t.getUniqueId()) != null) {
                    plugin.send(p, "clan-target-has", "player", t.getName());
                    return true;
                }
                int max = plugin.getConfig().getInt("clanes.maximo-miembros", 20);
                if (mine.members.size() >= max) {
                    plugin.send(p, "city-full", "max", String.valueOf(max));
                    return true;
                }
                invites.put(t.getUniqueId(), mine.id);
                inviteTime.put(t.getUniqueId(), System.currentTimeMillis());
                plugin.send(p, "city-invited", "player", t.getName());
                plugin.send(t, "clan-invite", "clan", mine.name, "player", p.getName());
            }
            case "unirse" -> {
                if (mine != null) {
                    plugin.send(p, "clan-already");
                    return true;
                }
                Integer id = invites.remove(p.getUniqueId());
                Long at = inviteTime.remove(p.getUniqueId());
                Clan x = id == null ? null : clans.get(id);
                if (x == null || at == null || System.currentTimeMillis() - at > 300_000L) {
                    plugin.send(p, "city-no-invite");
                    return true;
                }
                x.members.put(p.getUniqueId(), "miembro");
                clanOf.put(p.getUniqueId(), x.id);
                save(x);
                broadcast(x, "clan-joined", "player", p.getName(), "clan", x.name);
            }
            case "salir" -> {
                if (mine == null || leader) {
                    plugin.send(p, mine == null ? "clan-none" : "clan-leader-cant-leave");
                    return true;
                }
                mine.members.remove(p.getUniqueId());
                clanOf.remove(p.getUniqueId());
                save(mine);
                plugin.send(p, "clan-left", "clan", mine.name);
                broadcast(mine, "clan-member-left", "player", p.getName(), "clan", mine.name);
            }
            case "expulsar" -> {
                if (!leader || args.length < 2) {
                    plugin.send(p, "city-no-rights");
                    return true;
                }
                UUID t = null;
                for (UUID m : mine.members.keySet()) {
                    if (nameOf(m).equalsIgnoreCase(args[1]) && !m.equals(mine.leader)) {
                        t = m;
                    }
                }
                if (t == null) {
                    plugin.send(p, "player-not-found", "player", args[1]);
                    return true;
                }
                mine.members.remove(t);
                clanOf.remove(t);
                save(mine);
                broadcast(mine, "clan-member-left", "player", nameOf(t), "clan", mine.name);
                Player tp = Bukkit.getPlayer(t);
                if (tp != null) {
                    plugin.send(tp, "clan-left", "clan", mine.name);
                }
            }
            case "disolver" -> {
                if (!leader) {
                    plugin.send(p, "city-no-rights");
                } else if (args.length < 2 || !args[1].equalsIgnoreCase("confirmar")) {
                    plugin.send(p, "clan-disband-confirm", "clan", mine.name);
                } else {
                    broadcast(mine, "clan-disbanded", "clan", mine.name);
                    for (UUID m : mine.members.keySet()) {
                        clanOf.remove(m);
                    }
                    clans.remove(mine.id);
                    delete(mine.id);
                }
            }
            case "c", "chat" -> chat(p, args, 1);
            case "lista" -> {
                if (clans.isEmpty()) {
                    plugin.send(p, "clan-none");
                    return true;
                }
                for (Clan c : clans.values()) {
                    p.sendMessage(Botanic.MM.deserialize("<dark_gray>» <white>[" + c.tag + "] " + Botanic.MM.escapeTags(c.name)
                            + "</white> <gray>· " + c.members.size() + " miembros"));
                }
            }
            default -> {
                Clan x = args.length > 1 ? byName(args[1]) : mine;
                if (x == null) {
                    plugin.send(p, "clan-help");
                    return true;
                }
                List<String> names = new ArrayList<>();
                for (UUID m : x.members.keySet()) {
                    names.add((m.equals(x.leader) ? "★" : "") + nameOf(m));
                }
                p.sendMessage(Botanic.MM.deserialize("<dark_green><bold>[" + x.tag + "] " + Botanic.MM.escapeTags(x.name)
                        + "</bold></dark_green> <gray>· " + x.members.size() + " miembros: <white>" + Botanic.MM.escapeTags(String.join(", ", names))));
            }
        }
        return true;
    }

    private void chat(Player p, String[] args, int from) {
        Clan x = clanOf(p.getUniqueId());
        if (x == null) {
            plugin.send(p, "clan-none");
            return;
        }
        if (args.length <= from) {
            plugin.send(p, "usage", "usage", "/cc <mensaje>");
            return;
        }
        String msg = String.join(" ", Arrays.copyOfRange(args, from, args.length));
        for (UUID m : x.members.keySet()) {
            Player o = Bukkit.getPlayer(m);
            if (o != null) {
                plugin.send(o, "clan-chat", "tag", x.tag, "player", p.getName(), "message", msg);
            }
        }
    }

    private void broadcast(Clan x, String key, String... pairs) {
        for (UUID m : x.members.keySet()) {
            Player o = Bukkit.getPlayer(m);
            if (o != null) {
                plugin.send(o, key, pairs);
            }
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] args) {
        List<String> out = new ArrayList<>();
        if (cmd.getName().equalsIgnoreCase("cc")) {
            return out;
        }
        if (args.length == 1) {
            out.addAll(List.of("info", "crear", "invitar", "unirse", "salir", "expulsar", "lista", "c", "disolver"));
        } else if (args.length == 2 && args[0].equalsIgnoreCase("invitar")) {
            Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
        } else if (args.length == 2 && args[0].equalsIgnoreCase("info")) {
            clans.values().forEach(c -> out.add(c.name));
        }
        String last = args.length == 0 ? "" : args[args.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(o -> !o.toLowerCase(Locale.ROOT).startsWith(last));
        return out;
    }

    // ------------------------------------------------------------------ fuego amigo

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent e) {
        if (plugin.getConfig().getBoolean("social.fuego-amigo", false) || !(e.getEntity() instanceof Player victim)) {
            return;
        }
        Entity d = e.getDamager();
        Player attacker = d instanceof Player p ? p : d instanceof Projectile pr && pr.getShooter() instanceof Player p2 ? p2 : null;
        if (attacker == null || attacker.equals(victim)) {
            return;
        }
        Clan a = clanOf(attacker.getUniqueId());
        boolean sameClan = a != null && a.members.containsKey(victim.getUniqueId());
        boolean allies = plugin.cities() != null && plugin.cities().allies(attacker.getUniqueId(), victim.getUniqueId());
        if (!allies && plugin.cityLands() != null) {   // T3.3: misma ciudad nueva
            CityLands.CityInfo ca = plugin.cityLands().cityOf(attacker.getUniqueId());
            allies = ca != null && ca.members().containsKey(victim.getUniqueId());
        }
        if (sameClan || allies) {
            e.setCancelled(true);
        }
    }
}
