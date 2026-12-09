package com.minecaftnetwork.survival;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerExpChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Eventos automáticos: cada cierto tiempo empieza uno al azar durante unos minutos, con aviso, título y barra
 * de jefe con la cuenta atrás. Tipos (eventos.lista en config.yml):
 * <ul>
 *   <li>venta: la tienda paga más por los minerales.</li>
 *   <li>caza: los monstruos dan más dinero.</li>
 *   <li>misiones: las misiones avanzan más rápido.</li>
 *   <li>experiencia: se gana más experiencia.</li>
 * </ul>
 * Los admins pueden lanzar uno con /ns evento &lt;id&gt; o pararlo con /ns evento parar.
 */
final class Events implements Listener {

    private static final MiniMessage MM = MiniMessage.miniMessage();

    record Event(String id, String name, String description, String type, double multiplier) {}

    private final NetworkSurvival plugin;
    private final Map<String, Event> events = new LinkedHashMap<>();
    private final Random random = new Random();
    private Event current;
    private long endsAt;
    private long nextAt;
    private BossBar bar;
    private BukkitTask ticker;

    Events(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    void load() {
        events.clear();
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("eventos.lista");
        if (s != null) {
            for (String id : s.getKeys(false)) {
                ConfigurationSection e = s.getConfigurationSection(id);
                if (e == null) {
                    continue;
                }
                String type = e.getString("tipo", "");
                if (!List.of("venta", "caza", "misiones", "experiencia").contains(type)) {
                    plugin.getLogger().warning("eventos.lista." + id + ": tipo no válido (venta, caza, misiones, experiencia)");
                    continue;
                }
                events.put(id, new Event(id, e.getString("nombre", id), e.getString("descripcion", ""), type,
                        Math.max(1, e.getDouble("multiplicador", 2))));
            }
        }
    }

    void start() {
        load();
        stop();
        nextAt = System.currentTimeMillis() + minutes("eventos.cada-minutos", 60) * 60_000L;
        ticker = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
    }

    void stop() {
        if (ticker != null) {
            ticker.cancel();
            ticker = null;
        }
        end(false);
    }

    private int minutes(String path, int def) {
        return Math.max(1, plugin.getConfig().getInt(path, def));
    }

    List<String> ids() {
        return new ArrayList<>(events.keySet());
    }

    Event current() {
        return current;
    }

    /** Multiplicador activo para un tipo (1 si no hay evento de ese tipo). */
    double multiplier(String type) {
        return current != null && current.type().equals(type) ? current.multiplier() : 1;
    }

    private void tick() {
        long now = System.currentTimeMillis();
        if (current != null) {
            long left = endsAt - now;
            if (left <= 0) {
                end(true);
                nextAt = now + minutes("eventos.cada-minutos", 60) * 60_000L;
                return;
            }
            long total = minutes("eventos.duracion-minutos", 10) * 60_000L;
            bar.progress((float) Math.max(0, Math.min(1, left / (double) total)));
            bar.name(MM.deserialize("<gold><bold>" + current.name() + "</bold></gold> <gray>· " + current.description()
                    + " <gray>· <yellow>" + (left / 60_000) + ":" + String.format("%02d", (left / 1000) % 60)));
            return;
        }
        if (!plugin.getConfig().getBoolean("eventos.activado", true) || events.isEmpty()) {
            return;
        }
        int min = plugin.getConfig().getInt("eventos.minimo-jugadores", 2);
        if (now >= nextAt) {
            if (Bukkit.getOnlinePlayers().size() >= min) {
                List<Event> list = new ArrayList<>(events.values());
                begin(list.get(random.nextInt(list.size())));
            } else {
                nextAt = now + 5 * 60_000L;   // pocos jugadores: se vuelve a mirar en 5 minutos
            }
        }
    }

    /** Empieza un evento (también lo usa /ns evento). */
    boolean begin(String id) {
        Event e = events.get(id);
        if (e == null) {
            return false;
        }
        begin(e);
        return true;
    }

    private void begin(Event e) {
        end(false);
        current = e;
        endsAt = System.currentTimeMillis() + minutes("eventos.duracion-minutos", 10) * 60_000L;
        bar = BossBar.bossBar(Component.empty(), 1f, BossBar.Color.YELLOW, BossBar.Overlay.PROGRESS);
        Title title = Title.title(MM.deserialize("<gold><bold>" + e.name()), MM.deserialize("<gray>" + e.description()),
                Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(3), Duration.ofMillis(600)));
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showBossBar(bar);
            p.showTitle(title);
            p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1f);
        }
        Bukkit.getOnlinePlayers().forEach(p -> plugin.send(p, "event-start", "event", e.name(), "description", e.description(),
                "minutes", String.valueOf(minutes("eventos.duracion-minutos", 10))));
        tick();
    }

    /** Termina el evento actual (con aviso si announce). */
    void end(boolean announce) {
        if (current == null) {
            return;
        }
        Event e = current;
        current = null;
        if (bar != null) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                p.hideBossBar(bar);
            }
            bar = null;
        }
        if (announce) {
            Bukkit.getOnlinePlayers().forEach(p -> plugin.send(p, "event-end", "event", e.name()));
        }
    }

    /** Minutos que faltan para el próximo evento (o -1 si hay uno ahora). */
    long minutesToNext() {
        return current != null ? -1 : Math.max(0, (nextAt - System.currentTimeMillis()) / 60_000);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        if (bar != null) {
            e.getPlayer().showBossBar(bar);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onExp(PlayerExpChangeEvent e) {
        double m = multiplier("experiencia");
        if (m > 1 && e.getAmount() > 0) {
            e.setAmount((int) Math.round(e.getAmount() * m));
        }
    }
}
