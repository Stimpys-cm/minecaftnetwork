package com.minecaftnetwork.survival;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

/**
 * T5.1: Proyectos de la Aldea. Cada temporada hay hasta 3 proyectos ({@code aldea-proyectos.activos}); cada uno pide
 * materiales vanilla, esencias y dinero. {@code /proyectos} (cofre en Java, formulario en Bedrock) dona desde el
 * inventario, el monedero de esencias o el dinero; lo donado se destruye (sumidero) y queda registrado en MariaDB (V10).
 * El avance se ve en un cartel flotante con los 10 mayores donantes. Al abrir cada fase, si hay
 * {@code esquemas/proyectos/<id>-<fase>.schem}, FAWE/WorldEdit y una {@code construccion} configurada, se pega ahí.
 * Al terminar, se desbloquea su {@code funcion} (la usan los eventos de T5.3).
 */
final class VillageProjects implements TabExecutor {

    private static final int TOP = 10;

    record Requirement(String key, String label, Material icon, long needed) {}

    private final NetworkSurvival plugin;
    private final NamespacedKey displayKey;
    private final Map<String, ProjectStore.Snapshot> state = new HashMap<>();
    private final Map<String, TextDisplay> displays = new HashMap<>();
    private final Set<UUID> busy = new HashSet<>();
    private BukkitTask task;

    VillageProjects(NetworkSurvival plugin) {
        this.plugin = plugin;
        this.displayKey = new NamespacedKey(plugin, "proyecto");
    }

    private ConfigurationSection cfg() {
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("aldea-proyectos");
        return c == null ? plugin.getConfig().createSection("aldea-proyectos") : c;
    }

    private ConfigurationSection project(String id) {
        return cfg().getConfigurationSection("lista." + id);
    }

    private AsyncDb db() {
        return plugin.dataLayer() == null ? null : plugin.dataLayer().db();
    }

    List<String> active() {
        List<String> out = new ArrayList<>();
        for (String id : cfg().getStringList("activos")) {
            if (project(id) != null && out.size() < 7) {
                out.add(id);
            }
        }
        return out;
    }

    private String name(String id) {
        ConfigurationSection c = project(id);
        return c == null ? id : c.getString("nombre", id);
    }

    private int phases(String id) {
        ConfigurationSection c = project(id);
        return c == null ? 1 : Math.max(1, c.getInt("fases", 3));
    }

    /** Requisitos en orden: materiales, esencias y dinero (centavos). */
    List<Requirement> requirements(String id) {
        List<Requirement> out = new ArrayList<>();
        ConfigurationSection c = project(id);
        if (c == null) {
            return out;
        }
        ConfigurationSection mats = c.getConfigurationSection("materiales");
        if (mats != null) {
            for (String k : mats.getKeys(false)) {
                Material m = Material.matchMaterial(k);
                if (m != null && m.isItem() && mats.getLong(k) > 0) {
                    out.add(new Requirement("item:" + m.name(), pretty(m), m, mats.getLong(k)));
                }
            }
        }
        ConfigurationSection ess = c.getConfigurationSection("esencias");
        if (ess != null) {
            for (String k : ess.getKeys(false)) {
                String type = k.toLowerCase(Locale.ROOT);
                if (EssenceWallet.TYPES.contains(type) && ess.getLong(k) > 0) {
                    out.add(new Requirement("esencia:" + type, "Esencia " + Botanic.MM.stripTags(plugin.items().essenceName(type)),
                            Material.AMETHYST_SHARD, ess.getLong(k)));
                }
            }
        }
        double money = c.getDouble("dinero", 0);
        if (money > 0) {
            out.add(new Requirement("dinero", "Dinero", Material.GOLD_INGOT, EconomyService.cents(money)));
        }
        return out;
    }

