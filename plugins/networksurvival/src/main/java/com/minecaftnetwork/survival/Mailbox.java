package com.minecaftnetwork.survival;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;

/**
 * Buzón (T1.6): objetos que se le deben a un jugador (subastas caducadas, compras que no cabían, duelos...). Vive en la
 * tabla {@code mailbox}; se recoge con /buzon (cofre en Java, formulario en Bedrock) o /subasta recoger. Cada objeto se
 * marca como recogido en la base de datos ANTES de darlo: dos clics o dos servidores no lo duplican.
 */
final class Mailbox implements Listener, TabExecutor {

    record Entry(long id, ItemStack item, String source) {}

    private final NetworkSurvival plugin;
    private final Map<UUID, List<Entry>> cache = new HashMap<>();
    private final Set<UUID> busy = new HashSet<>();

    Mailbox(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    private AsyncDb db() {
        return plugin.dataLayer() == null ? null : plugin.dataLayer().db();
    }

    boolean available() {
        return db() != null;
    }

    void start() {
        Bukkit.getOnlinePlayers().forEach(p -> reload(p.getUniqueId(), false));
    }

    int count(UUID id) {
        return cache.getOrDefault(id, List.of()).size();
    }

    List<Entry> entries(UUID id) {
        return List.copyOf(cache.getOrDefault(id, List.of()));
    }

    /** Vuelve a leer el buzón de un jugador conectado (p. ej. después de que la BD le metiera algo). */
    void reload(UUID id, boolean notify) {
        AsyncDb db = db();
        if (db == null) {
            return;
        }
        db.onMain(db.query(c -> AuctionStore.unclaimed(c, id)), rows -> {
            Player p = Bukkit.getPlayer(id);
            if (p == null) {
                return;
            }
            List<Entry> list = new ArrayList<>();
            for (AuctionStore.Mail m : rows) {
                if (!"ITEM".equals(m.kind()) || m.payload() == null) {
                    continue;   // de momento el buzón solo guarda objetos
                }
                try {
                    list.add(new Entry(m.id(), ItemStack.deserializeBytes(m.payload()), m.source()));
                } catch (RuntimeException e) {
                    plugin.getLogger().warning("Buzón: objeto " + m.id() + " de " + p.getName() + " dañado, se deja en la BD (" + e.getMessage() + ")");
                }
            }
            int before = count(id);
            cache.put(id, list);
            if (notify && list.size() > before) {
                plugin.send(p, "mail-waiting", "count", String.valueOf(list.size()));
            }
        }, "buzón de " + id);
    }

    /** Guarda un objeto en el buzón de alguien (conectado o no). */
    void send(UUID owner, ItemStack item, String source) {
        AsyncDb db = db();
        if (db == null || item == null || item.getType().isAir()) {
            return;
        }
        byte[] bytes = item.serializeAsBytes();
        ItemStack copy = item.clone();
        db.query(c -> AuctionStore.mailItem(c, owner, bytes, source, System.currentTimeMillis())).whenComplete((id, err) ->
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (err != null) {
                        plugin.getLogger().severe("Buzón: no se pudo guardar " + Auctions.name(copy) + " para " + owner + " ("
                                + AsyncDb.unwrap(err).getMessage() + "). Objeto en bytes base64: "
                                + java.util.Base64.getEncoder().encodeToString(bytes));
                        return;
                    }
                    Player p = Bukkit.getPlayer(owner);
                    if (p != null) {
                        cache.computeIfAbsent(owner, k -> new ArrayList<>()).add(new Entry(id, copy, source));
                        plugin.send(p, "mail-new", "item", Auctions.name(copy));
                    }
                }));
    }

    /** Recoge todo lo que quepa. */
    void claimAll(Player p) {
        claim(p, entries(p.getUniqueId()));
    }

    void claim(Player p, List<Entry> wanted) {
        AsyncDb db = db();
        if (db == null) {
            plugin.send(p, "mail-closed");
            return;
        }
        UUID id = p.getUniqueId();
        if (wanted.isEmpty()) {
            plugin.send(p, "auction-nothing");
            return;
        }
        if (!busy.add(id)) {
            return;   // ya hay una entrega en camino
        }
        int free = 0;
        for (ItemStack it : p.getInventory().getStorageContents()) {
            if (it == null || it.getType().isAir()) {
                free++;
            }
        }
        List<Entry> picks = new ArrayList<>(wanted.subList(0, Math.min(free, wanted.size())));
        if (picks.isEmpty()) {
            busy.remove(id);
            plugin.send(p, "auction-collect-full", "left", String.valueOf(count(id)));
            return;
        }
        List<Entry> list = cache.getOrDefault(id, new ArrayList<>());
        list.removeAll(picks);
        long now = System.currentTimeMillis();
        db.transaction(c -> {
            List<Long> ok = new ArrayList<>();
            for (Entry e : picks) {
                if (AuctionStore.claim(c, e.id(), id, now)) {
                    ok.add(e.id());
                }
            }
            return ok;
        }).whenComplete((ok, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            busy.remove(id);
            if (err != null) {
                cache.computeIfAbsent(id, k -> new ArrayList<>()).addAll(0, picks);   // nada cambió en la BD
                plugin.getLogger().warning("Buzón: no se pudo recoger (" + AsyncDb.unwrap(err).getMessage() + ")");
                plugin.send(p, "mail-closed");
                return;
            }
            int given = 0;
            for (Entry e : picks) {
                if (!ok.contains(e.id())) {
                    continue;   // ya se había recogido
                }
                given++;
                if (!p.isOnline()) {
                    send(id, e.item(), e.source());
                    continue;
                }
                for (ItemStack left : p.getInventory().addItem(e.item()).values()) {
                    send(id, left, e.source());   // se llenó mientras tanto: vuelve al buzón
                }
            }
            int left = count(id);
            if (left > 0) {
                plugin.send(p, "auction-collect-full", "left", String.valueOf(left));
            } else {
                plugin.send(p, "auction-collected", "count", String.valueOf(given));
            }
        }));
    }

    /** El buzón: hasta 6 objetos y "recoger todo". */
    void open(Player p) {
        if (!available()) {
            plugin.send(p, "mail-closed");
            return;
        }
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<dark_green>Buzón";
            }

            @Override
            List<String> text(Player viewer) {
                int n = count(viewer.getUniqueId());
                return n == 0 ? List.of("No tienes nada por recoger.")
                        : List.of("Tienes " + n + " objeto(s) por recoger.", "Toca uno para recogerlo, o recoge todo.");
            }

            @Override
            List<Button> buttons(Player viewer) {
                List<Button> out = new ArrayList<>();
                List<Entry> list = entries(viewer.getUniqueId());
                for (Entry e : list.subList(0, Math.min(6, list.size()))) {
                    out.add(new Button(Auctions.name(e.item()), e.item().getType(), List.of("De: " + e.source()), pl -> {
                        claim(pl, List.of(e));
                    }));
                }
                if (!list.isEmpty()) {
                    out.add(new Button("<green>Recoger todo", org.bukkit.Material.HOPPER, List.of(list.size() + " objeto(s)"), Mailbox.this::claimAll));
                }
                return out;
            }
        });
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        Bukkit.getScheduler().runTaskLater(plugin, () -> reload(id, true), 60L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        cache.remove(e.getPlayer().getUniqueId());
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] args) {
        if (!(s instanceof Player p)) {
            plugin.send(s, "only-players");
            return true;
        }
        if (args.length > 0 && args[0].equalsIgnoreCase("recoger")) {
            claimAll(p);
        } else {
            open(p);
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] args) {
        return args.length == 1 && "recoger".startsWith(args[0].toLowerCase(java.util.Locale.ROOT)) ? List.of("recoger") : List.of();
    }
}
