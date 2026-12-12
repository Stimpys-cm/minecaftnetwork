package com.minecaftnetwork.survival;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

/**
 * T5.6: Pase de temporada (60 niveles, 1,000 XP cada uno) sobre la temporada de {@code temporada.nombre}. La XP llega de
 * {@code temporada.pase.fuentes-xp} (misiones, mazmorras, Pesadilla, jefe del mundo, KOTH, votos, Grietas, Encargos,
 * mentoría, /gracias); se junta en memoria y se guarda cada minuto. {@code /pase} (menú dual) muestra el nivel y reclama
 * la pista gratis (polvo, llaves comunes y títulos; una sola vez cada nivel). La pista premium es solo de cosméticos y
 * llega con la tienda (T6.1/T6.2). Al cerrar la temporada: podio (título a los 3 primeros del Pase) y el prestigio de
 * temporada de las ciudades vuelve a 0; el Pase y los rankings empiezan de cero con la temporada nueva; mundo,
 * ciudades, dinero y herramientas no se tocan.
 */
final class BattlePass implements TabExecutor {

    private final NetworkSurvival plugin;
    private final Map<UUID, Long> pending = new HashMap<>();
    private volatile int seasonId;
    private BukkitTask task;

    BattlePass(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    private ConfigurationSection cfg() {
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("temporada.pase");
        return c == null ? plugin.getConfig().createSection("temporada.pase") : c;
    }

    private AsyncDb db() {
        return plugin.dataLayer() == null ? null : plugin.dataLayer().db();
    }

    private String seasonName() {
        return plugin.getConfig().getString("temporada.nombre", "");
    }

    boolean enabled() {
        return cfg().getBoolean("activado", true) && db() != null && !seasonName().isEmpty()
                && plugin.getConfig().getBoolean("temporada.activado", true);
    }

    private int perLevel() {
        return Math.max(1, cfg().getInt("xp-por-nivel", 1000));
    }

    private int levels() {
        return Math.max(1, cfg().getInt("niveles", 60));
    }

    private LocalDate date(String path, String def) {
        try {
            return LocalDate.parse(plugin.getConfig().getString(path, def));
        } catch (RuntimeException e) {
            return LocalDate.parse(def);
        }
    }

    void start() {
        stop();
        seasonId = 0;
        if (!enabled()) {
            return;
        }
        AsyncDb db = db();
        String name = seasonName().length() > 32 ? seasonName().substring(0, 32) : seasonName();
        LocalDate start = date("temporada.inicio", "2000-01-01");
        LocalDate end = date("temporada.fin", "2000-01-01");
        db.onMain(db.transaction(c -> PassStore.season(c, name, start, end)), id -> seasonId = id == null ? 0 : id, "temporada del Pase");
        task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            flush();
            close();
        }, 20L * 60, 20L * 60);
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
            flush();
        }
    }

    /** Suma la XP de una fuente (clave de temporada.pase.fuentes-xp). */
    void xp(Player p, String source) {
        if (p != null && plugin.welcomeBack() != null) {
            plugin.welcomeBack().count(p, source);   // misiones de regreso: cuentan con las mismas fuentes
        }
        if (!enabled() || p == null) {
            return;
        }
        int amount = cfg().getInt("fuentes-xp." + source, 0);
        // Pase sin presión: XP multiplicada en los últimos días de la temporada
        double mult = WelcomeRules.passMultiplier(LocalDate.now(), date("temporada.fin", "2000-01-01"),
                cfg().getInt("xp-final-ultimos-dias", 7), cfg().getDouble("xp-final-multiplicador", 2.0));
        amount = (int) Math.round(amount * mult);
        if (amount > 0) {
            pending.merge(p.getUniqueId(), (long) amount, Long::sum);
        }
    }

    private void flush() {
        AsyncDb db = db();
        int season = seasonId;
        if (db == null || season <= 0 || pending.isEmpty()) {
            return;
        }
        Map<UUID, Long> batch = new HashMap<>(pending);
        pending.clear();
        int per = perLevel();
        int max = levels();
        db.transaction(c -> {
            PassStore.addXp(c, season, batch, per, max);
            return true;
        }).exceptionally(e -> {
            plugin.getLogger().warning("Pase: no se guardó la XP: " + AsyncDb.unwrap(e).getMessage());
            return false;
        });
    }

    /** Al pasar la fecha fin, una sola vez: podio del Pase y prestigio de temporada de las ciudades a 0. */
    private void close() {
        AsyncDb db = db();
        int season = seasonId;
        if (db == null || season <= 0 || LocalDate.now().isBefore(date("temporada.fin", "2000-01-01"))) {
            return;
        }
        long now = System.currentTimeMillis();
        db.onMain(db.transaction(c -> {
            if (!Jobs.claim(c, "temporada-cierre", season)) {
                return null;
            }
            List<UUID> top = PassStore.top(c, season, 3);
            for (int i = 0; i < top.size(); i++) {
                NightmareStore.giveTitle(c, top.get(i), "podio:" + season + "-" + (i + 1), now);
            }
            PassStore.resetCityPrestige(c);
            return top;
        }), top -> {
            if (top == null) {
                return;
            }
            for (int i = 0; i < top.size(); i++) {
                OfflinePlayer op = Bukkit.getOfflinePlayer(top.get(i));
                Bukkit.broadcast(plugin.text("pass-podium", "pos", String.valueOf(i + 1), "player", op.getName() == null ? "?" : op.getName(),
                        "season", seasonName()));
            }
            plugin.getLogger().info("Temporada " + seasonName() + " cerrada: podio del Pase y prestigio de temporada de ciudades a 0.");
        }, "cierre de temporada");
    }

    // ---------------------------------------------------------------- /pase

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            plugin.send(sender, "only-players");
            return true;
        }
        if (!enabled() || seasonId <= 0) {
            plugin.send(p, "pass-off");
            return true;
        }
        flush();
        AsyncDb db = db();
        int season = seasonId;
        UUID id = p.getUniqueId();
        long extra = pending.getOrDefault(id, 0L);
        db.onMain(db.query(c -> PassStore.get(c, season, id)), r -> menu(p, r[0] + extra, r[1] == 1), "Pase de " + p.getName());
        return true;
    }

    private void menu(Player p, long xp, boolean premium) {
        int tier = PassRules.tier(xp, perLevel(), levels());
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<gold>Pase · " + seasonName();
            }

            @Override
            List<String> text(Player viewer) {
                List<String> out = new ArrayList<>();
                out.add("Nivel " + tier + " de " + levels() + " · " + xp + " XP"
                        + (tier < levels() ? " · faltan " + PassRules.toNext(xp, perLevel(), levels()) + " para el siguiente" : ""));
                out.add("Pista gratis: polvo estelar, llaves comunes cada 5 niveles y un título cada 10.");
                out.add(premium ? "Tienes la pista premium (solo cosméticos)." : "Pista premium: solo cosméticos (llega con la tienda).");
                return out;
            }

            @Override
            List<Button> buttons(Player viewer) {
                List<Button> out = new ArrayList<>();
                out.add(new Button("<green>Reclamar premios", Material.CHEST, List.of("<gray>Todos los niveles alcanzados que falten"), v -> claim(v)));
                out.add(new Button("<white>Cómo ganar XP", Material.EXPERIENCE_BOTTLE, sources(), v -> { }));
                return out;
            }
        });
    }

    private List<String> sources() {
        List<String> out = new ArrayList<>();
        ConfigurationSection s = cfg().getConfigurationSection("fuentes-xp");
        if (s != null) {
            for (String k : s.getKeys(false)) {
                out.add("<gray>" + k.replace('-', ' ') + ": <white>" + s.getInt(k) + " XP");
            }
        }
        return out;
    }

    private void claim(Player p) {
        AsyncDb db = db();
        int season = seasonId;
        if (db == null || season <= 0) {
            return;
        }
        flush();
        UUID id = p.getUniqueId();
        int per = perLevel();
        int max = levels();
        db.onMain(db.transaction(c -> PassStore.claim(c, season, id, per, max)), levels -> {
            if (levels == null || levels.isEmpty()) {
                plugin.send(p, "pass-nothing");
                return;
            }
            int dust = 0;
            int keys = 0;
            for (int l : levels) {
                switch (PassRules.freeKind(l)) {
                    case "titulo" -> plugin.titles().award(p, "pase:" + season + "-" + l, "Pase nivel " + l);
                    case "llave" -> keys++;
                    default -> dust += Math.max(0, cfg().getInt("gratis.polvo", 1));
                }
            }
            if (dust > 0) {
                plugin.items().giveEssence(p, "polvo", dust, "PASE");
            }
            if (keys > 0) {
                plugin.crates().giveKeys(p.getUniqueId(), cfg().getString("gratis.llave", "comun"), keys);
            }
            plugin.send(p, "pass-claimed", "levels", String.valueOf(levels.size()), "dust", String.valueOf(dust), "keys", String.valueOf(keys));
        }, "reclamar Pase");
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return List.of();
    }
}