    private static String pretty(Material m) {
        String s = m.name().toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private Map<String, Long> needed(String id) {
        Map<String, Long> out = new LinkedHashMap<>();
        for (Requirement r : requirements(id)) {
            out.put(r.key(), r.needed());
        }
        return out;
    }

    private ProjectStore.Snapshot snap(String id) {
        return state.getOrDefault(id, new ProjectStore.Snapshot(0, Map.of(), List.of()));
    }

    double progress(String id) {
        return ProjectRules.progress(needed(id), snap(id).have());
    }

    /** ¿Está terminado algún proyecto con esta función? (torneo-pesca, lluvia-estrellas, duelos-clasificatorios) */
    boolean unlocked(String function) {
        ConfigurationSection list = cfg().getConfigurationSection("lista");
        if (list == null) {
            return false;
        }
        for (String id : list.getKeys(false)) {
            if (function.equalsIgnoreCase(list.getString(id + ".funcion", "")) && snap(id).phase() >= phases(id)) {
                return true;
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- inicio

    void start() {
        stop();
        if (!cfg().getBoolean("activado", true)) {
            return;
        }
        reloadState();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::refreshDisplays, 20L * 10, 20L * 60);
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        displays.values().forEach(d -> {
            if (d.isValid()) {
                d.remove();
            }
        });
        displays.clear();
    }

    private void reloadState() {
        AsyncDb db = db();
        if (db == null) {
            return;
        }
        ConfigurationSection list = cfg().getConfigurationSection("lista");
        List<String> ids = list == null ? List.of() : List.copyOf(list.getKeys(false));
        db.onMain(db.query(c -> {
            Map<String, ProjectStore.Snapshot> out = new HashMap<>();
            for (String id : ids) {
                out.put(id, ProjectStore.load(c, id, TOP));
            }
            return out;
        }), m -> {
            state.clear();
            state.putAll(m);
            refreshDisplays();
        }, "proyectos de la Aldea");
    }

    // ---------------------------------------------------------------- cartel flotante

    private Location placard(String id, int index) {
        ConfigurationSection c = project(id);
        ConfigurationSection p = c == null ? null : c.getConfigurationSection("placa");
        if (p != null && !p.getString("mundo", "").isEmpty()) {
            World w = Bukkit.getWorld(p.getString("mundo"));
            return w == null ? null : new Location(w, p.getDouble("x"), p.getDouble("y"), p.getDouble("z"));
        }
        if (!cfg().getBoolean("cartel-junto-al-spawn", true)) {
            return null;
        }
        Location s = plugin.spawn();
        return s == null ? null : s.clone().add(index * 4 - 4, 3, 5);
    }

    private String text(String id) {
        ProjectStore.Snapshot s = snap(id);
        int phases = phases(id);
        double prog = progress(id);
        StringBuilder sb = new StringBuilder();
        sb.append(name(id)).append("\n<gray>").append(project(id).getString("descripcion", "")).append("\n");
        int filled = (int) Math.round(prog * 20);
        sb.append("<green>").append("|".repeat(filled)).append("<dark_gray>").append("|".repeat(20 - filled))
                .append(" <white>").append(Math.round(prog * 100)).append("%");
        sb.append("\n<gray>Fase ").append(Math.min(s.phase(), phases)).append("/").append(phases);
        if (s.phase() >= phases) {
            sb.append(" <gold>¡Construido!");
        }
        if (!s.top().isEmpty()) {
            sb.append("\n<gold>Mayores donantes:");
            int i = 1;
            for (UUID u : s.top()) {
                OfflinePlayer op = Bukkit.getOfflinePlayer(u);
                sb.append("\n<gray>").append(i++).append(". <white>").append(op.getName() == null ? "?" : op.getName());
            }
        }
        sb.append("\n<dark_gray>/proyectos");
        return sb.toString();
    }

    private void refreshDisplays() {
        List<String> ids = active();
        for (String id : new ArrayList<>(displays.keySet())) {
            if (!ids.contains(id)) {
                TextDisplay d = displays.remove(id);
                if (d.isValid()) {
                    d.remove();
                }
            }
        }
        for (int i = 0; i < ids.size(); i++) {
            String id = ids.get(i);
            Location at = placard(id, i);
            if (at == null || at.getWorld() == null || !at.getWorld().isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4)) {
                continue;
            }
            TextDisplay d = displays.get(id);
            if (d == null || !d.isValid()) {
                d = at.getWorld().spawn(at, TextDisplay.class, td -> {
                    td.setPersistent(false);
                    td.setBillboard(Display.Billboard.CENTER);
                    td.getPersistentDataContainer().set(displayKey, PersistentDataType.STRING, id);
                });
                displays.put(id, d);
            }
            d.text(Botanic.MM.deserialize(text(id)));
        }
    }

    // ---------------------------------------------------------------- menús

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            plugin.send(sender, "only-players");
            return true;
        }
        if (!cfg().getBoolean("activado", true) || db() == null || active().isEmpty()) {
            plugin.send(p, "project-off");
            return true;
        }
        if (args.length > 0 && active().contains(args[0].toLowerCase(Locale.ROOT))) {
            open(p, args[0].toLowerCase(Locale.ROOT));
        } else {
            list(p);
        }
        return true;
    }

