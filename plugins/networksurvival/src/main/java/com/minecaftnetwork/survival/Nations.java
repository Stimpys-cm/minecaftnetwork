package com.minecaftnetwork.survival;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

/**
 * T5.4: naciones de las ciudades nuevas (Piedra de Fundación). {@code /nacion} con quien es de una ciudad nueva; el resto
 * sigue con las naciones viejas de {@link Cities}. El Alcalde de una ciudad de nivel 4 funda con dinero de la tesorería y
 * estrellas suyas; invita ciudades de nivel 2+; la nación funciona (tributo y Maravillas) desde 2 ciudades. Tributo
 * semanal: % del mantenimiento de cada ciudad miembro (la capital no paga), la mitad se destruye y la otra va a la
 * tesorería de la nación (lo cobra {@link CityUpkeep} en la misma transacción). Maravillas: donación colectiva por
 * requisito; al terminar dan su efecto (Árbol del Mundo: Velocidad I en las ciudades de la nación y {@code /nacion ir};
 * Faro Abisal: respiración acuática en sus ciudades; Forja Ancestral: −25 % en /reparar). Config {@code naciones.nuevas}.
 */
final class Nations {

    private final NetworkSurvival plugin;
    private NationStore.Snapshot state = new NationStore.Snapshot(Map.of(), Map.of(), Map.of(), Map.of());
    private final Map<Integer, Integer> invites = new HashMap<>();   // ciudad → nación que la invitó
    private BukkitTask task;

    Nations(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    private ConfigurationSection cfg() {
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("naciones.nuevas");
        return c == null ? plugin.getConfig().createSection("naciones.nuevas") : c;
    }

    private AsyncDb db() {
        return plugin.dataLayer() == null ? null : plugin.dataLayer().db();
    }

    private CityLands lands() {
        return plugin.cityLands();
    }

    void start() {
        stop();
        reload();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::effects, 20L * 30, 20L * 30);
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    void reload() {
        AsyncDb db = db();
        if (db == null) {
            return;
        }
        db.onMain(db.query(NationStore::load), s -> state = s, "naciones");
    }

    /** ¿La maneja este sistema? (el jugador es de una ciudad nueva) */
    boolean handles(Player p) {
        return db() != null && lands() != null && lands().cityOf(p.getUniqueId()) != null;
    }

    NationStore.Nation nationOf(int city) {
        Integer n = state.cityNation().get(city);
        return n == null ? null : state.nations().get(n);
    }

    NationStore.Nation nation(int id) {
        return state.nations().get(id);
    }

    NationStore.Nation nationByName(String name) {
        for (NationStore.Nation n : state.nations().values()) {
            if (n.name().equalsIgnoreCase(name)) {
                return n;
            }
        }
        return null;
    }

    private NationStore.Nation nationOf(Player p) {
        CityLands.CityInfo c = lands().cityOf(p.getUniqueId());
        return c == null ? null : nationOf(c.id());
    }

    private int citiesIn(int nation) {
        int n = 0;
        for (int v : state.cityNation().values()) {
            if (v == nation) {
                n++;
            }
        }
        return n;
    }

    boolean hasWonder(int nation, String wonder) {
        return state.completed().getOrDefault(nation, List.of()).contains(wonder);
    }

    /** T5.4: descuento de la Forja Ancestral en /reparar (1 = sin descuento). */
    double repairFactor(Player p) {
        NationStore.Nation n = nationOf(p);
        return n != null && hasWonder(n.id(), "FORJA_ANCESTRAL") ? 1.0 - cfg().getDouble("forja-descuento", 0.25) : 1.0;
    }

    private boolean mayor(Player p, CityLands.CityInfo c) {
        return c != null && p.getUniqueId().equals(c.mayor());
    }

    private CityLands.CityInfo cityByName(String name) {
        for (CityLands.CityInfo c : lands().all()) {
            if (!c.dissolved() && c.name().equalsIgnoreCase(name)) {
                return c;
            }
        }
        return null;
    }

    private String money(long cents) {
        return plugin.shop().money(EconomyService.dollars(cents));
    }

    // ---------------------------------------------------------------- /nacion

    void command(Player p, String[] args) {
        CityLands.CityInfo city = lands().cityOf(p.getUniqueId());
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "fundar" -> found(p, city, args.length > 1 ? args[1] : "");
            case "invitar" -> invite(p, city, args.length > 1 ? args[1] : "");
            case "unirse", "aceptar" -> join(p, city);
            case "salir" -> leave(p, city, city);
            case "expulsar" -> {
                NationStore.Nation n = nationOf(city.id());
                CityLands.CityInfo other = args.length > 1 ? cityByName(args[1]) : null;
                if (n == null || n.capital() != city.id() || !mayor(p, city)) {
                    plugin.send(p, "nation2-not-capital");
                } else if (other == null || nationOf(other.id()) == null || nationOf(other.id()).id() != n.id()) {
                    plugin.send(p, "nation-city-unavailable", "city", args.length > 1 ? args[1] : "?");
                } else {
                    leave(p, city, other);
                }
            }
            case "tributo" -> rate(p, city, args.length > 1 ? args[1] : "");
            case "maravilla", "maravillas" -> wonders(p, city);
            case "guerra", "asedio" -> {
                if (plugin.sieges() == null) {
                    plugin.send(p, "siege-off");
                } else {
                    plugin.sieges().command(p, city, args);   // T5.5
                }
            }
            case "ir" -> travel(p, city);
            default -> menu(p, city);
        }
    }

