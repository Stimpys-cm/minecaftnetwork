package com.minecaftnetwork.survival;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;

/**
 * Duelos 1v1 con apuesta y escrow (T1.6). /duelo &lt;jugador&gt; &lt;apuesta&gt; reta; el otro acepta con el menú (cofre en
 * Java, formulario en Bedrock) o /duelo aceptar. Al aceptar se guarda la fila en {@code duels} y se retienen las dos
 * apuestas ANTES de empezar. Nadie pierde equipo: el golpe que mataría termina el duelo. Desconectarse = perder. Si se
 * acaba el tiempo, empate y se devuelve todo. El ganador se lleva las dos apuestas menos la comisión, que se destruye.
 * <p>T7.3: /duelo clasificatorio &lt;jugador&gt; (cuando el Coliseo está terminado): sin apuesta, suma o resta puntos ELO
 * de la temporada en la liga MIXTA, y también en la BEDROCK si los dos juegan en Bedrock. /duelo ranking [bedrock].
 */
final class Duels implements Listener, TabExecutor {

    private record Challenge(UUID from, UUID to, long stake, long at, boolean ranked) {}

    private static final class Duel {
        final long dbId;
        final UUID a;
        final UUID b;
        final long stake;
        final boolean ranked;
        boolean fighting;
        final List<BukkitTask> tasks = new ArrayList<>();

        Duel(long dbId, UUID a, UUID b, long stake, boolean ranked) {
            this.dbId = dbId;
            this.a = a;
            this.b = b;
            this.stake = stake;
            this.ranked = ranked;
        }

        UUID other(UUID id) {
            return a.equals(id) ? b : a;
        }

        String ref() {
            return "duelo:" + dbId;
        }
    }

    private final NetworkSurvival plugin;
    private final Map<UUID, Challenge> pending = new HashMap<>();   // retado → reto
    private final Map<UUID, Duel> duels = new HashMap<>();          // cada jugador → su duelo
    private final java.util.Set<UUID> starting = new java.util.HashSet<>();

