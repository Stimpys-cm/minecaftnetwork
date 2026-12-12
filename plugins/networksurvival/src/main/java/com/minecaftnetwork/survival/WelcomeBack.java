package com.minecaftnetwork.survival;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

/**
 * Bienvenida de regreso (GDD › Volver es fácil). Quien vuelve tras {@code regreso.dias-ausente} días sin jugar recibe un
 * resumen (su ciudad, sus parcelas, su dinero, el buzón, la temporada y los Proyectos de la Aldea) y unas misiones de
 * reenganche con premio, que cuentan con las mismas fuentes que la XP del Pase. El progreso va en el PDC del jugador.
 * /regreso muestra las misiones.
 */
final class WelcomeBack implements Listener, TabExecutor {

    private final NetworkSurvival plugin;
    private final NamespacedKey startKey;
    private final NamespacedKey progressKey;
    private final NamespacedKey claimedKey;

    WelcomeBack(NetworkSurvival plugin) {
        this.plugin = plugin;
        this.startKey = new NamespacedKey(plugin, "return-start");
        this.progressKey = new NamespacedKey(plugin, "return-progress");
        this.claimedKey = new NamespacedKey(plugin, "return-claimed");
    }

    private ConfigurationSection cfg() {
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("regreso");
        return c == null ? plugin.getConfig().createSection("regreso") : c;
    }

    private boolean enabled() {
        return cfg().getBoolean("activado", true);
    }

    private List<Map<?, ?>> missions() {
        return cfg().getMapList("misiones");
    }

    private int[] need() {
        List<Map<?, ?>> ms = missions();
        int[] out = new int[ms.size()];
        for (int i = 0; i < out.length; i++) {
            Object n = ms.get(i).get("cantidad");
            out[i] = n instanceof Number num ? Math.max(1, num.intValue()) : 1;
        }
        return out;
    }

    private static List<String> sources(Map<?, ?> m) {
        Object f = m.get("fuentes");
        List<String> out = new ArrayList<>();
        if (f instanceof List<?> l) {
            l.forEach(x -> out.add(String.valueOf(x)));
        } else if (f != null) {
            out.add(String.valueOf(f));
        }
        return out;
    }

    private boolean active(Player p) {
        PersistentDataContainer pdc = p.getPersistentDataContainer();
        long start = pdc.getOrDefault(startKey, PersistentDataType.LONG, 0L);
        return start > 0 && !pdc.has(claimedKey) && WelcomeRules.open(start, System.currentTimeMillis(), cfg().getInt("dias-para-completar", 7));
    }