    private void found(Player p, CityLands.CityInfo city, String name) {
        if (!mayor(p, city)) {
            plugin.send(p, "city-no-rights");
            return;
        }
        if (!name.matches("[A-Za-zÁÉÍÓÚÑáéíóúñ0-9_]{3,24}")) {
            plugin.send(p, "usage", "usage", "/nacion fundar <Nombre> (3 a 24 letras)");
            return;
        }
        long cost = EconomyService.cents(cfg().getDouble("costo-fundacion", 250000));
        int stars = cfg().getInt("estrellas", 15);
        EssenceWallet w = plugin.essences();
        int have = w == null || !w.loaded(p) ? 0 : w.get(p, "estrella");
        String why = NationRules.cannotFound(city.level(), cfg().getInt("capital-nivel", 4), city.treasury(), cost, have, stars, nationOf(city.id()) != null);
        if (why != null) {
            plugin.send(p, "nation2-cannot-" + why, "level", String.valueOf(cfg().getInt("capital-nivel", 4)), "money", money(cost),
                    "stars", String.valueOf(stars));
            return;
        }
        if (stars > 0 && !w.take(p, "estrella", stars, "NACION_FUNDAR")) {
            plugin.send(p, "nation2-cannot-estrellas", "stars", String.valueOf(stars));
            return;
        }
        AsyncDb db = db();
        UUID me = p.getUniqueId();
        double rate = cfg().getDouble("tributo-por-defecto", 0.10);
        long now = System.currentTimeMillis();
        db.onMain(db.transaction(c -> NationStore.found(c, name, city.id(), me, cost, rate, now)), id -> {
            if (id == null || id <= 0) {
                if (stars > 0) {
                    w.add(p, "estrella", stars, "NACION_FUNDAR_DEVOLUCION");
                }
                plugin.send(p, id != null && id == NationStore.NAME_TAKEN ? "nation2-name-taken"
                        : id != null && id == NationStore.NO_MONEY ? "nation2-cannot-tesoreria" : "nation-already", "money", money(cost));
                return;
            }
            Bukkit.broadcast(plugin.text("nation-founded", "nation", name, "city", city.name()));
            plugin.send(p, "nation2-founded-help", "min", String.valueOf(cfg().getInt("ciudades-minimas", 2)));
            lands().reload();
            reload();
        }, "fundar nación");
    }

