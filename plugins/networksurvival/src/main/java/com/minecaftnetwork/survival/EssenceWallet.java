package com.minecaftnetwork.survival;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

/**
 * Esencias virtuales (T2.4): piedra, bosque, cosecha, mar, sombra, Polvo Estelar y Fragmentos de Estrella viven en la
 * tabla {@code essences} (no como objetos, así no se duplican con bugs de inventario). En memoria mientras el
 * jugador está conectado; cada cambio se escribe en otro hilo como suma (+/-) con su fila en {@code essence_ledger}.
 * Las estrellas de fuentes directas tienen tope semanal ({@code weekly_counters.stars_earned}). Las esencias que
 * todavía son objetos se convierten solas al recogerlas, al cerrar un inventario, al entrar y cada minuto.
 */
final class EssenceWallet implements Listener {

    static final List<String> TYPES = List.of("piedra", "bosque", "cosecha", "mar", "sombra", "polvo", "estrella");
    private static final Map<String, String> COLUMN = Map.of("piedra", "piedra", "bosque", "bosque", "cosecha", "cosecha",
            "mar", "mar", "sombra", "sombra", "polvo", "polvo_estelar", "estrella", "estrellas");
    private static final Map<String, String> LEDGER = Map.of("piedra", "PIEDRA", "bosque", "BOSQUE", "cosecha", "COSECHA",
            "mar", "MAR", "sombra", "SOMBRA", "polvo", "POLVO", "estrella", "ESTRELLA");

    private record Delta(String type, int amount, String reason) {}

    private static final class Purse {
        final Map<String, Integer> amounts = new HashMap<>();
        final List<Delta> pending = new ArrayList<>();   // cambios mientras se carga
        int starsWeek;
        String week = "";
        boolean loaded;
    }

    private final NetworkSurvival plugin;
    private final Map<UUID, Purse> purses = new HashMap<>();
    private BukkitTask task;