    // ---------------------------------------------------------------- al entrar

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (!enabled() || plugin.antiAlt() == null) {
            return;
        }
        long previous = plugin.antiAlt().previousSeen(p.getUniqueId());
        long now = System.currentTimeMillis();
        if (!WelcomeRules.returning(previous, now, cfg().getInt("dias-ausente", 14))) {
            return;
        }
        long days = WelcomeRules.daysAway(previous, now);
        PersistentDataContainer pdc = p.getPersistentDataContainer();
        if (!missions().isEmpty()) {
            pdc.set(startKey, PersistentDataType.LONG, now);
            pdc.set(progressKey, PersistentDataType.STRING, WelcomeRules.format(new int[missions().size()]));
            pdc.remove(claimedKey);
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> summary(p, days), 60L);
    }

    /** Resumen de lo que pasó: la parte de la base de datos se lee fuera del hilo principal. */
    private void summary(Player p, long days) {
        if (!p.isOnline()) {
            return;
        }
        UUID id = p.getUniqueId();
        AsyncDb db = plugin.dataLayer() == null ? null : plugin.dataLayer().db();
        if (db == null) {
            show(p, days, null, 0, 0);
            return;
        }
        db.onMain(db.query(c -> {
            String[] city = null;
            try (PreparedStatement ps = c.prepareStatement("SELECT ci.name, ci.level, ci.state FROM city_members m JOIN cities ci ON ci.id = m.city_id "
                    + "WHERE m.uuid = ? AND ci.state <> 'DISUELTA'")) {
                ps.setBytes(1, EconomyStore.bytes(id));
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        city = new String[] {rs.getString(1), String.valueOf(rs.getInt(2)), rs.getString(3)};
                    }
                }
            }
            int ok = 0;
            int late = 0;
            try (PreparedStatement ps = c.prepareStatement("SELECT state, COUNT(*) FROM plots WHERE owner = ? GROUP BY state")) {
                ps.setBytes(1, EconomyStore.bytes(id));
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        if ("OCUPADA".equals(rs.getString(1))) {
                            ok += rs.getInt(2);
                        } else {
                            late += rs.getInt(2);
                        }
                    }
                }
            }
            return new Object[] {city, ok, late};
        }), r -> show(p, days, (String[]) r[0], (Integer) r[1], (Integer) r[2]), "bienvenida de regreso");
    }

    private void show(Player p, long days, String[] city, int plotsOk, int plotsLate) {
        if (!p.isOnline()) {
            return;
        }
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1.2f);
        plugin.send(p, "welcome-back-header", "player", p.getName(), "days", String.valueOf(days));
        if (city != null) {
            String level = plugin.getConfig().getString("ciudades.niveles." + city[1] + ".nombre", "nivel " + city[1]);
            plugin.send(p, "ACTIVA".equals(city[2]) ? "welcome-back-city" : "welcome-back-city-trouble", "city", city[0], "level", level, "state", city[2]);
        }
        if (plotsOk > 0) {
            plugin.send(p, "welcome-back-plots", "count", String.valueOf(plotsOk));
        }
        if (plotsLate > 0) {
            plugin.send(p, "welcome-back-plots-late", "count", String.valueOf(plotsLate));
        }
        plugin.send(p, "welcome-back-money", "money", plugin.shop().money(plugin.shop().balance(p)));
        int mail = plugin.mailbox() == null ? 0 : plugin.mailbox().count(p.getUniqueId());
        if (mail > 0) {
            plugin.send(p, "welcome-back-mail", "count", String.valueOf(mail));
        }
        String season = plugin.getConfig().getString("temporada.nombre", "");
        if (!season.isEmpty()) {
            plugin.send(p, "welcome-back-season", "season", season);
        }
        VillageProjects vp = plugin.villageProjects();
        if (vp != null) {
            for (String id : vp.active()) {
                plugin.send(p, "welcome-back-project", "project", Botanic.MM.stripTags(plugin.getConfig().getString("aldea-proyectos.lista." + id + ".nombre", id)),
                        "percent", String.valueOf(Math.round(vp.progress(id) * 100)));
            }
        }
        if (active(p)) {
            plugin.send(p, "welcome-back-missions", "days", String.valueOf(cfg().getInt("dias-para-completar", 7)));
        }
    }

    // ---------------------------------------------------------------- misiones

    /** Lo llama el Pase con cada fuente de XP (misión diaria, grieta, mazmorra...). */
    void count(Player p, String source) {
        if (!enabled() || p == null || !active(p)) {
            return;
        }
        List<Map<?, ?>> ms = missions();
        int[] need = need();
        PersistentDataContainer pdc = p.getPersistentDataContainer();
        int[] prog = WelcomeRules.parse(pdc.get(progressKey, PersistentDataType.STRING), ms.size());
        boolean changed = false;
        for (int i = 0; i < ms.size(); i++) {
            if (prog[i] < need[i] && sources(ms.get(i)).contains(source)) {
                prog[i]++;
                changed = true;
                if (prog[i] >= need[i]) {
                    plugin.send(p, "welcome-back-step", "mission", String.valueOf(ms.get(i).get("nombre")));
                }
            }
        }
        if (!changed) {
            return;
        }
        pdc.set(progressKey, PersistentDataType.STRING, WelcomeRules.format(prog));
        if (WelcomeRules.allDone(prog, need)) {
            pdc.set(claimedKey, PersistentDataType.BYTE, (byte) 1);
            reward(p);
        }
    }

    private void reward(Player p) {
        ConfigurationSection r = cfg().getConfigurationSection("premio");
        double money = r == null ? 0 : r.getDouble("dinero", 0);
        double paid = money > 0 ? plugin.shop().pay(p, money, "regreso", "misiones de regreso") : 0;
        ConfigurationSection keys = r == null ? null : r.getConfigurationSection("llaves");
        if (keys != null) {
            for (String crate : keys.getKeys(false)) {
                plugin.crates().giveKeys(p.getUniqueId(), crate, keys.getInt(crate));
            }
        }
        ConfigurationSection ess = r == null ? null : r.getConfigurationSection("esencias");
        if (ess != null) {
            for (String k : ess.getKeys(false)) {
                plugin.items().giveEssence(p, k, ess.getInt(k));
            }
        }
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1f);
        plugin.send(p, "welcome-back-done", "money", plugin.shop().money(paid));
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] args) {
        if (!(s instanceof Player p)) {
            plugin.send(s, "only-players");
            return true;
        }
        if (!enabled() || !active(p)) {
            plugin.send(p, "welcome-back-none", "days", String.valueOf(cfg().getInt("dias-ausente", 14)));
            return true;
        }
        List<Map<?, ?>> ms = missions();
        int[] need = need();
        int[] prog = WelcomeRules.parse(p.getPersistentDataContainer().get(progressKey, PersistentDataType.STRING), ms.size());
        long start = p.getPersistentDataContainer().getOrDefault(startKey, PersistentDataType.LONG, 0L);
        long left = Math.max(0, (start + cfg().getInt("dias-para-completar", 7) * 86_400_000L - System.currentTimeMillis()) / 3_600_000L);
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<gold>Misiones de regreso";
            }

            @Override
            List<String> text(Player viewer) {
                return List.of("¡Qué bueno verte de nuevo! Completa estas misiones para un premio de bienvenida.",
                        "Quedan " + (left / 24) + " días y " + (left % 24) + " horas.");
            }

            @Override
            List<Button> buttons(Player viewer) {
                List<Button> out = new ArrayList<>();
                for (int i = 0; i < ms.size() && i < 6; i++) {
                    boolean done = prog[i] >= need[i];
                    out.add(new Button((done ? "<green>✔ " : "<yellow>") + ms.get(i).get("nombre"), done ? Material.LIME_DYE : Material.PAPER,
                            List.of(Math.min(prog[i], need[i]) + " de " + need[i]), x -> { }));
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
}