    private void invite(Player p, CityLands.CityInfo city, String target) {
        NationStore.Nation n = nationOf(city.id());
        if (n == null || n.capital() != city.id() || !mayor(p, city)) {
            plugin.send(p, "nation2-not-capital");
            return;
        }
        CityLands.CityInfo other = cityByName(target);
        if (other == null || !NationRules.canJoin(other.level(), cfg().getInt("nivel-minimo-miembro", 2), nationOf(other.id()) != null)) {
            plugin.send(p, "nation2-cannot-invite", "city", target, "level", String.valueOf(cfg().getInt("nivel-minimo-miembro", 2)));
            return;
        }
        invites.put(other.id(), n.id());
        plugin.send(p, "nation-invited", "city", other.name());
        Player om = Bukkit.getPlayer(other.mayor());
        if (om != null) {
            plugin.send(om, "nation2-invite", "nation", n.name());
        }
    }

    private void join(Player p, CityLands.CityInfo city) {
        Integer nation = invites.get(city.id());
        if (!mayor(p, city) || nation == null || !state.nations().containsKey(nation)) {
            plugin.send(p, "nation2-no-invite");
            return;
        }
        AsyncDb db = db();
        UUID me = p.getUniqueId();
        long now = System.currentTimeMillis();
        db.onMain(db.transaction(c -> NationStore.join(c, nation, city.id(), me, now)), ok -> {
            invites.remove(city.id());
            if (Boolean.TRUE.equals(ok)) {
                Bukkit.broadcast(plugin.text("nation2-joined", "city", city.name(), "nation", state.nations().get(nation).name()));
                reload();
            } else {
                plugin.send(p, "nation-already");
            }
        }, "unirse a nación");
    }

    private void leave(Player p, CityLands.CityInfo actor, CityLands.CityInfo city) {
        if (!mayor(p, actor) || nationOf(city.id()) == null) {
            plugin.send(p, "city-no-rights");
            return;
        }
        AsyncDb db = db();
        UUID me = p.getUniqueId();
        long now = System.currentTimeMillis();
        String nation = nationOf(city.id()).name();
        db.onMain(db.transaction(c -> NationStore.leave(c, city.id(), me, now)), ok -> {
            if (Boolean.TRUE.equals(ok)) {
                Bukkit.broadcast(plugin.text("nation2-left", "city", city.name(), "nation", nation));
                reload();
            } else {
                plugin.send(p, "nation2-capital-stays");
            }
        }, "salir de nación");
    }

    private void rate(Player p, CityLands.CityInfo city, String value) {
        NationStore.Nation n = nationOf(city.id());
        if (n == null || n.capital() != city.id() || !mayor(p, city)) {
            plugin.send(p, "nation2-not-capital");
            return;
        }
        List<Double> range = cfg().getDoubleList("tributo-rango");
        double min = range.size() == 2 ? range.get(0) : 0.05;
        double max = range.size() == 2 ? range.get(1) : 0.20;
        double r;
        try {
            r = NationRules.clampRate(Double.parseDouble(value.replace("%", "")) / 100.0, min, max);
        } catch (NumberFormatException e) {
            plugin.send(p, "usage", "usage", "/nacion tributo <" + Math.round(min * 100) + "-" + Math.round(max * 100) + ">");
            return;
        }
        AsyncDb db = db();
        double set = r;
        db.onMain(db.transaction(c -> {
            NationStore.setRate(c, n.id(), set);
            return true;
        }), ok -> {
            plugin.send(p, "nation2-rate", "rate", String.valueOf(Math.round(set * 100)));
            reload();
        }, "tributo de nación");
    }