    EssenceWallet(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    private AsyncDb db() {
        return plugin.dataLayer() == null ? null : plugin.dataLayer().db();
    }

    boolean available() {
        return db() != null;
    }

    void start() {
        Bukkit.getOnlinePlayers().forEach(p -> load(p.getUniqueId()));
        task = Bukkit.getScheduler().runTaskTimer(plugin, () -> Bukkit.getOnlinePlayers().forEach(this::convertItems), 1200L, 1200L);
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    boolean loaded(Player p) {
        Purse pu = purses.get(p.getUniqueId());
        return pu != null && pu.loaded;
    }

    int get(Player p, String type) {
        Purse pu = purses.get(p.getUniqueId());
        return pu == null ? 0 : pu.amounts.getOrDefault(type, 0);
    }

    private void load(UUID id) {
        AsyncDb db = db();
        if (db == null) {
            return;
        }
        Purse pu = purses.computeIfAbsent(id, k -> new Purse());
        String week = EssenceRules.isoWeek(LocalDate.now());
        db.onMain(db.query(c -> {
            Map<String, Integer> out = new HashMap<>();
            try (PreparedStatement ps = c.prepareStatement("INSERT IGNORE INTO essences (uuid) VALUES (?)")) {
                ps.setBytes(1, EconomyStore.bytes(id));
                ps.executeUpdate();
            }
            try (PreparedStatement ps = c.prepareStatement("SELECT piedra, bosque, cosecha, mar, sombra, polvo_estelar, estrellas FROM essences WHERE uuid = ?")) {
                ps.setBytes(1, EconomyStore.bytes(id));
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        for (int i = 0; i < TYPES.size(); i++) {
                            out.put(TYPES.get(i), rs.getInt(i + 1));
                        }
                    }
                }
            }
            try (PreparedStatement ps = c.prepareStatement("SELECT stars_earned FROM weekly_counters WHERE uuid = ? AND iso_week = ?")) {
                ps.setBytes(1, EconomyStore.bytes(id));
                ps.setString(2, week);
                try (ResultSet rs = ps.executeQuery()) {
                    out.put("_semana", rs.next() ? rs.getInt(1) : 0);
                }
            }
            return out;
        }), map -> {
            Purse now = purses.get(id);
            if (now != pu) {
                return;   // salió mientras cargaba
            }
            pu.starsWeek = map.remove("_semana");
            pu.week = week;
            pu.amounts.putAll(map);
            pu.loaded = true;
            for (Delta d : pu.pending) {
                apply(id, pu, d);
            }
            pu.pending.clear();
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                convertItems(p);
            }
        }, "esencias de " + id);
    }

    private void apply(UUID id, Purse pu, Delta d) {
        pu.amounts.merge(d.type(), d.amount(), Integer::sum);
        write(id, d);
    }

    private void write(UUID id, Delta d) {
        String col = COLUMN.get(d.type());
        long now = System.currentTimeMillis();
        db().transaction(c -> {
            // la columna sale de una lista fija, nunca del jugador
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO essences (uuid, " + col + ") VALUES (?, ?) "
                    + "ON DUPLICATE KEY UPDATE " + col + " = " + col + " + ?, version = version + 1")) {
                ps.setBytes(1, EconomyStore.bytes(id));
                ps.setInt(2, Math.max(0, d.amount()));
                ps.setInt(3, d.amount());
                ps.executeUpdate();
            }
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO essence_ledger (ts, uuid, essence, delta, reason) VALUES (?, ?, ?, ?, ?)")) {
                ps.setTimestamp(1, new Timestamp(now));
                ps.setBytes(2, EconomyStore.bytes(id));
                ps.setString(3, LEDGER.get(d.type()));
                ps.setInt(4, d.amount());
                ps.setString(5, d.reason().length() > 48 ? d.reason().substring(0, 48) : d.reason());
                ps.executeUpdate();
            }
            return null;
        }).exceptionally(e -> {
            plugin.getLogger().severe("Esencias: no se guardó " + d.amount() + " " + d.type() + " de " + id + " (" + d.reason() + "): "
                    + AsyncDb.unwrap(e).getMessage());
            return null;
        });
    }

    /** Da esencias (si no ha cargado, se aplican al terminar de cargar). Devuelve lo que se dio. */
    int add(Player p, String type, int amount, String reason) {
        if (amount <= 0 || !COLUMN.containsKey(type) || db() == null) {
            return 0;
        }
        Purse pu = purses.computeIfAbsent(p.getUniqueId(), k -> new Purse());
        Delta d = new Delta(type, amount, reason);
        if (pu.loaded) {
            apply(p.getUniqueId(), pu, d);
        } else {
            pu.pending.add(d);
        }
        return amount;
    }

    /** Estrellas de una fuente directa (jefes, mazmorras, fuente...): respetan el tope semanal. */
    int addStars(Player p, int amount, String reason) {
        Purse pu = purses.get(p.getUniqueId());
        if (pu == null || !pu.loaded || db() == null) {
            return 0;
        }
        String week = EssenceRules.isoWeek(LocalDate.now());
        if (!week.equals(pu.week)) {
            pu.week = week;
            pu.starsWeek = 0;
        }
        int cap = plugin.getConfig().getInt("esencias.estrellas-por-semana", 4);
        int give = EssenceRules.starsAllowed(pu.starsWeek, amount, cap);
        if (give < amount) {
            plugin.send(p, "stars-weekly-cap", "max", String.valueOf(cap));
        }
        if (give <= 0) {
            return 0;
        }
        pu.starsWeek += give;
        UUID id = p.getUniqueId();
        int n = give;
        db().query(c -> {
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO weekly_counters (uuid, iso_week, stars_earned) VALUES (?, ?, ?) "
                    + "ON DUPLICATE KEY UPDATE stars_earned = stars_earned + VALUES(stars_earned)")) {
                ps.setBytes(1, EconomyStore.bytes(id));
                ps.setString(2, week);
                ps.setInt(3, n);
                return ps.executeUpdate();
            }
        }).exceptionally(e -> 0);
        return add(p, "estrella", give, reason);
    }

    /** Cobra si alcanza; false si no (no cambia nada). Solo con el monedero cargado. */
    boolean take(Player p, String type, int amount, String reason) {
        Purse pu = purses.get(p.getUniqueId());
        if (amount <= 0) {
            return true;
        }
        if (pu == null || !pu.loaded || pu.amounts.getOrDefault(type, 0) < amount) {
            return false;
        }
        apply(p.getUniqueId(), pu, new Delta(type, -amount, reason));
        return true;
    }

    /** Pasa a virtual las esencias que el jugador tiene como objeto. */
    void convertItems(Player p) {
        if (!loaded(p) || plugin.items() == null) {
            return;
        }
        ItemStack[] contents = p.getInventory().getStorageContents();
        boolean changed = false;
        Map<String, Integer> got = new HashMap<>();
        for (int i = 0; i < contents.length; i++) {
            String type = plugin.items().essenceOf(contents[i]);
            if (type != null && COLUMN.containsKey(type)) {
                got.merge(type, contents[i].getAmount(), Integer::sum);
                contents[i] = null;
                changed = true;
            }
        }
        if (!changed) {
            return;
        }
        p.getInventory().setStorageContents(contents);
        got.forEach((type, n) -> add(p, type, n, "CONVERTIR_OBJETO"));
        plugin.send(p, "essences-converted", "lista", String.join(", ", got.entrySet().stream()
                .map(e -> e.getValue() + " " + Botanic.MM.stripTags(plugin.items().essenceName(e.getKey()))).toList()));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent e) {
        if (!(e.getEntity() instanceof Player p) || !loaded(p) || plugin.items() == null) {
            return;
        }
        String type = plugin.items().essenceOf(e.getItem().getItemStack());
        if (type == null || !COLUMN.containsKey(type)) {
            return;
        }
        e.setCancelled(true);
        int n = e.getItem().getItemStack().getAmount();
        e.getItem().remove();
        add(p, type, n, "CONVERTIR_OBJETO");
        p.sendActionBar(Botanic.MM.deserialize("<light_purple>✦ +" + n + " " + Botanic.MM.stripTags(plugin.items().essenceName(type))));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent e) {
        if (e.getPlayer() instanceof Player p) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (p.isOnline()) {
                    convertItems(p);
                }
            });
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        load(e.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Purse pu = purses.remove(e.getPlayer().getUniqueId());
        if (pu != null && !pu.loaded && !pu.pending.isEmpty()) {
            // salió antes de cargar: lo pendiente va directo a la BD
            pu.pending.forEach(d -> write(e.getPlayer().getUniqueId(), d));
        }
    }
}