    Duels(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    private AsyncDb db() {
        return plugin.dataLayer() == null ? null : plugin.dataLayer().db();
    }

    private FileConfiguration c() {
        return plugin.getConfig();
    }

    private String money(long cents) {
        return plugin.shop().money(EconomyService.dollars(cents));
    }

    // ------------------------------------------------------------------ arranque y apagado

    /** Duelos que quedaron abiertos por un cierre inesperado: se devuelve lo que el ledger dice que se retuvo. */
    void start() {
        AsyncDb db = db();
        if (db == null) {
            return;
        }
        db.onMain(db.query(conn -> {
            Map<Long, Map<UUID, Long>> out = new HashMap<>();
            List<Long> ids = new ArrayList<>();
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery("SELECT id FROM duels WHERE status IN ('ESCROW', 'EN_CURSO')")) {
                while (rs.next()) {
                    ids.add(rs.getLong(1));
                }
            }
            for (long id : ids) {
                Map<UUID, Long> net = new HashMap<>();
                try (PreparedStatement ps = conn.prepareStatement("SELECT uuid, SUM(amount) FROM economy_ledger WHERE ref_id = ? GROUP BY uuid")) {
                    ps.setString(1, "duelo:" + id);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            net.put(EconomyStore.uuid(rs.getBytes(1)), rs.getLong(2));
                        }
                    }
                }
                out.put(id, net);
            }
            return out;
        }), open -> open.forEach((id, net) -> {
            net.forEach((uuid, sum) -> {
                if (sum < 0) {
                    plugin.shop().payOffline(Bukkit.getOfflinePlayer(uuid), EconomyService.dollars(-sum), "duelo-reembolso", "duelo:" + id);
                }
            });
            close(id, null, "CANCELADO");
            plugin.getLogger().warning("Duelo " + id + " quedó abierto al apagar: se canceló y se devolvieron las apuestas " + net);
        }), "duelos abiertos");
    }

    /** Al apagar: los duelos en marcha se cancelan y se devuelven las apuestas (antes de guardar la economía). */
    void stop() {
        for (Duel d : new ArrayList<>(duels.values())) {
            if (duels.get(d.a) == d) {
                if (!d.ranked) {
                    refund(d);
                }
                finish(d);
                close(d.dbId, null, "CANCELADO");
            }
        }
        pending.clear();
    }

    // ------------------------------------------------------------------ comando

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] args) {
        if (!(s instanceof Player p)) {
            plugin.send(s, "only-players");
            return true;
        }
        if (!c().getBoolean("duelos.activo", true) || db() == null) {
            plugin.send(p, "duel-off");
            return true;
        }
        String sub = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "";
        switch (sub) {
            case "aceptar", "accept" -> accept(p);
            case "rechazar", "deny" -> decline(p);
            case "clasificatorio", "ranked" -> {
                if (args.length < 2) {
                    plugin.send(p, "duel-usage", "min", money(min()), "max", money(max()));
                } else {
                    challenge(p, args[1], null);
                }
            }
            case "ranking", "top" -> ranking(p, args.length > 1 && args[1].equalsIgnoreCase("bedrock"));
            case "" -> plugin.send(p, "duel-usage", "min", money(min()), "max", money(max()));
            default -> {
                if (args.length < 2) {
                    plugin.send(p, "duel-usage", "min", money(min()), "max", money(max()));
                } else {
                    challenge(p, args[0], args[1]);
                }
            }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] args) {
        if (args.length == 1) {
            List<String> out = new ArrayList<>(List.of("aceptar", "rechazar", "clasificatorio", "ranking"));
            Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
            String a = args[0].toLowerCase(Locale.ROOT);
            return out.stream().filter(o -> o.toLowerCase(Locale.ROOT).startsWith(a)).toList();
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("ranking")) {
            return List.of("bedrock");
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("clasificatorio")) {
            String a = args[1].toLowerCase(Locale.ROOT);
            return Bukkit.getOnlinePlayers().stream().map(Player::getName).filter(n -> n.toLowerCase(Locale.ROOT).startsWith(a)).toList();
        }
        if (args.length == 2 && !Arrays.asList("aceptar", "rechazar").contains(args[0].toLowerCase(Locale.ROOT))) {
            return List.of(String.valueOf(EconomyService.dollars(min())).replace(".0", ""));
        }
        return List.of();
    }

    private long min() {
        return EconomyService.cents(c().getDouble("duelos.apuesta-minima", 100));
    }

    private long max() {
        return EconomyService.cents(c().getDouble("duelos.apuesta-maxima", 50_000));
    }

    /** Lo que se revisa al retar y otra vez al aceptar. true = no se puede (ya se avisó a {@code to}). */
    private boolean blocked(Player to, Player p, Player q) {
        if (duels.containsKey(p.getUniqueId()) || duels.containsKey(q.getUniqueId())
                || starting.contains(p.getUniqueId()) || starting.contains(q.getUniqueId())) {
            plugin.send(to, "duel-busy");
            return true;
        }
        if (!p.getWorld().equals(q.getWorld()) || (plugin.dungeons() != null && plugin.dungeons().isDungeonWorld(p.getWorld()))) {
            plugin.send(to, "duel-world");
            return true;
        }
        double dist = c().getDouble("duelos.distancia-maxima", 30);
        if (p.getLocation().distanceSquared(q.getLocation()) > dist * dist) {
            plugin.send(to, "duel-far", "bloques", String.valueOf((int) dist));
            return true;
        }
        byte[] ip1 = plugin.antiAlt().ipHash(p.getUniqueId());
        byte[] ip2 = plugin.antiAlt().ipHash(q.getUniqueId());
        if (ip1 != null && Arrays.equals(ip1, ip2) && !p.hasPermission(Commands.ADMIN)) {
            plugin.send(to, "duel-same-ip");
            return true;
        }
        return false;
    }

    /** stakeText null = duelo clasificatorio (sin apuesta). */
    private void challenge(Player p, String targetName, String stakeText) {
        boolean ranked = stakeText == null;
        if (ranked && !rankedOpen(p)) {
            return;
        }
        Player t = Bukkit.getPlayerExact(targetName);
        if (t == null) {
            plugin.send(p, "duel-offline", "jugador", targetName);
            return;
        }
        if (t.equals(p)) {
            plugin.send(p, "duel-self");
            return;
        }
        long stake = 0;
        if (!ranked) {
            try {
                stake = EconomyService.cents(Double.parseDouble(stakeText.replace(",", ".").replace("$", "")));
            } catch (NumberFormatException e) {
                plugin.send(p, "duel-usage", "min", money(min()), "max", money(max()));
                return;
            }
            if (DuelRules.check(stake, min(), max(), 0, 1) != null) {
                plugin.send(p, "duel-stake", "min", money(min()), "max", money(max()));
                return;
            }
        }
        if (!plugin.antiAlt().canPay(p) || blocked(p, p, t) || (ranked && !atColiseum(p, p, t))) {
            return;
        }
        if (!ranked && plugin.shop().balance(p) < EconomyService.dollars(stake)) {
            plugin.send(p, "duel-no-money", "apuesta", money(stake), "dinero", plugin.shop().money(plugin.shop().balance(p)));
            return;
        }
        Challenge ch = new Challenge(p.getUniqueId(), t.getUniqueId(), stake, System.currentTimeMillis(), ranked);
        pending.put(t.getUniqueId(), ch);
        int secs = c().getInt("duelos.segundos-para-aceptar", 60);
        if (ranked) {
            plugin.send(p, "duel-sent-ranked", "jugador", t.getName(), "segundos", String.valueOf(secs));
            plugin.send(t, "duel-received-ranked", "jugador", p.getName(), "segundos", String.valueOf(secs));
        } else {
            plugin.send(p, "duel-sent", "jugador", t.getName(), "apuesta", money(stake), "segundos", String.valueOf(secs));
            plugin.send(t, "duel-received", "jugador", p.getName(), "apuesta", money(stake), "segundos", String.valueOf(secs));
        }
        long shownStake = stake;
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (pending.remove(t.getUniqueId(), ch)) {
                Player from = Bukkit.getPlayer(ch.from());
                if (from != null) {
                    plugin.send(from, "duel-expired", "jugador", t.getName());
                }
            }
        }, secs * 20L);
        plugin.menus().open(t, new Menu() {
            @Override
            String title() {
                return ranked ? "<gold>Duelo clasificatorio" : "<dark_red>Duelo";
            }

            @Override
            List<String> text(Player viewer) {
                if (ranked) {
                    return List.of(p.getName() + " te reta a un duelo clasificatorio.", "Sin apuesta: se juegan puntos del ranking.",
                            "Nadie pierde sus cosas.");
                }
                return List.of(p.getName() + " te reta a un duelo.", "Apuesta: " + money(shownStake) + " cada uno.",
                        "El ganador se lleva " + money(DuelRules.prize(shownStake, burn())) + ".", "Nadie pierde sus cosas.");
            }

            @Override
            List<Button> buttons(Player viewer) {
                List<String> desc = ranked ? List.of("Puntos del ranking") : List.of("Apuestas " + money(shownStake));
                return List.of(new Button("<green>Aceptar", Material.LIME_CONCRETE, desc, Duels.this::accept),
                        new Button("<red>Rechazar", Material.RED_CONCRETE, List.of(), Duels.this::decline));
            }
        });
    }

    private void decline(Player t) {
        Challenge ch = pending.remove(t.getUniqueId());
        if (ch == null) {
            plugin.send(t, "duel-none");
            return;
        }
        plugin.send(t, "duel-declined-you");
        Player from = Bukkit.getPlayer(ch.from());
        if (from != null) {
            plugin.send(from, "duel-declined", "jugador", t.getName());
        }
    }

    /** ¿Está en un duelo (o empezando uno)? */
    boolean inDuel(UUID id) {
        return duels.containsKey(id);
    }

    private double burn() {
        return c().getDouble("duelos.comision-destruida", 0.05);
    }

    /** Aceptar: fila ESCROW en la BD (con el límite por pareja), luego se retienen las dos apuestas y empieza. */
    private void accept(Player t) {
        Challenge ch = pending.remove(t.getUniqueId());
        int secs = c().getInt("duelos.segundos-para-aceptar", 60);
        if (ch == null || System.currentTimeMillis() - ch.at() > secs * 1000L) {
            plugin.send(t, "duel-none");
            return;
        }
        Player p = Bukkit.getPlayer(ch.from());
        if (p == null) {
            plugin.send(t, "duel-offline", "jugador", "?");
            return;
        }
        if (!plugin.antiAlt().canPay(t) || blocked(t, p, t)
                || (ch.ranked() && (!rankedOpen(t) || !atColiseum(t, p, t)))) {
            return;
        }
        long stake = ch.stake();
        boolean ranked = ch.ranked();
        if (!ranked && plugin.shop().balance(t) < EconomyService.dollars(stake)) {
            plugin.send(t, "duel-no-money", "apuesta", money(stake), "dinero", plugin.shop().money(plugin.shop().balance(t)));
            return;
        }
        UUID a = p.getUniqueId();
        UUID b = t.getUniqueId();
        starting.add(a);
        starting.add(b);
        int maxPair = c().getInt("duelos.max-por-pareja-dia", 3);
        long now = System.currentTimeMillis();
        long dayStart = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
        db().transaction(conn -> {
            int today;
            try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM duels WHERE ((challenger = ? AND opponent = ?) "
                    + "OR (challenger = ? AND opponent = ?)) AND created_at >= ? AND status <> 'CANCELADO' FOR UPDATE")) {
                ps.setBytes(1, EconomyStore.bytes(a));
                ps.setBytes(2, EconomyStore.bytes(b));
                ps.setBytes(3, EconomyStore.bytes(b));
                ps.setBytes(4, EconomyStore.bytes(a));
                ps.setTimestamp(5, new Timestamp(dayStart));
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    today = rs.getInt(1);
                }
            }
            if (DuelRules.check(stake, 0, Long.MAX_VALUE, today, maxPair) != null) {
                return -1L;
            }
            try (PreparedStatement ps = conn.prepareStatement("INSERT INTO duels (challenger, opponent, stake, status, created_at, ranked) "
                    + "VALUES (?, ?, ?, 'ESCROW', ?, ?)", Statement.RETURN_GENERATED_KEYS)) {
                ps.setBytes(1, EconomyStore.bytes(a));
                ps.setBytes(2, EconomyStore.bytes(b));
                ps.setLong(3, stake);
                ps.setTimestamp(4, new Timestamp(now));
                ps.setBoolean(5, ranked);
                ps.executeUpdate();
                try (ResultSet rs = ps.getGeneratedKeys()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        }).whenComplete((id, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            starting.remove(a);
            starting.remove(b);
            if (err != null) {
                plugin.getLogger().warning("Duelos: no se pudo crear el duelo: " + AsyncDb.unwrap(err).getMessage());
                plugin.send(t, "duel-off");
                return;
            }
            if (id < 0) {
                plugin.send(t, "duel-pair-limit", "max", String.valueOf(maxPair));
                plugin.send(p, "duel-pair-limit", "max", String.valueOf(maxPair));
                return;
            }
            escrow(new Duel(id, a, b, stake, ranked));
        }));
    }

    /** Retiene las dos apuestas; si una falla, se devuelve la otra y el duelo se cancela. */
    private void escrow(Duel d) {
        Player p = Bukkit.getPlayer(d.a);
        Player t = Bukkit.getPlayer(d.b);
        double stake = EconomyService.dollars(d.stake);
        if (p == null || t == null || duels.containsKey(d.a) || duels.containsKey(d.b)) {
            close(d.dbId, null, "CANCELADO");
            return;
        }
        if (!d.ranked && !plugin.shop().withdraw(p, stake, "duelo-apuesta", d.ref())) {
            plugin.send(p, "duel-no-money", "apuesta", money(d.stake), "dinero", plugin.shop().money(plugin.shop().balance(p)));
            plugin.send(t, "duel-cancelled");
            close(d.dbId, null, "CANCELADO");
            return;
        }
        if (!d.ranked && !plugin.shop().withdraw(t, stake, "duelo-apuesta", d.ref())) {
            plugin.shop().payOffline(p, stake, "duelo-reembolso", d.ref());
            plugin.send(t, "duel-no-money", "apuesta", money(d.stake), "dinero", plugin.shop().money(plugin.shop().balance(t)));
            plugin.send(p, "duel-cancelled");
            close(d.dbId, null, "CANCELADO");
            return;
        }
        duels.put(d.a, d);
        duels.put(d.b, d);
        int count = Math.max(1, c().getInt("duelos.cuenta-atras", 3));
        for (int i = count; i >= 1; i--) {
            int n = i;
            d.tasks.add(Bukkit.getScheduler().runTaskLater(plugin, () -> both(d, "duel-countdown", "n", String.valueOf(n)), (count - i) * 20L));
        }
        d.tasks.add(Bukkit.getScheduler().runTaskLater(plugin, () -> {
            d.fighting = true;
            if (d.ranked) {
                both(d, "duel-start-ranked", "minutos", String.valueOf(c().getInt("duelos.minutos-maximos", 5)));
            } else {
                both(d, "duel-start", "premio", money(DuelRules.prize(d.stake, burn())),
                        "minutos", String.valueOf(c().getInt("duelos.minutos-maximos", 5)));
            }
            close(d.dbId, null, "EN_CURSO");
        }, count * 20L));
        d.tasks.add(Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (duels.get(d.a) == d) {
                if (!d.ranked) {
                    refund(d);
                }
                finish(d);
                close(d.dbId, null, "CANCELADO");
                both(d, d.ranked ? "duel-draw-ranked" : "duel-draw");
            }
        }, count * 20L + c().getInt("duelos.minutos-maximos", 5) * 1200L));
    }

    private void both(Duel d, String key, String... pairs) {
        for (UUID id : List.of(d.a, d.b)) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                plugin.send(p, key, pairs);
            }
        }
    }

    private void refund(Duel d) {
        double stake = EconomyService.dollars(d.stake);
        plugin.shop().payOffline(Bukkit.getOfflinePlayer(d.a), stake, "duelo-reembolso", d.ref());
        plugin.shop().payOffline(Bukkit.getOfflinePlayer(d.b), stake, "duelo-reembolso", d.ref());
    }

    private void finish(Duel d) {
        d.tasks.forEach(BukkitTask::cancel);
        duels.remove(d.a, d);
        duels.remove(d.b, d);
    }

    /** Termina con ganador: se lleva las dos apuestas menos la comisión. */
    private void win(Duel d, UUID winner) {
        if (duels.get(winner) != d) {
            return;
        }
        finish(d);
        UUID loser = d.other(winner);
        if (d.ranked) {
            rankedWin(d, winner, loser);
            return;
        }
        long prize = DuelRules.prize(d.stake, burn());
        plugin.shop().payOffline(Bukkit.getOfflinePlayer(winner), EconomyService.dollars(prize), "duelo-premio", d.ref());
        close(d.dbId, winner, "FINALIZADO");
        Player w = Bukkit.getPlayer(winner);
        Player l = Bukkit.getPlayer(loser);
        String wName = w != null ? w.getName() : String.valueOf(Bukkit.getOfflinePlayer(winner).getName());
        String lName = l != null ? l.getName() : String.valueOf(Bukkit.getOfflinePlayer(loser).getName());
        if (w != null) {
            heal(w);
            plugin.send(w, "duel-won", "jugador", lName, "premio", money(prize));
        }
        if (l != null) {
            heal(l);
            plugin.send(l, "duel-lost", "jugador", wName);
        }
    }

    // ------------------------------------------------------------------ T7.3: clasificatorios

    private boolean rankedOpen(Player p) {
        if (!c().getBoolean("duelos.clasificatorio.activo", true)) {
            plugin.send(p, "duel-ranked-off");
            return false;
        }
        VillageProjects vp = plugin.villageProjects();
        if (vp == null || !vp.unlocked("duelos-clasificatorios")) {
            plugin.send(p, "duel-ranked-locked");
            return false;
        }
        return true;
    }

    /** Si el Coliseo tiene lugar ("construccion" del proyecto), los dos tienen que estar dentro del radio. */
    private boolean atColiseum(Player to, Player p, Player q) {
        String world = c().getString("aldea-proyectos.lista.coliseo.construccion.mundo", "");
        if (world == null || world.isEmpty()) {
            return true;
        }
        org.bukkit.World w = Bukkit.getWorld(world);
        if (w == null) {
            return true;
        }
        org.bukkit.Location at = new org.bukkit.Location(w, c().getInt("aldea-proyectos.lista.coliseo.construccion.x"),
                c().getInt("aldea-proyectos.lista.coliseo.construccion.y"), c().getInt("aldea-proyectos.lista.coliseo.construccion.z"));
        double r = c().getDouble("duelos.clasificatorio.radio-coliseo", 60);
        for (Player x : List.of(p, q)) {
            if (!x.getWorld().equals(w) || x.getLocation().distanceSquared(at) > r * r) {
                plugin.send(to, "duel-ranked-coliseum", "x", String.valueOf(at.getBlockX()), "z", String.valueOf(at.getBlockZ()));
                return false;
            }
        }
        return true;
    }

    private String season() {
        return c().getString("temporada.nombre", "Temporada");
    }

    private int startRating() {
        return c().getInt("duelos.clasificatorio.puntos-iniciales", 1000);
    }

    /** Sin premio en dinero: se cierra el duelo y se actualizan los puntos (MIXTA, y BEDROCK si los dos son Bedrock). */
    private void rankedWin(Duel d, UUID winner, UUID loser) {
        close(d.dbId, winner, "FINALIZADO");
        Player w = Bukkit.getPlayer(winner);
        Player l = Bukkit.getPlayer(loser);
        if (w != null) {
            heal(w);
        }
        if (l != null) {
            heal(l);
        }
        boolean bedrock = w != null && l != null && plugin.isBedrock(w) && plugin.isBedrock(l);
        String wName = w != null ? w.getName() : String.valueOf(Bukkit.getOfflinePlayer(winner).getName());
        String lName = l != null ? l.getName() : String.valueOf(Bukkit.getOfflinePlayer(loser).getName());
        String season = season();
        int start = startRating();
        int k = c().getInt("duelos.clasificatorio.factor-k", 32);
        int floor = c().getInt("duelos.clasificatorio.puntos-minimos", 100);
        AsyncDb db = db();
        if (db == null) {
            return;
        }
        db.onMain(db.transaction(conn -> {
            int[] mixed = RatingStore.record(conn, season, "MIXTA", winner, loser, start, k, floor);
            if (bedrock) {
                RatingStore.record(conn, season, "BEDROCK", winner, loser, start, k, floor);
            }
            return mixed;
        }), r -> {
            Player wo = Bukkit.getPlayer(winner);
            Player lo = Bukkit.getPlayer(loser);
            if (wo != null) {
                plugin.send(wo, "duel-won-ranked", "jugador", lName, "puntos", String.valueOf(r[1]), "cambio", "+" + (r[1] - r[0]));
                rankTitles(wo, r[1]);
            }
            if (lo != null) {
                plugin.send(lo, "duel-lost-ranked", "jugador", wName, "puntos", String.valueOf(r[3]), "cambio", String.valueOf(r[3] - r[2]));
            }
        }, "puntos del duelo " + d.dbId);
    }

    /** Títulos por llegar a cierta puntuación (duelos.clasificatorio.titulos.&lt;id&gt;: nombre + puntos). */
    private void rankTitles(Player p, int rating) {
        var sec = c().getConfigurationSection("duelos.clasificatorio.titulos");
        if (sec == null || plugin.titles() == null) {
            return;
        }
        for (String id : sec.getKeys(false)) {
            if (rating >= sec.getInt(id + ".puntos", Integer.MAX_VALUE)) {
                plugin.titles().award(p, "coliseo:" + id, sec.getString(id + ".nombre", id));
            }
        }
    }

    private void ranking(Player p, boolean bedrock) {
        AsyncDb db = db();
        String season = season();
        String league = bedrock ? "BEDROCK" : "MIXTA";
        int size = Math.max(1, Math.min(20, c().getInt("duelos.clasificatorio.ranking-tamano", 10)));
        int start = startRating();
        UUID me = p.getUniqueId();
        db.onMain(db.query(conn -> {
            List<RatingStore.Rating> top = RatingStore.top(conn, season, league, size);
            return Map.entry(top, RatingStore.get(conn, season, league, me, start));
        }), res -> {
            if (!p.isOnline()) {
                return;
            }
            plugin.send(p, "duel-ranking-header", "liga", bedrock ? "Bedrock" : "Mixta", "temporada", season);
            if (res.getKey().isEmpty()) {
                plugin.send(p, "duel-ranking-empty");
            }
            int pos = 1;
            for (RatingStore.Rating r : res.getKey()) {
                String name = String.valueOf(Bukkit.getOfflinePlayer(r.player()).getName());
                plugin.send(p, "duel-ranking-line", "pos", String.valueOf(pos++), "jugador", name, "puntos", String.valueOf(r.rating()),
                        "victorias", String.valueOf(r.wins()), "derrotas", String.valueOf(r.losses()));
            }
            plugin.send(p, "duel-ranking-you", "puntos", String.valueOf(res.getValue()));
        }, "ranking de duelos");
    }

    private static void heal(Player p) {
        var max = p.getAttribute(Attribute.MAX_HEALTH);
        p.setHealth(max == null ? 20 : max.getValue());
        p.setFireTicks(0);
    }

    private void close(long id, UUID winner, String status) {
        AsyncDb db = db();
        if (db == null) {
            return;
        }
        boolean end = !"EN_CURSO".equals(status);
        long now = System.currentTimeMillis();
        db.query(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("UPDATE duels SET status = ?, winner = ?, ended_at = ? WHERE id = ?")) {
                ps.setString(1, status);
                ps.setBytes(2, winner == null ? null : EconomyStore.bytes(winner));
                ps.setTimestamp(3, end ? new Timestamp(now) : null);
                ps.setLong(4, id);
                return ps.executeUpdate();
            }
        }).exceptionally(e -> {
            plugin.getLogger().warning("Duelos: no se pudo marcar el duelo " + id + " como " + status + ": " + AsyncDb.unwrap(e).getMessage());
            return 0;
        });
    }

    // ------------------------------------------------------------------ combate

    private static Player attacker(EntityDamageByEntityEvent e) {
        if (e.getDamager() instanceof Player p) {
            return p;
        }
        if (e.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Player p) {
            return p;
        }
        return null;
    }

    /**
     * Entre los dos duelistas el golpe vale aunque una protección lo cancele; nadie de fuera puede meterse. El golpe
     * que mataría a un duelista se cancela y termina el duelo (no se pierde equipo).
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDamage(EntityDamageEvent e) {
        if (duels.isEmpty() || !(e.getEntity() instanceof Player victim)) {
            return;
        }
        Duel d = duels.get(victim.getUniqueId());
        if (e instanceof EntityDamageByEntityEvent ee) {
            Player att = attacker(ee);
            if (att != null && !att.equals(victim)) {
                Duel da = duels.get(att.getUniqueId());
                boolean partners = d != null && d == da && d.fighting;
                if (partners) {
                    e.setCancelled(false);
                } else if (d != null || da != null) {
                    e.setCancelled(true);   // nadie se mete en un duelo, y los duelistas no pegan a otros
                    return;
                }
            }
        }
        if (d == null || !d.fighting || e.isCancelled()) {
            return;
        }
        if (DuelRules.lethal(victim.getHealth(), victim.getAbsorptionAmount(), e.getFinalDamage())) {
            e.setCancelled(true);
            win(d, d.other(victim.getUniqueId()));
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        pending.remove(id);
        Duel d = duels.get(id);
        if (d != null) {
            win(d, d.other(id));   // desconectarse = perder
        }
    }
}