    private void travel(Player p, CityLands.CityInfo city) {
        NationStore.Nation n = nationOf(city.id());
        if (n == null || !hasWonder(n.id(), "ARBOL_DEL_MUNDO")) {
            plugin.send(p, "nation2-no-warp");
            return;
        }
        CityLands.CityInfo cap = lands().city(n.capital());
        World w = cap == null ? null : Bukkit.getWorld(cap.world());
        if (w == null) {
            plugin.send(p, "nation2-no-warp");
            return;
        }
        if (plugin.combat() != null && plugin.combat().tagged(p.getUniqueId())) {
            plugin.send(p, "combat-blocked", "segundos", String.valueOf(plugin.combat().secondsLeft(p.getUniqueId())));
            return;
        }
        p.teleportAsync(new Location(w, cap.coreX() + 0.5, cap.coreY() + 1, cap.coreZ() + 2.5));
    }

    private void menu(Player p, CityLands.CityInfo city) {
        NationStore.Nation n = nationOf(city.id());
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return n == null ? "<dark_green>Naciones" : "<dark_green>Nación " + n.name();
            }

            @Override
            List<String> text(Player viewer) {
                List<String> out = new ArrayList<>();
                if (n == null) {
                    out.add("Tu ciudad no es de ninguna nación.");
                    out.add("Fundar: el Alcalde de una ciudad de nivel " + cfg().getInt("capital-nivel", 4) + " con "
                            + money(EconomyService.cents(cfg().getDouble("costo-fundacion", 250000))) + " de la tesorería y "
                            + cfg().getInt("estrellas", 15) + " estrellas: /nacion fundar <Nombre>.");
                    out.add("Si te invitan: /nacion unirse.");
                } else {
                    CityLands.CityInfo cap = lands().city(n.capital());
                    int count = citiesIn(n.id());
                    out.add("Capital: " + (cap == null ? "?" : cap.name()) + " · " + count + " ciudades · tesorería " + money(n.treasury()));
                    out.add("Tributo: " + Math.round(n.rate() * 100) + "% del mantenimiento de cada ciudad (la mitad se destruye).");
                    if (!NationRules.active(count, cfg().getInt("ciudades-minimas", 2))) {
                        out.add("Falta al menos otra ciudad para que la nación funcione (/nacion invitar <ciudad>).");
                    }
                }
                return out;
            }

