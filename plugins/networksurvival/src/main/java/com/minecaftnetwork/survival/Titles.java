package com.minecaftnetwork.survival;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Títulos ganados (T2.7): por completar familias del Bestiario y capítulos de la Bitácora. Tabla {@code player_titles}.
 * Por ahora se muestran en los menús y en /logros; ponerlos en el chat queda para otra tarea.
 */
final class Titles implements Listener {

    private final NetworkSurvival plugin;
    private final Map<UUID, Set<String>> owned = new ConcurrentHashMap<>();
    private final Set<String> inFlight = ConcurrentHashMap.newKeySet();

    Titles(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    private AsyncDb db() {
        return plugin.dataLayer() == null ? null : plugin.dataLayer().db();
    }

    void start() {
        Bukkit.getOnlinePlayers().forEach(p -> load(p.getUniqueId()));
    }

    Set<String> of(Player p) {
        return owned.getOrDefault(p.getUniqueId(), Set.of());
    }

    /** Nombre para mostrar de un título ("familia:no-muertos", "capitulo:raices"). */
    String name(String titleId) {
        int i = titleId.indexOf(':');
        String kind = i < 0 ? "" : titleId.substring(0, i);
        String id = titleId.substring(i + 1);
        String path = switch (kind) {
            case "familia" -> "bestiario.familias." + id + ".titulo";
            case "capitulo" -> "bitacora.capitulos." + id + ".titulo";
            case "mentor" -> "mentoria.titulo";
            case "pesadilla" -> "mazmorras.pesadilla.ranking.titulo";
            case "pase" -> null;
            case "podio" -> null;
            case "jefe" -> "jefes." + id + ".titulo";   // T5.8: jefes remezclados
            case "gratitud" -> "boosters.gracias.titulos." + id + ".nombre";   // T6.3: canjeados con Puntos de Gratitud
            case "coliseo" -> "duelos.clasificatorio.titulos." + id + ".nombre";   // T7.3: puntos del ranking de duelos
            default -> null;
        };
        if (kind.equals("pase")) {
            return "Pase nivel " + id.substring(id.indexOf('-') + 1);   // T5.6: pase:<temporada>-<nivel>
        }
        if (kind.equals("podio")) {
            return "Podio de temporada #" + id.substring(id.indexOf('-') + 1);   // T5.6: podio:<temporada>-<puesto>
        }
        return path == null ? id : plugin.getConfig().getString(path, id);
    }

    boolean loaded(Player p) {
        return owned.containsKey(p.getUniqueId());
    }

    private void load(UUID id) {
        AsyncDb db = db();
        if (db == null) {
            return;
        }
        db.onMain(db.query(c -> {
            Set<String> out = new LinkedHashSet<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT title_id FROM player_titles WHERE uuid = ? ORDER BY earned_at")) {
                ps.setBytes(1, EconomyStore.bytes(id));
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(rs.getString(1));
                    }
                }
            }
            return out;
        }), set -> {
            if (Bukkit.getPlayer(id) != null) {
                owned.put(id, ConcurrentHashMap.newKeySet());
                owned.get(id).addAll(set);
            }
        }, "títulos de " + id);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        load(e.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        owned.remove(e.getPlayer().getUniqueId());
    }

    /** Da el título una vez. name: texto que se anuncia. */
    void award(Player p, String titleId, String name) {
        AsyncDb db = db();
        UUID id = p.getUniqueId();
        Set<String> mine = owned.get(id);
        String key = id + "|" + titleId;
        if (db == null || mine == null || mine.contains(titleId) || !inFlight.add(key)) {
            return;
        }
        long now = System.currentTimeMillis();
        db.query(c -> {
            try (PreparedStatement ps = c.prepareStatement("INSERT IGNORE INTO player_titles (uuid, title_id, earned_at) VALUES (?, ?, ?)")) {
                ps.setBytes(1, EconomyStore.bytes(id));
                ps.setString(2, titleId);
                ps.setTimestamp(3, new Timestamp(now));
                return ps.executeUpdate();
            }
        }).whenComplete((n, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            inFlight.remove(key);
            if (err != null) {
                plugin.getLogger().warning("Títulos: no se pudo guardar " + titleId + " de " + p.getName() + ": " + AsyncDb.unwrap(err).getMessage());
                return;
            }
            mine.add(titleId);
            if (n != null && n == 1 && p.isOnline()) {
                p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1.1f);
                plugin.send(p, "title-earned", "title", name);
                plugin.progress().checkAchievements(p);
            }
        }));
    }
}