    private void list(Player p) {
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<dark_green>Proyectos de la Aldea";
            }

            @Override
            List<String> text(Player viewer) {
                return List.of("Entre todos construimos la Aldea. Lo que donas se usa en la obra (no se devuelve).",
                        "Toca un proyecto para ver lo que falta y donar.");
            }

            @Override
            List<Button> buttons(Player viewer) {
                List<Button> out = new ArrayList<>();
                for (String id : active()) {
                    ConfigurationSection c = project(id);
                    int phases = phases(id);
                    int phase = snap(id).phase();
                    out.add(new Button(name(id), phase >= phases ? Material.BEACON : Material.SCAFFOLDING,
                            List.of("<gray>" + c.getString("descripcion", ""), "<white>" + Math.round(progress(id) * 100) + "% <gray>· fase "
                                    + Math.min(phase, phases) + "/" + phases), v -> open(v, id)));
                }
                return out;
            }
        });
    }

    private void open(Player p, String id) {
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return name(id);
            }

            @Override
            List<String> text(Player viewer) {
                List<String> out = new ArrayList<>();
                out.add(project(id).getString("descripcion", ""));
                out.add("Avance: " + Math.round(progress(id) * 100) + "% · fase " + Math.min(snap(id).phase(), phases(id)) + "/" + phases(id));
                out.add("Toca un requisito para donar lo que tengas (solo lo que falta).");
                return out;
            }

            @Override
            List<Button> buttons(Player viewer) {
                List<Button> out = new ArrayList<>();
                List<Requirement> reqs = requirements(id);
                for (Requirement r : reqs.subList(0, Math.min(6, reqs.size()))) {
                    long have = snap(id).have().getOrDefault(r.key(), 0L);
                    boolean money = r.key().equals("dinero");
                    String amount = money ? plugin.shop().money(EconomyService.dollars(have)) + " / " + plugin.shop().money(EconomyService.dollars(r.needed()))
                            : have + " / " + r.needed();
                    String hint = have >= r.needed() ? "<green>Completo" : money
                            ? "<yellow>Toca para donar " + plugin.shop().money(cfg().getDouble("donacion-dinero", 1000))
                            : "<yellow>Toca para donar todo lo que tengas";
                    out.add(new Button("<white>" + r.label(), r.icon(), List.of("<gray>" + amount, hint), v -> donate(v, id, r)));
                }
                out.add(new Button("<gold>Mayores donantes", Material.OAK_SIGN, List.of("<gray>Los 10 que más aportaron"), v -> donors(v, id)));
                return out;
            }
        });
    }

    private void donors(Player p, String id) {
        List<UUID> top = snap(id).top();
        plugin.send(p, "project-donors", "project", Botanic.MM.stripTags(name(id)));
        if (top.isEmpty()) {
            plugin.send(p, "project-donors-empty");
        }
        int i = 1;
        for (UUID u : top) {
            OfflinePlayer op = Bukkit.getOfflinePlayer(u);
            plugin.send(p, "project-donor-line", "pos", String.valueOf(i++), "player", op.getName() == null ? "?" : op.getName());
        }
    }

    // ---------------------------------------------------------------- donar

    private static boolean plain(ItemStack it, Material m) {
        return it != null && it.getType() == m && it.isSimilar(new ItemStack(m));
    }

    private void donate(Player p, String id, Requirement r) {
        AsyncDb db = db();
        if (db == null || !busy.add(p.getUniqueId())) {
            return;
        }
        long have = snap(id).have().getOrDefault(r.key(), 0L);
        long missing = Math.max(0, r.needed() - have);
        if (missing <= 0) {
            busy.remove(p.getUniqueId());
            plugin.send(p, "project-complete-req");
            return;
        }
        long offered;
        if (r.key().startsWith("item:")) {
            Material m = r.icon();
            ItemStack[] inv = p.getInventory().getStorageContents();
            long count = 0;
            for (ItemStack it : inv) {
                if (plain(it, m)) {
                    count += it.getAmount();
                }
            }
            offered = Math.min(count, missing);
            long left = offered;
            for (int i = 0; i < inv.length && left > 0; i++) {
                if (plain(inv[i], m)) {
                    int take = (int) Math.min(left, inv[i].getAmount());
                    left -= take;
                    if (take == inv[i].getAmount()) {
                        inv[i] = null;
                    } else {
                        inv[i].setAmount(inv[i].getAmount() - take);
                    }
                }
            }
            p.getInventory().setStorageContents(inv);
        } else if (r.key().startsWith("esencia:")) {
            String type = r.key().substring("esencia:".length());
            EssenceWallet w = plugin.essences();
            int own = w == null || !w.loaded(p) ? 0 : w.get(p, type);
            offered = Math.min(own, missing);
            if (offered > 0 && !w.take(p, type, (int) offered, "PROYECTO_ALDEA")) {
                offered = 0;
            }
        } else {
            long cents = Math.min(EconomyService.cents(cfg().getDouble("donacion-dinero", 1000)), missing);
            offered = plugin.shop().withdraw(p, EconomyService.dollars(cents), "proyecto-aldea", id) ? cents : 0;
        }
        if (offered <= 0) {
            busy.remove(p.getUniqueId());
            plugin.send(p, r.key().equals("dinero") ? "project-no-money" : "project-nothing", "item", r.label(),
                    "money", plugin.shop().money(cfg().getDouble("donacion-dinero", 1000)));
            return;
        }
        UUID uid = p.getUniqueId();
        long give = offered;
        int reqs = requirements(id).size();
        long now = System.currentTimeMillis();
        db.transaction(c -> ProjectStore.donate(c, id, uid, r.key(), give, r.needed(), reqs, now)).whenComplete((accepted, err) ->
                Bukkit.getScheduler().runTask(plugin, () -> {
                    busy.remove(uid);
                    long ok = err == null && accepted != null ? accepted : 0;
                    if (err != null) {
                        plugin.getLogger().warning("Proyectos: no se guardó la donación de " + p.getName() + ": " + AsyncDb.unwrap(err).getMessage());
                    }
                    if (give - ok > 0) {
                        giveBack(p, r, give - ok);
                    }
                    if (ok > 0) {
                        String what = r.key().equals("dinero") ? plugin.shop().money(EconomyService.dollars(ok)) : ok + " " + r.label();
                        plugin.send(p, "project-thanks", "what", what, "project", Botanic.MM.stripTags(name(id)));
                        if (plugin.progress() != null) {
                            plugin.progress().seasonPoints(p, 1);
                        }
                        afterDonation(id);
                    }
                }));
    }

    /** Devuelve lo que no entró (otro donó a la vez o falló la base de datos). */
    private void giveBack(Player p, Requirement r, long amount) {
        UUID id = p.getUniqueId();
        if (r.key().startsWith("item:")) {
            long left = amount;
            while (left > 0) {
                int n = (int) Math.min(left, r.icon().getMaxStackSize());
                left -= n;
                ItemStack it = new ItemStack(r.icon(), n);
                if (p.isOnline()) {
                    for (ItemStack rest : p.getInventory().addItem(it).values()) {
                        plugin.mailbox().send(id, rest, "Proyecto de la Aldea");
                    }
                } else {
                    plugin.mailbox().send(id, it, "Proyecto de la Aldea");
                }
            }
        } else if (r.key().startsWith("esencia:")) {
            plugin.essences().add(p, r.key().substring("esencia:".length()), (int) amount, "PROYECTO_ALDEA_DEVOLUCION");
        } else {
            plugin.shop().payOffline(p, EconomyService.dollars(amount), "proyecto-aldea-devolucion", "");
        }
        plugin.send(p, "project-returned");
    }

    /** Relee el proyecto y, si se abrió una fase nueva, la anuncia y la construye (una sola vez). */
    private void afterDonation(String id) {
        AsyncDb db = db();
        int phases = phases(id);
        Map<String, Long> need = needed(id);
        long now = System.currentTimeMillis();
        db.onMain(db.transaction(c -> {
            ProjectStore.Snapshot s = ProjectStore.load(c, id, TOP);
            int phase = ProjectRules.phase(ProjectRules.progress(need, s.have()), phases);
            boolean advanced = phase > s.phase() && ProjectStore.advance(c, id, phase, phase >= phases, now);
            return new Object[]{advanced ? new ProjectStore.Snapshot(phase, s.have(), s.top()) : s, advanced ? s.phase() : -1};
        }), out -> {
            ProjectStore.Snapshot s = (ProjectStore.Snapshot) out[0];
            int from = (int) out[1];
            state.put(id, s);
            refreshDisplays();
            if (from >= 0) {
                for (int ph = from + 1; ph <= s.phase(); ph++) {
                    build(id, ph);
                }
                if (s.phase() >= phases) {
                    Bukkit.broadcast(plugin.text("project-done", "project", Botanic.MM.stripTags(name(id)),
                            "function", project(id).getString("funcion-nombre", "")));
                } else {
                    Bukkit.broadcast(plugin.text("project-phase", "project", Botanic.MM.stripTags(name(id)),
                            "phase", String.valueOf(s.phase()), "phases", String.valueOf(phases)));
                }
            }
        }, "fase del proyecto " + id);
    }

    /** Pega el esquema de una fase si está configurado (lugar + archivo + FAWE/WorldEdit). */
    private void build(String id, int phase) {
        ConfigurationSection c = project(id) == null ? null : project(id).getConfigurationSection("construccion");
        if (c == null || c.getString("mundo", "").isEmpty() || Schematics.engine() == null) {
            return;
        }
        World w = Bukkit.getWorld(c.getString("mundo"));
        if (w == null) {
            return;
        }
        Location at = new Location(w, c.getInt("x"), c.getInt("y"), c.getInt("z"));
        File file = new File(new File(new File(plugin.getDataFolder(), "esquemas"), "proyectos"), id + "-" + phase + ".schem");
        CompletableFuture.supplyAsync(file::isFile).thenAccept(exists -> {
            if (!exists) {
                return;
            }
            Bukkit.getScheduler().runTask(plugin, () -> {
                try {
                    Schematics.paste(file, at);
                    plugin.getLogger().info("Proyecto " + id + ": fase " + phase + " construida en " + at.getBlockX() + " " + at.getBlockY() + " " + at.getBlockZ() + ".");
                } catch (Exception e) {
                    plugin.getLogger().warning("Proyecto " + id + ": no se pudo pegar " + file.getName() + ": " + e.getMessage());
                }
            });
        });
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            String pre = args[0].toLowerCase(Locale.ROOT);
            return active().stream().filter(s -> s.startsWith(pre)).toList();
        }
        return List.of();
    }
}