            @Override
            List<Button> buttons(Player viewer) {
                List<Button> out = new ArrayList<>();
                if (n != null) {
                    out.add(new Button("<gold>Maravillas", Material.BEACON, List.of("<gray>Megaproyectos de toda la nación"), v -> wonders(v, city)));
                    if (hasWonder(n.id(), "ARBOL_DEL_MUNDO")) {
                        out.add(new Button("<green>Ir a la capital", Material.OAK_SAPLING, List.of("<gray>Árbol del Mundo"), v -> travel(v, city)));
                    }
                    List<String> members = new ArrayList<>();
                    state.cityNation().forEach((cid, nid) -> {
                        if (nid == n.id()) {
                            CityLands.CityInfo ci = lands().city(cid);
                            members.add("<gray>• <white>" + (ci == null ? "#" + cid : ci.name()) + (cid == n.capital() ? " <gold>(capital)" : ""));
                        }
                    });
                    out.add(new Button("<white>Ciudades", Material.LODESTONE, members, v -> { }));
                }
                return out;
            }
        });
    }

    // ---------------------------------------------------------------- Maravillas

    /** Requisitos de una Maravilla: clave (OAK_LOG, ESENCIA_BOSQUE, ESTRELLAS, DINERO) → cantidad (DINERO en centavos). */
    private Map<String, Long> required(String wonder) {
        Map<String, Long> out = new LinkedHashMap<>();
        ConfigurationSection r = cfg().getConfigurationSection("maravillas." + wonder + ".requisitos");
        if (r != null) {
            for (String k : r.getKeys(false)) {
                String key = k.toUpperCase(Locale.ROOT);
                out.put(key, key.equals("DINERO") ? EconomyService.cents(r.getDouble(k)) : r.getLong(k));
            }
        }
        return out;
    }

    private List<String> wonderIds() {
        ConfigurationSection s = cfg().getConfigurationSection("maravillas");
        return s == null ? List.of() : List.copyOf(s.getKeys(false));
    }

    private void wonders(Player p, CityLands.CityInfo city) {
        NationStore.Nation n = nationOf(city.id());
        if (n == null) {
            plugin.send(p, "nation2-none");
            return;
        }
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<gold>Maravillas de " + n.name();
            }

            @Override
            List<String> text(Player viewer) {
                return List.of("Megaproyectos de toda la nación: cualquier ciudadano dona. Lo donado se destruye.");
            }

            @Override
            List<Button> buttons(Player viewer) {
                List<Button> out = new ArrayList<>();
                for (String id : wonderIds()) {
                    boolean done = hasWonder(n.id(), id);
                    out.add(new Button((done ? "<green>✔ " : "<white>") + cfg().getString("maravillas." + id + ".nombre", id),
                            done ? Material.BEACON : Material.SCAFFOLDING,
                            List.of("<gray>" + cfg().getString("maravillas." + id + ".efecto", "")), v -> wonder(v, city, id)));
                }
                return out;
            }
        });
    }

    private void wonder(Player p, CityLands.CityInfo city, String id) {
        NationStore.Nation n = nationOf(city.id());
        if (n == null) {
            return;
        }
        Map<String, Long> req = required(id);
        Map<String, Long> have = state.wonders().getOrDefault(n.id(), Map.of()).getOrDefault(id, Map.of());
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<gold>" + cfg().getString("maravillas." + id + ".nombre", id);
            }

            @Override
            List<String> text(Player viewer) {
                List<String> out = new ArrayList<>();
                out.add(cfg().getString("maravillas." + id + ".efecto", ""));
                if (!NationRules.active(citiesIn(n.id()), cfg().getInt("ciudades-minimas", 2))) {
                    out.add("La nación necesita al menos " + cfg().getInt("ciudades-minimas", 2) + " ciudades para donar.");
                }
                out.add("Toca un requisito para donar lo que tengas (solo lo que falta).");
                return out;
            }

            @Override
            List<Button> buttons(Player viewer) {
                List<Button> out = new ArrayList<>();
                for (Map.Entry<String, Long> e : req.entrySet()) {
                    if (out.size() >= 7) {
                        break;
                    }
                    String k = e.getKey();
                    long h = have.getOrDefault(k, 0L);
                    String amount = k.equals("DINERO") ? money(h) + " / " + money(e.getValue()) : h + " / " + e.getValue();
                    Material icon = k.equals("DINERO") ? Material.GOLD_INGOT : k.equals("ESTRELLAS") ? Material.NETHER_STAR
                            : k.startsWith("ESENCIA_") ? Material.AMETHYST_SHARD : Material.matchMaterial(k) == null ? Material.BARRIER : Material.matchMaterial(k);
                    out.add(new Button("<white>" + k.toLowerCase(Locale.ROOT).replace('_', ' '), icon,
                            List.of("<gray>" + amount, h >= e.getValue() ? "<green>Completo" : "<yellow>Toca para donar"),
                            v -> donate(v, city, id, k, e.getValue())));
                }
                return out;
            }
        });
    }

    private void donate(Player p, CityLands.CityInfo city, String wonder, String key, long required) {
        NationStore.Nation n = nationOf(city.id());
        if (n == null || hasWonder(n.id(), wonder) || !NationRules.active(citiesIn(n.id()), cfg().getInt("ciudades-minimas", 2))) {
            plugin.send(p, "nation2-cannot-donate");
            return;
        }
        long have = state.wonders().getOrDefault(n.id(), Map.of()).getOrDefault(wonder, Map.of()).getOrDefault(key, 0L);
        long missing = Math.max(0, required - have);
        long offered = 0;
        String essence = key.equals("ESTRELLAS") ? "estrella" : key.startsWith("ESENCIA_") ? key.substring(8).toLowerCase(Locale.ROOT) : null;
        Material mat = Material.matchMaterial(key);
        if (missing <= 0) {
            plugin.send(p, "project-complete-req");
            return;
        }
        if (key.equals("DINERO")) {
            long cents = Math.min(EconomyService.cents(cfg().getDouble("donacion-dinero", 10000)), missing);
            offered = plugin.shop().withdraw(p, EconomyService.dollars(cents), "maravilla", wonder) ? cents : 0;
        } else if (essence != null) {
            EssenceWallet w = plugin.essences();
            int own = w == null || !w.loaded(p) ? 0 : w.get(p, essence);
            offered = Math.min(own, missing);
            if (offered > 0 && !w.take(p, essence, (int) offered, "MARAVILLA")) {
                offered = 0;
            }
        } else if (mat != null && mat.isItem()) {
            ItemStack[] inv = p.getInventory().getStorageContents();
            ItemStack plain = new ItemStack(mat);
            for (ItemStack it : inv) {
                if (it != null && it.isSimilar(plain)) {
                    offered += it.getAmount();
                }
            }
            offered = Math.min(offered, missing);
            long left = offered;
            for (int i = 0; i < inv.length && left > 0; i++) {
                if (inv[i] != null && inv[i].isSimilar(plain)) {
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
        }
        if (offered <= 0) {
            plugin.send(p, "project-nothing", "item", key.toLowerCase(Locale.ROOT).replace('_', ' '));
            return;
        }
        AsyncDb db = db();
        long give = offered;
        Map<String, Long> req = required(wonder);
        long now = System.currentTimeMillis();
        int nation = n.id();
        db.onMain(db.transaction(c -> {
            long acc = NationStore.donate(c, nation, wonder, key, required, give);
            boolean done = NationStore.completeIfDone(c, nation, wonder, req, now);
            return new long[]{acc, done ? 1 : 0};
        }), out -> {
            long acc = out == null ? 0 : out[0];
            long back = give - acc;
            if (back > 0) {
                if (key.equals("DINERO")) {
                    plugin.shop().payOffline(p, EconomyService.dollars(back), "maravilla-devolucion", wonder);
                } else if (essence != null) {
                    plugin.essences().add(p, essence, (int) back, "MARAVILLA_DEVOLUCION");
                } else {
                    for (long left = back; left > 0; ) {
                        int k = (int) Math.min(left, mat.getMaxStackSize());
                        left -= k;
                        for (ItemStack rest : p.getInventory().addItem(new ItemStack(mat, k)).values()) {
                            plugin.mailbox().send(p.getUniqueId(), rest, "Maravilla");
                        }
                    }
                }
                plugin.send(p, "project-returned");
            }
            if (acc > 0) {
                plugin.send(p, "project-thanks", "what", key.equals("DINERO") ? money(acc) : acc + " " + key.toLowerCase(Locale.ROOT).replace('_', ' '),
                        "project", cfg().getString("maravillas." + wonder + ".nombre", wonder));
            }
            if (out != null && out[1] == 1) {
                Bukkit.broadcast(plugin.text("nation2-wonder", "nation", n.name(), "wonder", cfg().getString("maravillas." + wonder + ".nombre", wonder),
                        "effect", cfg().getString("maravillas." + wonder + ".efecto", "")));
            }
            reload();
        }, "donar a Maravilla");
    }

    // ---------------------------------------------------------------- efectos

    private void effects() {
        if (lands() == null) {
            return;
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            NationStore.Nation mine = nationOf(p);
            if (mine == null) {
                continue;
            }
            CityLands.CityInfo here = lands().cityAt(p.getLocation());
            NationStore.Nation there = here == null ? null : nationOf(here.id());
            if (there == null || there.id() != mine.id()) {
                continue;
            }
            if (hasWonder(mine.id(), "ARBOL_DEL_MUNDO") && (plugin.koth() == null || !plugin.koth().inZone(p))) {
                p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 20 * 40, 0, true, false, true));
            }
            if (hasWonder(mine.id(), "FARO_ABISAL")) {
                p.addPotionEffect(new PotionEffect(PotionEffectType.WATER_BREATHING, 20 * 40, 0, true, false, true));
            }
        }
    }
}
