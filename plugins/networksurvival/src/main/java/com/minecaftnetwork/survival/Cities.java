package com.minecaftnetwork.survival;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Botanic Protection + Social: ciudades y naciones.
 *
 * <p>Una ciudad se funda sobre un terreno de GriefPrevention del fundador. El alcalde puede anexar más terrenos suyos.
 * Los ciudadanos reciben permiso de construir en todos los terrenos de la ciudad; al salir se les quita. La protección
 * sigue siendo la de GriefPrevention (no hay un segundo sistema). Cada ciudad tiene cuenta en el banco ("c:&lt;id&gt;"),
 * un punto de aparición y chat propio. Varias ciudades forman una nación; la capital la dirige.
 *
 * <p>Todo se guarda en MariaDB (botanic_cities, botanic_city_members, botanic_city_claims, botanic_nations). Sin MariaDB
 * las ciudades están cerradas.
 */
final class Cities implements CommandExecutor, TabCompleter {

    static final String MAYOR = "alcalde";
    static final String ASSISTANT = "asistente";
    static final String CITIZEN = "ciudadano";
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{3,20}");

    static final class City {
        int id;
        String name;
        UUID mayor;
        final Map<UUID, String> members = new LinkedHashMap<>();
        final Set<Long> claims = new HashSet<>();
        long coreClaim;
        Location spawn;
        int nation;
        long created;

        boolean canManage(UUID p) {
            String r = members.get(p);
            return MAYOR.equals(r) || ASSISTANT.equals(r);
        }
    }

    static final class Nation {
        int id;
        String name;
        int capital;
        long created;
    }

    private final NetworkSurvival plugin;
    private final GpBridge gp;
    private final Map<Integer, City> cities = new HashMap<>();
    private final Map<Integer, Nation> nations = new HashMap<>();
    private final Map<UUID, Integer> cityOf = new HashMap<>();
    private final Map<UUID, Integer> invites = new HashMap<>();          // jugador → ciudad
    private final Map<UUID, Long> inviteTime = new HashMap<>();
    private final Map<Integer, Integer> nationInvites = new HashMap<>(); // ciudad → nación
    private boolean loaded;

    Cities(NetworkSurvival plugin, GpBridge gp) {
        this.plugin = plugin;
        this.gp = gp;
    }

    // ------------------------------------------------------------------ consultas para otros módulos

    City cityOf(UUID p) {
        Integer id = cityOf.get(p);
        return id == null ? null : cities.get(id);
    }

    Nation nation(City c) {
        return c == null || c.nation == 0 ? null : nations.get(c.nation);
    }

    /** ¿Son aliados (misma ciudad o misma nación)? */
    boolean allies(UUID a, UUID b) {
        City ca = cityOf(a);
        City cb = cityOf(b);
        if (ca == null || cb == null) {
            return false;
        }
        return ca.id == cb.id || (ca.nation != 0 && ca.nation == cb.nation);
    }

    private boolean open(CommandSender s) {
        if (!plugin.getConfig().getBoolean("ciudades.activado", true) || !plugin.db().available() || !loaded) {
            plugin.send(s, "city-closed");
            return false;
        }
        return true;
    }

    private City byName(String name) {
        for (City c : cities.values()) {
            if (c.name.equalsIgnoreCase(name)) {
                return c;
            }
        }
        return null;
    }

    private Nation nationByName(String name) {
        for (Nation n : nations.values()) {
            if (n.name.equalsIgnoreCase(name)) {
                return n;
            }
        }
        return null;
    }

    private static String nameOf(UUID id) {
        OfflinePlayer o = Bukkit.getOfflinePlayer(id);
        return o.getName() == null ? id.toString().substring(0, 8) : o.getName();
    }

    // ------------------------------------------------------------------ base de datos

    void start() {
        if (!plugin.db().available()) {
            return;
        }
        try {
            plugin.db().runSync(c -> {
                try (Statement st = c.createStatement()) {
                    st.executeUpdate("""
                            CREATE TABLE IF NOT EXISTS botanic_cities (
                              id INT NOT NULL PRIMARY KEY,
                              name VARCHAR(32) NOT NULL UNIQUE,
                              mayor CHAR(36) NOT NULL,
                              core_claim BIGINT NOT NULL,
                              spawn VARCHAR(128) NULL,
                              nation INT NOT NULL DEFAULT 0,
                              created BIGINT NOT NULL
                            ) CHARACTER SET utf8mb4""");
                    st.executeUpdate("""
                            CREATE TABLE IF NOT EXISTS botanic_city_members (
                              city INT NOT NULL,
                              uuid CHAR(36) NOT NULL PRIMARY KEY,
                              role VARCHAR(16) NOT NULL,
                              INDEX idx_city (city)
                            ) CHARACTER SET utf8mb4""");
                    st.executeUpdate("""
                            CREATE TABLE IF NOT EXISTS botanic_city_claims (
                              city INT NOT NULL,
                              claim BIGINT NOT NULL PRIMARY KEY,
                              INDEX idx_city (city)
                            ) CHARACTER SET utf8mb4""");
                    st.executeUpdate("""
                            CREATE TABLE IF NOT EXISTS botanic_nations (
                              id INT NOT NULL PRIMARY KEY,
                              name VARCHAR(32) NOT NULL UNIQUE,
                              capital INT NOT NULL,
                              created BIGINT NOT NULL
                            ) CHARACTER SET utf8mb4""");
                }
                load(c);
                return null;
            }, 30);
            loaded = true;
            plugin.getLogger().info("Ciudades: " + cities.size() + ", naciones: " + nations.size() + ".");
        } catch (SQLException e) {
            plugin.getLogger().severe("No se pudieron cargar las ciudades: " + e.getMessage() + ". Ciudades cerradas.");
        }
    }

