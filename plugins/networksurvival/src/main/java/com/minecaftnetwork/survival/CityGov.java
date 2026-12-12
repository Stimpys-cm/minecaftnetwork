package com.minecaftnetwork.survival;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * T3.3: gobierno de las ciudades nuevas. {@code /ciudad} para quien no está en una ciudad vieja: info, invitar, unirse,
 * salir, expulsar, rol, permiso y registro (auditoría pública en {@code city_audit}). Con {@code /ciudad} solo se abre
 * el menú (cofre en Java, formulario en Bedrock). Si el Alcalde pasa {@code ciudades.alcalde-inactivo-dias} sin
 * entrar, el Asistente más antiguo pasa a ser Alcalde.
 */
final class CityGov {

    private final NetworkSurvival plugin;
    private final Map<UUID, Integer> invites = new HashMap<>();
    private final Map<UUID, Long> inviteTime = new HashMap<>();
    private BukkitTask task;

    CityGov(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    private AsyncDb db() {
        return plugin.dataLayer() == null ? null : plugin.dataLayer().db();
    }

    private CityLands lands() {
        return plugin.cityLands();
    }

    void start() {
        stop();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::checkMayors, 20L * 120, 20L * 3600);
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    /** Devuelve false si el comando no es del sistema nuevo (lo atiende el de las ciudades viejas). */
    boolean command(Player p, String[] args) {
        if (db() == null) {
            plugin.send(p, "city-closed");
            return true;
        }
        String sub = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "";
        CityLands.CityInfo mine = lands().cityOf(p.getUniqueId());
        switch (sub) {
            case "" -> menu(p, mine);
            case "info" -> info(p, args.length > 1 ? byName(args[1]) : mine);
            case "invitar" -> invite(p, mine, args.length > 1 ? args[1] : "");
            case "unirse" -> {
                if (!invites.containsKey(p.getUniqueId())) {
                    return false;   // quizá es una invitación de una ciudad vieja
                }
                join(p);
            }
            case "salir" -> leave(p, mine);
            case "expulsar" -> kick(p, mine, args.length > 1 ? args[1] : "");
            case "rol" -> role(p, mine, args);
            case "permiso", "permisos" -> perm(p, mine, args);
            case "registro" -> log(p, mine);
            case "parcela", "parcelas" -> plugin.cityPlots().command(p, mine, args);   // T3.4
            case "impuesto" -> plugin.cityPlots().tax(p, mine, args);
            case "ir", "spawn" -> plugin.cityUpkeep().teleport(p, mine);   // T3.5
            case "donar", "depositar" -> plugin.cityUpkeep().donate(p, mine, args);
            case "mejorar" -> plugin.cityUpkeep().upgrade(p, mine);
            case "edificio", "edificios" -> plugin.cityUpkeep().buildings(p, mine, args);
            case "perfil" -> plugin.cityPrestige().profile(p, mine, args);   // T3.6
            case "ayuda", "help" -> plugin.send(p, "city2-help");
            default -> {
                return false;
            }
        }
        return true;
    }

    private CityLands.CityInfo byName(String name) {
        for (CityLands.CityInfo c : lands().all()) {
            if (c.name().equalsIgnoreCase(name)) {
                return c;
            }
        }
        return null;
    }

    private static String nameOf(UUID id) {
        String n = Bukkit.getOfflinePlayer(id).getName();
        return n == null ? id.toString().substring(0, 8) : n;
    }

    private boolean member(Player p, CityLands.CityInfo c) {
        if (c == null) {
            plugin.send(p, "city2-not-member");
            return false;
        }
        return true;
    }

    private boolean allowed(Player p, CityLands.CityInfo c, CityPerms.Perm perm) {
        if (!CityPerms.has(c.role(p.getUniqueId()), c.extra(p.getUniqueId()), perm)) {
            plugin.send(p, "city2-no-perm", "perm", perm.name().toLowerCase(Locale.ROOT));
            return false;
        }
        return true;
    }

    /** Ejecuta una escritura, deja constancia en la auditoría y recarga las ciudades. */
    private void write(CityLands.CityInfo c, UUID actor, String action, UUID target, String detail, AsyncDb.SqlWork<Boolean> work,
                       Runnable ok, Runnable fail) {
        long now = System.currentTimeMillis();
        db().onMain(db().transaction(conn -> {
            if (!work.run(conn)) {
                return false;
            }
            FoundationStore.audit(conn, c.id(), actor, action, target, detail, now);
            return true;
        }), done -> {
            if (done) {
                lands().reload();
                ok.run();
            } else {
                fail.run();
            }
        }, "ciudad " + action);
    }

    // ------------------------------------------------------------------ info y menú

    private void info(Player p, CityLands.CityInfo c) {
        if (c == null) {
            plugin.send(p, "city2-unknown");
            return;
        }
        Map<CityPerms.Role, List<String>> by = new HashMap<>();
        c.members().forEach((id, r) -> by.computeIfAbsent(CityPerms.Role.parse(r), k -> new ArrayList<>()).add(nameOf(id)));
        plugin.send(p, "city2-info", "city", c.name(), "level", String.valueOf(c.level()),
                "level_name", plugin.getConfig().getString("ciudades.niveles." + c.level() + ".nombre", String.valueOf(c.level())),
                "mayor", nameOf(c.mayor()), "count", String.valueOf(c.members().size()), "state", c.state().toLowerCase(Locale.ROOT),
                "x", String.valueOf(c.coreX()), "z", String.valueOf(c.coreZ()),
                "assistants", String.join(", ", by.getOrDefault(CityPerms.Role.ASISTENTE, List.of())),
                "builders", String.join(", ", by.getOrDefault(CityPerms.Role.CONSTRUCTOR, List.of())));
        UUID me = p.getUniqueId();
        if (c.members().containsKey(me) && CityPerms.has(c.role(me), c.extra(me), CityPerms.Perm.VER_TESORERIA)) {
            plugin.send(p, "city2-treasury", "money", plugin.shop().money(EconomyService.dollars(c.treasury())));
        }
    }

    private void menu(Player p, CityLands.CityInfo c) {
        if (c == null) {
            plugin.send(p, "city2-none");
            return;
        }
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<dark_green>" + c.name();
            }

            @Override
            List<String> text(Player viewer) {
                return List.of("Nivel " + c.level() + " · " + c.members().size() + " miembros · Alcalde: " + nameOf(c.mayor()),
                        "Tu rol: " + c.role(viewer.getUniqueId()).name().toLowerCase(Locale.ROOT));
            }

            @Override
            List<Button> buttons(Player viewer) {
                List<Button> out = new ArrayList<>();
                out.add(new Button("<white>Información", Material.BOOK, List.of("<gray>Miembros, nivel y piedra."), v -> info(v, c)));
                out.add(new Button("<white>Registro público", Material.WRITABLE_BOOK, List.of("<gray>Lo último que hizo el gobierno."), v -> log(v, c)));
                out.add(new Button("<white>Parcelas", Material.OAK_SIGN, List.of("<gray>/ciudad parcela"), v -> v.performCommand("ciudad parcela")));
                out.add(new Button("<white>Ayuda", Material.PAPER, List.of("<gray>Todos los comandos."), v -> plugin.send(v, "city2-help")));
                out.add(new Button("<red>Salir de la ciudad", Material.BARRIER, List.of("<gray>Pide confirmar con /ciudad salir."),
                        v -> plugin.send(v, "city2-leave-confirm")));
                return out;
            }
        });
    }

    // ------------------------------------------------------------------ miembros

    private void invite(Player p, CityLands.CityInfo c, String target) {
        if (!member(p, c) || !allowed(p, c, CityPerms.Perm.INVITAR)) {
            return;
        }
        Player t = Bukkit.getPlayerExact(target);
        if (t == null) {
            plugin.send(p, "player-not-found", "player", target);
            return;
        }
        if (lands().cityOf(t.getUniqueId()) != null || (plugin.cities() != null && plugin.cities().cityOf(t.getUniqueId()) != null)) {
            plugin.send(p, "city2-target-has-city", "player", t.getName());
            return;
        }
        invites.put(t.getUniqueId(), c.id());
        inviteTime.put(t.getUniqueId(), System.currentTimeMillis());
        plugin.send(p, "city2-invited", "player", t.getName());
        plugin.send(t, "city2-invite", "city", c.name(), "player", p.getName());
    }

    private void join(Player p) {
        Integer id = invites.remove(p.getUniqueId());
        Long at = inviteTime.remove(p.getUniqueId());
        CityLands.CityInfo c = id == null ? null : lands().city(id);
        if (c == null || at == null || System.currentTimeMillis() - at > 5 * 60_000L) {
            plugin.send(p, "city2-no-invite");
            return;
        }
        if (lands().cityOf(p.getUniqueId()) != null) {
            plugin.send(p, "city-already-member");
            return;
        }
        UUID me = p.getUniqueId();
        write(c, me, "UNIRSE", me, null, conn -> {
            try (PreparedStatement ps = conn.prepareStatement("INSERT IGNORE INTO city_members (city_id, uuid, role, joined_at) VALUES (?, ?, 'CIUDADANO', ?)")) {
                ps.setInt(1, c.id());
                ps.setBytes(2, EconomyStore.bytes(me));
                ps.setTimestamp(3, new Timestamp(System.currentTimeMillis()));
                return ps.executeUpdate() == 1;
            }
        }, () -> broadcast(c, "city2-joined", "player", p.getName()), () -> plugin.send(p, "city-already-member"));
    }

    private void leave(Player p, CityLands.CityInfo c) {
        if (!member(p, c)) {
            return;
        }
        UUID me = p.getUniqueId();
        if (c.role(me) == CityPerms.Role.ALCALDE) {
            plugin.send(p, "city2-mayor-cant-leave");
            return;
        }
        write(c, me, "SALIR", me, null, conn -> removeMember(conn, c.id(), me),
                () -> {
                    plugin.send(p, "city2-left", "city", c.name());
                    broadcast(c, "city2-member-left", "player", p.getName());
                }, () -> plugin.send(p, "city2-not-member"));
    }

    private static boolean removeMember(java.sql.Connection conn, int city, UUID who) throws java.sql.SQLException {
        try (PreparedStatement ps = conn.prepareStatement("DELETE FROM city_members WHERE city_id = ? AND uuid = ? AND role <> 'ALCALDE'")) {
            ps.setInt(1, city);
            ps.setBytes(2, EconomyStore.bytes(who));
            return ps.executeUpdate() == 1;
        }
    }

    private UUID memberByName(CityLands.CityInfo c, String name) {
        for (UUID id : c.members().keySet()) {
            if (name.equalsIgnoreCase(Bukkit.getOfflinePlayer(id).getName())) {
                return id;
            }
        }
        return null;
    }

    private void kick(Player p, CityLands.CityInfo c, String name) {
        if (!member(p, c)) {
            return;
        }
        UUID t = memberByName(c, name);
        if (t == null) {
            plugin.send(p, "city2-not-in-city", "player", name);
            return;
        }
        UUID me = p.getUniqueId();
        if (t.equals(me) || !CityPerms.canKick(c.role(me), c.extra(me), c.role(t))) {
            plugin.send(p, "city2-no-perm", "perm", "expulsar");
            return;
        }
        write(c, me, "EXPULSAR", t, null, conn -> removeMember(conn, c.id(), t), () -> {
            broadcast(c, "city2-kicked", "player", name, "by", p.getName());
            Player o = Bukkit.getPlayer(t);
            if (o != null) {
                plugin.send(o, "city2-you-were-kicked", "city", c.name());
            }
        }, () -> plugin.send(p, "city2-not-in-city", "player", name));
    }

    private void role(Player p, CityLands.CityInfo c, String[] args) {
        if (!member(p, c)) {
            return;
        }
        if (args.length < 3) {
            plugin.send(p, "usage", "usage", "/ciudad rol <jugador> <ciudadano|constructor|asistente|alcalde>");
            return;
        }
        UUID t = memberByName(c, args[1]);
        CityPerms.Role r = CityPerms.Role.parse(args[2]);
        UUID me = p.getUniqueId();
        if (t == null || r == CityPerms.Role.VISITANTE) {
            plugin.send(p, t == null ? "city2-not-in-city" : "city2-bad-role", "player", args[1]);
            return;
        }
        if (!CityPerms.canSetRole(c.role(me), t.equals(me))) {
            plugin.send(p, "city2-no-perm", "perm", "rol");
            return;
        }
        boolean transfer = r == CityPerms.Role.ALCALDE;
        write(c, me, transfer ? "ALCALDE_CEDIDO" : "ROL", t, r.name(), conn -> {
            if (transfer) {
                setRole(conn, c.id(), me, CityPerms.Role.ASISTENTE);
                try (PreparedStatement ps = conn.prepareStatement("UPDATE cities SET mayor = ? WHERE id = ?")) {
                    ps.setBytes(1, EconomyStore.bytes(t));
                    ps.setInt(2, c.id());
                    ps.executeUpdate();
                }
            }
            return setRole(conn, c.id(), t, r);
        }, () -> broadcast(c, "city2-role", "player", args[1], "role", r.name().toLowerCase(Locale.ROOT)),
                () -> plugin.send(p, "city2-not-in-city", "player", args[1]));
    }

    private static boolean setRole(java.sql.Connection conn, int city, UUID who, CityPerms.Role r) throws java.sql.SQLException {
        try (PreparedStatement ps = conn.prepareStatement("UPDATE city_members SET role = ? WHERE city_id = ? AND uuid = ?")) {
            ps.setString(1, r.name());
            ps.setInt(2, city);
            ps.setBytes(3, EconomyStore.bytes(who));
            return ps.executeUpdate() == 1;
        }
    }

    private void perm(Player p, CityLands.CityInfo c, String[] args) {
        if (!member(p, c)) {
            return;
        }
        if (args.length < 4) {
            List<String> names = new ArrayList<>();
            for (CityPerms.Perm x : CityPerms.Perm.values()) {
                names.add(x.name().toLowerCase(Locale.ROOT));
            }
            plugin.send(p, "city2-perm-usage", "list", String.join(", ", names));
            return;
        }
        UUID me = p.getUniqueId();
        if (!allowed(p, c, CityPerms.Perm.GESTIONAR)) {
            return;
        }
        UUID t = memberByName(c, args[1]);
        CityPerms.Perm perm = CityPerms.Perm.parse(args[2]);
        boolean on = args[3].equalsIgnoreCase("si") || args[3].equalsIgnoreCase("sí");
        if (t == null || perm == null || perm == CityPerms.Perm.GESTIONAR) {
            plugin.send(p, t == null ? "city2-not-in-city" : "city2-bad-perm", "player", args[1]);
            return;
        }
        int now = c.extra(t);
        int next = on ? now | perm.bit() : now & ~perm.bit();
        write(c, me, on ? "PERMISO_DAR" : "PERMISO_QUITAR", t, perm.name(), conn -> {
            try (PreparedStatement ps = conn.prepareStatement("UPDATE city_members SET perms = ? WHERE city_id = ? AND uuid = ?")) {
                ps.setInt(1, next);
                ps.setInt(2, c.id());
                ps.setBytes(3, EconomyStore.bytes(t));
                return ps.executeUpdate() == 1;
            }
        }, () -> plugin.send(p, on ? "city2-perm-given" : "city2-perm-taken", "player", args[1], "perm", perm.name().toLowerCase(Locale.ROOT)),
                () -> plugin.send(p, "city2-not-in-city", "player", args[1]));
    }

    // ------------------------------------------------------------------ registro público

    private void log(Player p, CityLands.CityInfo c) {
        if (!member(p, c)) {
            return;
        }
        int city = c.id();
        db().onMain(db().query(conn -> {
            List<String[]> rows = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement("SELECT ts, actor, action, target, detail FROM city_audit WHERE city_id = ? ORDER BY id DESC LIMIT 10")) {
                ps.setInt(1, city);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        byte[] tg = rs.getBytes(4);
                        rows.add(new String[]{new SimpleDateFormat("dd/MM HH:mm").format(new Date(rs.getTimestamp(1).getTime())),
                                actorName(EconomyStore.uuid(rs.getBytes(2))), rs.getString(3),
                                tg == null ? "" : nameOf(EconomyStore.uuid(tg)), rs.getString(5) == null ? "" : rs.getString(5)});
                    }
                }
            }
            return rows;
        }), rows -> {
            plugin.send(p, "city2-log-header", "city", c.name());
            for (String[] r : rows) {
                plugin.send(p, "city2-log-line", "when", r[0], "who", r[1], "action", r[2].toLowerCase(Locale.ROOT), "target", r[3], "detail", r[4]);
            }
        }, "registro de la ciudad");
    }

    private static String actorName(UUID id) {
        return id.getMostSignificantBits() == 0 && id.getLeastSignificantBits() == 0 ? "servidor" : nameOf(id);
    }

    private void broadcast(CityLands.CityInfo c, String key, String... pairs) {
        for (UUID id : c.members().keySet()) {
            Player o = Bukkit.getPlayer(id);
            if (o != null) {
                plugin.send(o, key, pairs);
            }
        }
    }

    // ------------------------------------------------------------------ alcalde inactivo

    private void checkMayors() {
        AsyncDb db = db();
        if (db == null) {
            return;
        }
        int days = Math.max(1, plugin.getConfig().getInt("ciudades.alcalde-inactivo-dias", 21));
        long now = System.currentTimeMillis();
        for (CityLands.CityInfo c : new ArrayList<>(lands().all())) {
            OfflinePlayer mayor = Bukkit.getOfflinePlayer(c.mayor());
            if (mayor.isOnline() || !CityPerms.mayorInactive(mayor.getLastSeen(), now, days)) {
                continue;
            }
            UUID old = c.mayor();
            db.onMain(db.transaction(conn -> {
                UUID next = null;
                try (PreparedStatement ps = conn.prepareStatement("SELECT uuid FROM city_members WHERE city_id = ? AND role = 'ASISTENTE' "
                        + "ORDER BY joined_at LIMIT 1 FOR UPDATE")) {
                    ps.setInt(1, c.id());
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) {
                            next = EconomyStore.uuid(rs.getBytes(1));
                        }
                    }
                }
                if (next == null) {
                    return null;
                }
                try (PreparedStatement ps = conn.prepareStatement("UPDATE cities SET mayor = ? WHERE id = ? AND mayor = ?")) {
                    ps.setBytes(1, EconomyStore.bytes(next));
                    ps.setInt(2, c.id());
                    ps.setBytes(3, EconomyStore.bytes(old));
                    if (ps.executeUpdate() != 1) {
                        return null;
                    }
                }
                setRole(conn, c.id(), old, CityPerms.Role.ASISTENTE);
                setRole(conn, c.id(), next, CityPerms.Role.ALCALDE);
                FoundationStore.audit(conn, c.id(), new UUID(0, 0), "ALCALDE_INACTIVO", next, nameOf(old) + " llevaba más de " + days + " días sin entrar", now);
                return next;
            }), next -> {
                if (next != null) {
                    plugin.getLogger().info("Ciudad " + c.name() + ": alcalde inactivo, pasa a " + nameOf(next) + ".");
                    lands().reload();
                    broadcast(c, "city2-new-mayor", "player", nameOf(next), "days", String.valueOf(days));
                }
            }, "alcalde inactivo");
        }
    }
}
