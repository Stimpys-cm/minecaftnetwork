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
 * Se muestran en los menús y en /logros. /titulo elige uno para el chat: se guarda en el PDC del jugador
 * ({@code networksurvival:chat-title} con el texto y {@code chat-title-id} con el id) y NetworkCore Paper lo manda al
 * proxy con cada mensaje.
 */
final class Titles implements Listener, org.bukkit.command.TabExecutor {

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
            case "raid" -> "raid-temporada.premio.titulo";   // T7.5: raid:<temporada>; el nombre es el de la temporada actual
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
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                owned.put(id, ConcurrentHashMap.newKeySet());
                owned.get(id).addAll(set);
                refreshChatTitle(p);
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

    // ------------------------------------------------------------------ título en el chat

    private org.bukkit.NamespacedKey textKey() {
        return new org.bukkit.NamespacedKey(plugin, "chat-title");
    }

    private org.bukkit.NamespacedKey idKey() {
        return new org.bukkit.NamespacedKey(plugin, "chat-title-id");
    }

    private int maxLength() {
        return Math.max(4, Math.min(32, plugin.getConfig().getInt("titulos-chat.largo-maximo", 24)));
    }

    /** Al cargar: el nombre se vuelve a leer del config (por si cambió); si ya no lo tiene o no cabe, se quita. */
    private void refreshChatTitle(Player p) {
        var pdc = p.getPersistentDataContainer();
        String id = pdc.get(idKey(), org.bukkit.persistence.PersistentDataType.STRING);
        if (id == null) {
            pdc.remove(textKey());
            return;
        }
        String name = name(id);
        if (!of(p).contains(id) || !TitleRules.fits(Botanic.MM.stripTags(name), maxLength())
                || !plugin.getConfig().getBoolean("titulos-chat.activado", true)) {
            pdc.remove(idKey());
            pdc.remove(textKey());
            return;
        }
        pdc.set(textKey(), org.bukkit.persistence.PersistentDataType.STRING, name);
    }

    private void choose(Player p, String id) {
        if (!of(p).contains(id)) {
            plugin.send(p, "chat-title-none");
            return;
        }
        String name = name(id);
        if (!TitleRules.fits(Botanic.MM.stripTags(name), maxLength())) {
            plugin.send(p, "chat-title-long", "max", String.valueOf(maxLength()));
            return;
        }
        p.getPersistentDataContainer().set(idKey(), org.bukkit.persistence.PersistentDataType.STRING, id);
        p.getPersistentDataContainer().set(textKey(), org.bukkit.persistence.PersistentDataType.STRING, name);
        plugin.send(p, "chat-title-set", "title", name);
    }

    private void clear(Player p) {
        p.getPersistentDataContainer().remove(idKey());
        p.getPersistentDataContainer().remove(textKey());
        plugin.send(p, "chat-title-cleared");
    }

    @Override
    public boolean onCommand(org.bukkit.command.CommandSender s, org.bukkit.command.Command cmd, String label, String[] args) {
        if (!(s instanceof Player p)) {
            plugin.send(s, "only-players");
            return true;
        }
        if (!plugin.getConfig().getBoolean("titulos-chat.activado", true)) {
            plugin.send(p, "chat-title-off");
            return true;
        }
        if (!loaded(p)) {
            plugin.send(p, "chat-title-loading");
            return true;
        }
        if (args.length > 0 && (args[0].equalsIgnoreCase("quitar") || args[0].equalsIgnoreCase("ninguno"))) {
            clear(p);
            return true;
        }
        open(p, 0);
        return true;
    }

    @Override
    public java.util.List<String> onTabComplete(org.bukkit.command.CommandSender s, org.bukkit.command.Command cmd, String label, String[] args) {
        return args.length == 1 && "quitar".startsWith(args[0].toLowerCase(java.util.Locale.ROOT)) ? java.util.List.of("quitar") : java.util.List.of();
    }

    /** Hasta 5 títulos por página, más "Quitar" y "Más". */
    private void open(Player p, int page) {
        java.util.List<String> mine = new java.util.ArrayList<>(of(p));
        if (mine.isEmpty()) {
            plugin.send(p, "chat-title-empty");
            return;
        }
        int per = 5;
        int pg = TitleRules.page(mine.size(), page, per);
        int pages = TitleRules.pages(mine.size(), per);
        String current = p.getPersistentDataContainer().get(idKey(), org.bukkit.persistence.PersistentDataType.STRING);
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<gold>Tu título" + (pages > 1 ? " <dark_gray>(" + (pg + 1) + "/" + pages + ")" : "");
            }

            @Override
            java.util.List<String> text(Player viewer) {
                return java.util.List.of("Elige el título que sale antes de tu nombre en el chat.",
                        "Ahora: " + (current == null ? "ninguno" : Botanic.MM.stripTags(name(current))));
            }

            @Override
            java.util.List<Button> buttons(Player viewer) {
                java.util.List<Button> out = new java.util.ArrayList<>();
                for (String id : mine.subList(pg * per, Math.min(mine.size(), pg * per + per))) {
                    boolean on = id.equals(current);
                    out.add(new Button(name(id), on ? org.bukkit.Material.NAME_TAG : org.bukkit.Material.PAPER,
                            java.util.List.of(on ? "Es el que llevas" : "Usar este"), x -> choose(x, id)));
                }
                out.add(new Button("<red>Sin título", org.bukkit.Material.BARRIER, java.util.List.of("No mostrar ninguno"), Titles.this::clear));
                if (pages > 1) {
                    out.add(new Button("<yellow>Más títulos", org.bukkit.Material.ARROW, java.util.List.of("Página " + ((pg + 1) % pages + 1)),
                            x -> open(x, (pg + 1) % pages)));
                }
                return out;
            }
        });
    }
}