    /** Corre en el hilo de la base de datos mientras el principal espera (solo al encender). */
    private void load(Connection c) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT id, name, mayor, core_claim, spawn, nation, created FROM botanic_cities")) {
            while (rs.next()) {
                City x = new City();
                x.id = rs.getInt(1);
                x.name = rs.getString(2);
                x.mayor = UUID.fromString(rs.getString(3));
                x.coreClaim = rs.getLong(4);
                x.spawn = parseLocation(rs.getString(5));
                x.nation = rs.getInt(6);
                x.created = rs.getLong(7);
                cities.put(x.id, x);
            }
        }
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT city, uuid, role FROM botanic_city_members")) {
            while (rs.next()) {
                City x = cities.get(rs.getInt(1));
                if (x != null) {
                    UUID u = UUID.fromString(rs.getString(2));
                    x.members.put(u, rs.getString(3));
                    cityOf.put(u, x.id);
                }
            }
        }
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT city, claim FROM botanic_city_claims")) {
            while (rs.next()) {
                City x = cities.get(rs.getInt(1));
                if (x != null) {
                    x.claims.add(rs.getLong(2));
                }
            }
        }
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT id, name, capital, created FROM botanic_nations")) {
            while (rs.next()) {
                Nation n = new Nation();
                n.id = rs.getInt(1);
                n.name = rs.getString(2);
                n.capital = rs.getInt(3);
                n.created = rs.getLong(4);
                nations.put(n.id, n);
            }
        }
    }

    private static String formatLocation(Location l) {
        return l == null || l.getWorld() == null ? null
                : l.getWorld().getName() + ";" + l.getX() + ";" + l.getY() + ";" + l.getZ() + ";" + l.getYaw() + ";" + l.getPitch();
    }

    private static Location parseLocation(String s) {
        if (s == null || s.isEmpty()) {
            return null;
        }
        String[] p = s.split(";");
        if (p.length < 6) {
            return null;
        }
        try {
            World w = Bukkit.getWorld(p[0]);
            return w == null ? null : new Location(w, Double.parseDouble(p[1]), Double.parseDouble(p[2]), Double.parseDouble(p[3]),
                    Float.parseFloat(p[4]), Float.parseFloat(p[5]));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Guarda una ciudad completa (fila, ciudadanos y terrenos) en una transacción. */
    private void save(City x) {
        int id = x.id;
        String name = x.name;
        String mayor = x.mayor.toString();
        long core = x.coreClaim;
        String spawn = formatLocation(x.spawn);
        int nation = x.nation;
        long created = x.created;
        Map<UUID, String> members = new HashMap<>(x.members);
        Set<Long> claims = new HashSet<>(x.claims);
        plugin.db().write("ciudad " + name, c -> BotanicDb.transaction(c, conn -> {
            try (PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO botanic_cities (id, name, mayor, core_claim, spawn, nation, created) VALUES (?, ?, ?, ?, ?, ?, ?)
                    ON DUPLICATE KEY UPDATE name = VALUES(name), mayor = VALUES(mayor), core_claim = VALUES(core_claim),
                      spawn = VALUES(spawn), nation = VALUES(nation)""")) {
                ps.setInt(1, id);
                ps.setString(2, name);
                ps.setString(3, mayor);
                ps.setLong(4, core);
                ps.setString(5, spawn);
                ps.setInt(6, nation);
                ps.setLong(7, created);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement("DELETE FROM botanic_city_members WHERE city = ?")) {
                ps.setInt(1, id);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement("INSERT INTO botanic_city_members (city, uuid, role) VALUES (?, ?, ?)")) {
                for (Map.Entry<UUID, String> m : members.entrySet()) {
                    ps.setInt(1, id);
                    ps.setString(2, m.getKey().toString());
                    ps.setString(3, m.getValue());
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            try (PreparedStatement ps = conn.prepareStatement("DELETE FROM botanic_city_claims WHERE city = ?")) {
                ps.setInt(1, id);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement("INSERT INTO botanic_city_claims (city, claim) VALUES (?, ?)")) {
                for (long cl : claims) {
                    ps.setInt(1, id);
                    ps.setLong(2, cl);
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            return null;
        }));
    }

    private void deleteRows(int id) {
        plugin.db().write("borrar ciudad", c -> BotanicDb.transaction(c, conn -> {
            for (String sql : new String[]{"DELETE FROM botanic_city_members WHERE city = ?", "DELETE FROM botanic_city_claims WHERE city = ?",
                    "DELETE FROM botanic_cities WHERE id = ?"}) {
                try (PreparedStatement ps = conn.prepareStatement(sql)) {
                    ps.setInt(1, id);
                    ps.executeUpdate();
                }
            }
            return null;
        }));
    }

    private void save(Nation n) {
        int id = n.id;
        String name = n.name;
        int capital = n.capital;
        long created = n.created;
        plugin.db().write("nación " + name, c -> {
            try (PreparedStatement ps = c.prepareStatement("""
                    INSERT INTO botanic_nations (id, name, capital, created) VALUES (?, ?, ?, ?)
                    ON DUPLICATE KEY UPDATE name = VALUES(name), capital = VALUES(capital)""")) {
                ps.setInt(1, id);
                ps.setString(2, name);
                ps.setInt(3, capital);
                ps.setLong(4, created);
                ps.executeUpdate();
            }
            return null;
        });
    }

    private void deleteNationRow(int id) {
        plugin.db().write("borrar nación", c -> {
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM botanic_nations WHERE id = ?")) {
                ps.setInt(1, id);
                ps.executeUpdate();
            }
            return null;
        });
    }

    private int nextCityId() {
        return cities.keySet().stream().mapToInt(Integer::intValue).max().orElse(0) + 1;
    }

    private int nextNationId() {
        return nations.keySet().stream().mapToInt(Integer::intValue).max().orElse(0) + 1;
    }

    // ------------------------------------------------------------------ permisos en terrenos

    private void trustAll(City x, UUID member, boolean allow) {
        for (long cl : x.claims) {
            if (!member.equals(x.mayor) || !allow) {
                gp.trust(cl, member, allow);
            }
        }
    }

    private void trustClaim(City x, long claim, boolean allow) {
        for (UUID m : x.members.keySet()) {
            if (!m.equals(x.mayor)) {
                gp.trust(claim, m, allow);
            }
        }
    }

    // ------------------------------------------------------------------ comando /ciudad

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] args) {
        if (cmd.getName().equalsIgnoreCase("nacion")) {
            if (s instanceof Player np && plugin.nations() != null && plugin.nations().handles(np)) {
                plugin.nations().command(np, args);   // T5.4: naciones de las ciudades nuevas
            } else {
                nationCommand(s, args);
            }
            return true;
        }
        if (!(s instanceof Player p)) {
            plugin.send(s, "only-players");
            return true;
        }
        if (label.equalsIgnoreCase("ciudades") && args.length == 0 && plugin.cityPrestige() != null) {
            plugin.cityPrestige().registry(p);   // T3.6: registro público
            return true;
        }
        if (!open(p)) {
            return true;
        }
        String sub = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "info";
        City mine = cityOf(p.getUniqueId());
        // T3.3: quien no está en una ciudad vieja usa el sistema nuevo (Piedra de Fundación)
        if (mine == null && !sub.equals("crear") && !sub.equals("fundar") && plugin.cityGov() != null && plugin.cityGov().command(p, args)) {
            return true;
        }
        switch (sub) {
            case "crear", "fundar" -> plugin.cityFoundation().command(p, args);   // T3.2: solo con Piedra de Fundación
            case "info" -> info(p, args.length > 1 ? byName(args[1]) : mine);
            case "lista" -> list(p);
            case "invitar" -> {
                if (args.length < 2) {
                    plugin.send(p, "usage", "usage", "/ciudad invitar <jugador>");
                } else {
                    invite(p, mine, args[1]);
                }
            }
            case "unirse" -> join(p, args.length > 1 ? args[1] : null);
            case "salir" -> leave(p, mine);
            case "expulsar" -> {
                if (args.length < 2) {
                    plugin.send(p, "usage", "usage", "/ciudad expulsar <jugador>");
                } else {
                    kick(p, mine, args[1]);
                }
            }
            case "ascender", "degradar" -> {
                if (args.length < 2) {
                    plugin.send(p, "usage", "usage", "/ciudad " + sub + " <jugador>");
                } else {
                    promote(p, mine, args[1], sub.equals("ascender"));
                }
            }
            case "anexar" -> annex(p, mine);
            case "soltar" -> release(p, mine);
            case "fijarspawn", "setspawn" -> setSpawn(p, mine);
            case "ir", "spawn" -> {
                City c = args.length > 1 ? byName(args[1]) : mine;
                if (c == null || c.spawn == null || (c != mine && !p.hasPermission(Commands.ADMIN))) {
                    plugin.send(p, "city-no-spawn");
                } else {
                    plugin.startTrip(p, c.spawn, "city-arrived", "ciudad");
                }
            }
            case "depositar" -> cityDeposit(p, mine, args);
            case "retirar" -> cityWithdraw(p, mine, args);
            case "chat", "c" -> chat(p, mine, args, 1);
            case "disolver" -> disband(p, mine, args.length > 1 && args[1].equalsIgnoreCase("confirmar"));
            default -> help(p);
        }
        return true;
    }

    private void help(CommandSender s) {
        s.sendMessage(Botanic.MM.deserialize("<dark_green><bold>Ciudades</bold></dark_green> <gray>· sobre tus terrenos de GriefPrevention"));
        for (String l : new String[]{
                "/ciudad crear <nombre> · fundar en tu terreno (cuesta " + plugin.shop().money(cost("ciudades.coste-fundar", 5000)) + ")",
                "/ciudad info [ciudad] · /ciudad lista",
                "/ciudad invitar <jugador> · /ciudad unirse <ciudad> · /ciudad salir",
                "/ciudad expulsar <jugador> · /ciudad ascender|degradar <jugador>",
                "/ciudad anexar · /ciudad soltar · el terreno donde estás",
                "/ciudad fijarspawn · /ciudad ir",
                "/ciudad depositar <n> · /ciudad retirar <n> (alcalde)",
                "/ciudad c <mensaje> · chat de la ciudad",
                "/ciudad disolver confirmar",
                "/nacion · naciones de ciudades"}) {
            s.sendMessage(Botanic.MM.deserialize("<dark_gray>» <gray><l>", net.kyori.adventure.text.minimessage.tag.resolver.Placeholder.unparsed("l", l)));
        }
    }

    private double cost(String path, double def) {
        return Math.max(0, plugin.getConfig().getDouble(path, def));
    }

    private void create(Player p, String[] args) {
        if (args.length < 2 || !NAME.matcher(args[1]).matches()) {
            plugin.send(p, "city-bad-name");
            return;
        }
        if (cityOf(p.getUniqueId()) != null) {
            plugin.send(p, "city-already-member");
            return;
        }
        if (byName(args[1]) != null || nationByName(args[1]) != null) {
            plugin.send(p, "city-name-taken");
            return;
        }
        Object claim = gp.claimAt(p.getLocation());
        if (claim == null || !p.getUniqueId().equals(gp.owner(claim))) {
            plugin.send(p, "city-need-own-claim");
            return;
        }
        long claimId = gp.id(claim);
        if (claimInCity(claimId) != null) {
            plugin.send(p, "city-claim-taken");
            return;
        }
        int min = plugin.getConfig().getInt("ciudades.area-minima", 400);
        if (gp.area(claim) < min) {
            plugin.send(p, "city-claim-small", "min", String.valueOf(min));
            return;
        }
        double price = cost("ciudades.coste-fundar", 5000);
        if (price > 0 && !plugin.shop().withdraw(p, price, "ciudad-fundar", args[1])) {
            plugin.send(p, "shop-no-money", "price", plugin.shop().money(price), "balance", plugin.shop().money(plugin.shop().balance(p)));
            return;
        }
        City x = new City();
        x.id = nextCityId();
        x.name = args[1];
        x.mayor = p.getUniqueId();
        x.members.put(p.getUniqueId(), MAYOR);
        x.claims.add(claimId);
        x.coreClaim = claimId;
        x.spawn = p.getLocation();
        x.created = System.currentTimeMillis();
        cities.put(x.id, x);
        cityOf.put(p.getUniqueId(), x.id);
        save(x);
        for (Player o : Bukkit.getOnlinePlayers()) {
            plugin.send(o, "city-founded", "city", x.name, "player", p.getName());
        }
    }

    private City claimInCity(long claimId) {
        for (City c : cities.values()) {
            if (c.claims.contains(claimId)) {
                return c;
            }
        }
        return null;
    }

    private void info(CommandSender s, City x) {
        if (x == null) {
            plugin.send(s, "city-none");
            return;
        }
        Nation n = nation(x);
        List<String> names = new ArrayList<>();
        for (Map.Entry<UUID, String> m : x.members.entrySet()) {
            names.add((MAYOR.equals(m.getValue()) ? "★" : ASSISTANT.equals(m.getValue()) ? "☆" : "") + nameOf(m.getKey()));
        }
        plugin.bank().balance("c:" + x.id, bal -> {
            s.sendMessage(Botanic.MM.deserialize("<dark_green><bold>" + Botanic.MM.escapeTags(x.name) + "</bold></dark_green>"
                    + (n == null ? "" : " <gray>· nación <white>" + Botanic.MM.escapeTags(n.name) + (n.capital == x.id ? " (capital)" : ""))));
            s.sendMessage(Botanic.MM.deserialize("<gray>Alcalde: <white>" + Botanic.MM.escapeTags(nameOf(x.mayor))
                    + "</white> · terrenos: <white>" + x.claims.size() + "</white> · banco: <gold>" + plugin.shop().money(Math.max(0, bal))));
            s.sendMessage(Botanic.MM.deserialize("<gray>Ciudadanos (" + x.members.size() + "): <white>" + Botanic.MM.escapeTags(String.join(", ", names))));
        });
    }

    private void list(CommandSender s) {
        if (cities.isEmpty()) {
            plugin.send(s, "city-none-exist");
            return;
        }
        List<City> all = new ArrayList<>(cities.values());
        all.sort(Comparator.comparingInt((City c) -> c.members.size()).reversed());
        s.sendMessage(Botanic.MM.deserialize("<dark_green><bold>Ciudades</bold></dark_green>"));
        for (City c : all) {
            Nation n = nation(c);
            s.sendMessage(Botanic.MM.deserialize("<dark_gray>» <white>" + Botanic.MM.escapeTags(c.name) + "</white> <gray>· "
                    + c.members.size() + " ciudadanos" + (n == null ? "" : " · " + Botanic.MM.escapeTags(n.name))));
        }
    }

    private void invite(Player p, City x, String target) {
        if (x == null || !x.canManage(p.getUniqueId())) {
            plugin.send(p, "city-no-rights");
            return;
        }
        Player t = Bukkit.getPlayerExact(target);
        if (t == null) {
            plugin.send(p, "player-not-found", "player", target);
            return;
        }
        if (cityOf(t.getUniqueId()) != null) {
            plugin.send(p, "city-target-has-city", "player", t.getName());
            return;
        }
        int max = plugin.getConfig().getInt("ciudades.maximo-ciudadanos", 50);
        if (x.members.size() >= max) {
            plugin.send(p, "city-full", "max", String.valueOf(max));
            return;
        }
        invites.put(t.getUniqueId(), x.id);
        inviteTime.put(t.getUniqueId(), System.currentTimeMillis());
        plugin.send(p, "city-invited", "player", t.getName());
        plugin.send(t, "city-invite", "city", x.name, "player", p.getName());
    }

    private void join(Player p, String cityName) {
        if (cityOf(p.getUniqueId()) != null) {
            plugin.send(p, "city-already-member");
            return;
        }
        Integer id = invites.get(p.getUniqueId());
        Long at = inviteTime.get(p.getUniqueId());
        City x = id == null ? null : cities.get(id);
        if (x == null || at == null || System.currentTimeMillis() - at > 300_000L || (cityName != null && !x.name.equalsIgnoreCase(cityName))) {
            plugin.send(p, "city-no-invite");
            return;
        }
        invites.remove(p.getUniqueId());
        inviteTime.remove(p.getUniqueId());
        x.members.put(p.getUniqueId(), CITIZEN);
        cityOf.put(p.getUniqueId(), x.id);
        trustAll(x, p.getUniqueId(), true);
        save(x);
        broadcast(x, "city-joined", "player", p.getName(), "city", x.name);
    }

    private void leave(Player p, City x) {
        if (x == null) {
            plugin.send(p, "city-none");
            return;
        }
        if (x.mayor.equals(p.getUniqueId())) {
            plugin.send(p, "city-mayor-cant-leave");
            return;
        }
        removeMember(x, p.getUniqueId());
        plugin.send(p, "city-left", "city", x.name);
        broadcast(x, "city-member-left", "player", p.getName(), "city", x.name);
    }

    private void removeMember(City x, UUID id) {
        trustAll(x, id, false);
        x.members.remove(id);
        cityOf.remove(id);
        save(x);
    }

    private void kick(Player p, City x, String target) {
        if (x == null || !x.canManage(p.getUniqueId())) {
            plugin.send(p, "city-no-rights");
            return;
        }
        UUID t = null;
        for (UUID m : x.members.keySet()) {
            if (nameOf(m).equalsIgnoreCase(target)) {
                t = m;
            }
        }
        if (t == null) {
            plugin.send(p, "player-not-found", "player", target);
            return;
        }
        boolean isMayor = x.mayor.equals(p.getUniqueId());
        if (t.equals(x.mayor) || (ASSISTANT.equals(x.members.get(t)) && !isMayor)) {
            plugin.send(p, "city-no-rights");
            return;
        }
        removeMember(x, t);
        broadcast(x, "city-kicked", "player", nameOf(t), "city", x.name);
        Player tp = Bukkit.getPlayer(t);
        if (tp != null) {
            plugin.send(tp, "city-you-were-kicked", "city", x.name);
        }
    }

    private void promote(Player p, City x, String target, boolean up) {
        if (x == null || !x.mayor.equals(p.getUniqueId())) {
            plugin.send(p, "city-no-rights");
            return;
        }
        for (UUID m : x.members.keySet()) {
            if (nameOf(m).equalsIgnoreCase(target) && !m.equals(x.mayor)) {
                x.members.put(m, up ? ASSISTANT : CITIZEN);
                save(x);
                broadcast(x, up ? "city-promoted" : "city-demoted", "player", nameOf(m), "city", x.name);
                return;
            }
        }
        plugin.send(p, "player-not-found", "player", target);
    }

    private void annex(Player p, City x) {
        if (x == null || !x.mayor.equals(p.getUniqueId())) {
            plugin.send(p, "city-no-rights");
            return;
        }
        Object claim = gp.claimAt(p.getLocation());
        if (claim == null || !p.getUniqueId().equals(gp.owner(claim))) {
            plugin.send(p, "city-need-own-claim");
            return;
        }
        long id = gp.id(claim);
        if (claimInCity(id) != null) {
            plugin.send(p, "city-claim-taken");
            return;
        }
        int max = plugin.getConfig().getInt("ciudades.maximo-terrenos", 10);
        if (x.claims.size() >= max) {
            plugin.send(p, "city-max-claims", "max", String.valueOf(max));
            return;
        }
        x.claims.add(id);
        trustClaim(x, id, true);
        save(x);
        plugin.send(p, "city-annexed", "city", x.name);
    }

    private void release(Player p, City x) {
        if (x == null || !x.mayor.equals(p.getUniqueId())) {
            plugin.send(p, "city-no-rights");
            return;
        }
        Object claim = gp.claimAt(p.getLocation());
        long id = claim == null ? -1 : gp.id(claim);
        if (!x.claims.contains(id)) {
            plugin.send(p, "city-not-city-claim");
            return;
        }
        if (id == x.coreClaim) {
            plugin.send(p, "city-core-claim");
            return;
        }
        trustClaim(x, id, false);
        x.claims.remove(id);
        save(x);
        plugin.send(p, "city-released", "city", x.name);
    }

    private void setSpawn(Player p, City x) {
        if (x == null || !x.canManage(p.getUniqueId())) {
            plugin.send(p, "city-no-rights");
            return;
        }
        Object claim = gp.claimAt(p.getLocation());
        if (claim == null || !x.claims.contains(gp.id(claim))) {
            plugin.send(p, "city-not-city-claim");
            return;
        }
        x.spawn = p.getLocation();
        save(x);
        plugin.send(p, "city-spawn-set");
    }

    private void cityDeposit(Player p, City x, String[] args) {
        if (x == null) {
            plugin.send(p, "city-none");
            return;
        }
        Double amount = args.length > 1 ? Bank.parse(args[1]) : null;
        if (amount == null) {
            plugin.send(p, "usage", "usage", "/ciudad depositar <cantidad>");
            return;
        }
        if (!plugin.bank().open()) {
            plugin.send(p, "bank-closed");
            return;
        }
        if (!plugin.shop().withdraw(p, amount, "ciudad-deposito", x.name)) {
            plugin.send(p, "shop-no-money", "price", plugin.shop().money(amount), "balance", plugin.shop().money(plugin.shop().balance(p)));
            return;
        }
        plugin.bank().add("c:" + x.id, amount, ok -> {
            if (!ok) {
                plugin.shop().payOffline(p, amount, "banco-reembolso", "falló depósito a ciudad");
                plugin.send(p, "bank-error");
            } else {
                broadcast(x, "city-deposit", "player", p.getName(), "amount", plugin.shop().money(amount), "city", x.name);
            }
        });
    }

    private void cityWithdraw(Player p, City x, String[] args) {
        if (x == null || !x.mayor.equals(p.getUniqueId())) {
            plugin.send(p, "city-no-rights");
            return;
        }
        Double amount = args.length > 1 ? Bank.parse(args[1]) : null;
        if (amount == null) {
            plugin.send(p, "usage", "usage", "/ciudad retirar <cantidad>");
            return;
        }
        if (!plugin.bank().open()) {
            plugin.send(p, "bank-closed");
            return;
        }
        plugin.bank().take("c:" + x.id, amount, ok -> {
            if (!ok) {
                plugin.send(p, "bank-not-enough");
                return;
            }
            if (!plugin.shop().payOffline(p, amount, "ciudad-retiro", x.name)) {
                plugin.bank().add("c:" + x.id, amount, b -> plugin.send(p, "bank-error"));
                return;
            }
            broadcast(x, "city-withdraw", "player", p.getName(), "amount", plugin.shop().money(amount), "city", x.name);
        });
    }

    private void chat(Player p, City x, String[] args, int from) {
        if (x == null) {
            plugin.send(p, "city-none");
            return;
        }
        if (args.length <= from) {
            plugin.send(p, "usage", "usage", "/ciudad c <mensaje>");
            return;
        }
        String msg = String.join(" ", java.util.Arrays.copyOfRange(args, from, args.length));
        for (UUID m : x.members.keySet()) {
            Player o = Bukkit.getPlayer(m);
            if (o != null) {
                plugin.send(o, "city-chat", "city", x.name, "player", p.getName(), "message", msg);
            }
        }
    }

    private void disband(Player p, City x, boolean confirmed) {
        if (x == null || !x.mayor.equals(p.getUniqueId())) {
            plugin.send(p, "city-no-rights");
            return;
        }
        if (!confirmed) {
            plugin.send(p, "city-disband-confirm", "city", x.name);
            return;
        }
        Nation n = nation(x);
        if (n != null && n.capital == x.id) {
            dissolveNation(n);
        }
        for (UUID m : new ArrayList<>(x.members.keySet())) {
            trustAll(x, m, false);
            cityOf.remove(m);
        }
        cities.remove(x.id);
        deleteRows(x.id);
        // lo que quede en el banco de la ciudad pasa al alcalde
        plugin.bank().balance("c:" + x.id, bal -> {
            if (bal > 0) {
                plugin.bank().take("c:" + x.id, bal, ok -> {
                    if (ok && !plugin.shop().payOffline(p, bal, "ciudad-disuelta", x.name)) {
                        plugin.bank().add(Bank.account(p.getUniqueId()), bal, b -> { });
                    }
                });
            }
        });
        for (Player o : Bukkit.getOnlinePlayers()) {
            plugin.send(o, "city-disbanded", "city", x.name);
        }
    }

    private void broadcast(City x, String key, String... pairs) {
        for (UUID m : x.members.keySet()) {
            Player o = Bukkit.getPlayer(m);
            if (o != null) {
                plugin.send(o, key, pairs);
            }
        }
    }

    // ------------------------------------------------------------------ /nacion

    private void nationCommand(CommandSender s, String[] args) {
        if (!(s instanceof Player p)) {
            plugin.send(s, "only-players");
            return;
        }
        if (!open(p)) {
            return;
        }
        City mine = cityOf(p.getUniqueId());
        Nation myNation = nation(mine);
        boolean mayor = mine != null && mine.mayor.equals(p.getUniqueId());
        boolean leader = mayor && myNation != null && myNation.capital == mine.id;
        String sub = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "info";
        switch (sub) {
            case "crear" -> {
                if (!mayor || myNation != null) {
                    plugin.send(p, mayor ? "nation-already" : "city-no-rights");
                    return;
                }
                if (args.length < 2 || !NAME.matcher(args[1]).matches()) {
                    plugin.send(p, "city-bad-name");
                    return;
                }
                if (nationByName(args[1]) != null || byName(args[1]) != null) {
                    plugin.send(p, "city-name-taken");
                    return;
                }
                double price = cost("naciones.coste-fundar", 20000);
                if (price > 0 && !plugin.shop().withdraw(p, price, "nacion-fundar", args[1])) {
                    plugin.send(p, "shop-no-money", "price", plugin.shop().money(price), "balance", plugin.shop().money(plugin.shop().balance(p)));
                    return;
                }
                Nation n = new Nation();
                n.id = nextNationId();
                n.name = args[1];
                n.capital = mine.id;
                n.created = System.currentTimeMillis();
                nations.put(n.id, n);
                mine.nation = n.id;
                save(n);
                save(mine);
                for (Player o : Bukkit.getOnlinePlayers()) {
                    plugin.send(o, "nation-founded", "nation", n.name, "city", mine.name);
                }
            }
            case "invitar" -> {
                if (!leader || args.length < 2) {
                    plugin.send(p, leader ? "usage" : "city-no-rights", "usage", "/nacion invitar <ciudad>");
                    return;
                }
                City other = byName(args[1]);
                if (other == null || other.nation != 0) {
                    plugin.send(p, "nation-city-unavailable", "city", args[1]);
                    return;
                }
                nationInvites.put(other.id, myNation.id);
                plugin.send(p, "nation-invited", "city", other.name);
                Player om = Bukkit.getPlayer(other.mayor);
                if (om != null) {
                    plugin.send(om, "nation-invite", "nation", myNation.name);
                }
            }
            case "unirse" -> {
                if (!mayor || myNation != null) {
                    plugin.send(p, mayor ? "nation-already" : "city-no-rights");
                    return;
                }
                Integer nid = nationInvites.remove(mine.id);
                Nation n = nid == null ? null : nations.get(nid);
                if (n == null) {
                    plugin.send(p, "city-no-invite");
                    return;
                }
                mine.nation = n.id;
                save(mine);
                broadcastNation(n, "nation-joined", "city", mine.name, "nation", n.name);
            }
            case "salir" -> {
                if (!mayor || myNation == null || leader) {
                    plugin.send(p, "city-no-rights");
                    return;
                }
                mine.nation = 0;
                save(mine);
                broadcastNation(myNation, "nation-left", "city", mine.name, "nation", myNation.name);
                plugin.send(p, "nation-left", "city", mine.name, "nation", myNation.name);
            }
            case "expulsar" -> {
                if (!leader || args.length < 2) {
                    plugin.send(p, "city-no-rights");
                    return;
                }
                City other = byName(args[1]);
                if (other == null || other.nation != myNation.id || other.id == mine.id) {
                    plugin.send(p, "nation-city-unavailable", "city", args[1]);
                    return;
                }
                other.nation = 0;
                save(other);
                broadcastNation(myNation, "nation-left", "city", other.name, "nation", myNation.name);
            }
            case "disolver" -> {
                if (!leader) {
                    plugin.send(p, "city-no-rights");
                } else if (args.length < 2 || !args[1].equalsIgnoreCase("confirmar")) {
                    plugin.send(p, "nation-disband-confirm", "nation", myNation.name);
                } else {
                    dissolveNation(myNation);
                }
            }
            case "lista" -> {
                if (nations.isEmpty()) {
                    plugin.send(p, "nation-none-exist");
                    return;
                }
                for (Nation n : nations.values()) {
                    long count = cities.values().stream().filter(c -> c.nation == n.id).count();
                    City cap = cities.get(n.capital);
                    p.sendMessage(Botanic.MM.deserialize("<dark_gray>» <white>" + Botanic.MM.escapeTags(n.name) + "</white> <gray>· "
                            + count + " ciudades · capital " + Botanic.MM.escapeTags(cap == null ? "?" : cap.name)));
                }
            }
            default -> {
                Nation n = args.length > 1 ? nationByName(args[1]) : myNation;
                if (n == null) {
                    plugin.send(p, "nation-help");
                    plugin.send(p, "nation-none");
                    return;
                }
                List<String> names = new ArrayList<>();
                for (City c : cities.values()) {
                    if (c.nation == n.id) {
                        names.add((c.id == n.capital ? "★" : "") + c.name);
                    }
                }
                p.sendMessage(Botanic.MM.deserialize("<dark_green><bold>" + Botanic.MM.escapeTags(n.name) + "</bold></dark_green> <gray>· ciudades: <white>"
                        + Botanic.MM.escapeTags(String.join(", ", names))));
            }
        }
    }

    private void dissolveNation(Nation n) {
        for (City c : cities.values()) {
            if (c.nation == n.id) {
                c.nation = 0;
                save(c);
            }
        }
        nations.remove(n.id);
        deleteNationRow(n.id);
        for (Player o : Bukkit.getOnlinePlayers()) {
            plugin.send(o, "nation-disbanded", "nation", n.name);
        }
    }

    private void broadcastNation(Nation n, String key, String... pairs) {
        for (City c : cities.values()) {
            if (c.nation == n.id) {
                broadcast(c, key, pairs);
            }
        }
    }

    // ------------------------------------------------------------------ autocompletado

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] args) {
        List<String> out = new ArrayList<>();
        if (cmd.getName().equalsIgnoreCase("nacion")) {
            if (args.length == 1) {
                out.addAll(List.of("info", "crear", "invitar", "unirse", "salir", "expulsar", "lista", "disolver"));
            } else if (args.length == 2 && (args[0].equalsIgnoreCase("invitar") || args[0].equalsIgnoreCase("expulsar"))) {
                cities.values().forEach(c -> out.add(c.name));
            } else if (args.length == 2 && args[0].equalsIgnoreCase("info")) {
                nations.values().forEach(n -> out.add(n.name));
            }
        } else if (args.length == 1) {
            out.addAll(List.of("info", "crear", "lista", "invitar", "unirse", "salir", "expulsar", "ascender", "degradar", "anexar",
                    "soltar", "fijarspawn", "ir", "depositar", "retirar", "c", "disolver"));
        } else if (args.length == 2) {
            switch (args[0].toLowerCase(Locale.ROOT)) {
                case "invitar" -> Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
                case "info", "unirse", "ir" -> cities.values().forEach(c -> out.add(c.name));
                case "expulsar", "ascender", "degradar" -> {
                    City c = s instanceof Player p ? cityOf(p.getUniqueId()) : null;
                    if (c != null) {
                        c.members.keySet().forEach(m -> out.add(nameOf(m)));
                    }
                }
                default -> { }
            }
        }
        String last = args.length == 0 ? "" : args[args.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(o -> !o.toLowerCase(Locale.ROOT).startsWith(last));
        return out;
    }
}
