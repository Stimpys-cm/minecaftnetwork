package com.minecaftnetwork.survival;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Ageable;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitTask;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.ToIntFunction;

/**
 * Lo que hace divertido el día a día del Survival:
 * <ul>
 *   <li>Recompensa diaria con racha (/diario): cada día seguido da más; el día 7 es el grande.</li>
 *   <li>Misiones diarias (/misiones): 3 al día, distintas para cada jugador, que pagan dinero al completarse
 *       (picar, cazar, cosechar, pescar, talar, vender). Extra por hacer las 3.</li>
 *   <li>Rankings (/top): misiones, racha, minerales y monstruos, y un cartel en la plaza que va rotando.</li>
 * </ul>
 * Java: menú de cofre. Bedrock: formularios (FunForms, solo con Floodgate).
 */
final class Fun implements Listener {

    private static final MiniMessage MM = Botanic.MM;
    static final String RANKING_TAG = "mcn_ranking";

    enum Kind { MINE, KILL, HARVEST, FISH, SELL }

    record Mission(String id, String name, Kind kind, Set<String> targets, int amount, double reward, Material icon) {
        boolean matches(String key) {
            return targets.contains("*") || targets.contains(key);
        }
    }

    record Top(String id, String title, ToIntFunction<PlayerStore.Data> value) {}

    private final NetworkSurvival plugin;
    private final PlayerStore store;
    private final Map<String, Mission> pool = new LinkedHashMap<>();
    /** Misiones propias de cada vocación (misiones.vocacion.<vocación>): una al día, aparte de las normales. */
    private final Map<String, List<Mission>> vocationPool = new HashMap<>();
    private final List<Top> tops = List.of(
            new Top("misiones", "Misiones completadas", d -> d.missionsDone),
            new Top("racha", "Mejor racha diaria", d -> d.bestStreak),
            new Top("minerales", "Minerales picados", d -> d.ores),
            new Top("monstruos", "Monstruos cazados", d -> d.kills));
    /** Bloques puestos por jugadores (para que poner y picar el mismo mineral no cuente). */
    /** Cultivos maduros que un jugador empezó a romper en este tick (antes de que la granja los replante). */
    private final Map<UUID, String> ripe = new HashMap<>();
    private BukkitTask saver;
    private BukkitTask board;
    private int boardIndex;

    Fun(NetworkSurvival plugin) {
        this.plugin = plugin;
        this.store = new PlayerStore(plugin);
    }

    // ------------------------------------------------------------------ carga

    void load() {
        pool.clear();
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("misiones.lista");
        if (s != null) {
            for (String id : s.getKeys(false)) {
                Mission m = parse(id, s.getConfigurationSection(id), "misiones.lista." + id);
                if (m != null) {
                    pool.put(id, m);
                }
            }
        }
        vocationPool.clear();
        ConfigurationSection v = plugin.getConfig().getConfigurationSection("misiones.vocacion");
        if (v != null) {
            for (String voc : v.getKeys(false)) {
                ConfigurationSection list = v.getConfigurationSection(voc);
                if (list == null) {
                    continue;
                }
                List<Mission> ms = new ArrayList<>();
                for (String id : list.getKeys(false)) {
                    Mission m = parse(voc + ":" + id, list.getConfigurationSection(id), "misiones.vocacion." + voc + "." + id);
                    if (m != null) {
                        ms.add(m);
                    }
                }
                vocationPool.put(voc.toLowerCase(Locale.ROOT), ms);
            }
        }
        if (pool.isEmpty()) {
            plugin.getLogger().warning("No hay misiones en misiones.lista: /misiones no tendrá nada.");
        }
    }

    private Mission parse(String id, ConfigurationSection m, String path) {
        if (m == null) {
            return null;
        }
        Kind kind = switch (m.getString("tipo", "").toLowerCase(Locale.ROOT)) {
            case "minar", "picar", "talar", "excavar" -> Kind.MINE;
            case "matar", "cazar" -> Kind.KILL;
            case "cosechar" -> Kind.HARVEST;
            case "pescar" -> Kind.FISH;
            case "vender" -> Kind.SELL;
            default -> null;
        };
        if (kind == null) {
            plugin.getLogger().warning(path + ": tipo no válido (minar, matar, cosechar, pescar, vender)");
            return null;
        }
        Set<String> targets = new LinkedHashSet<>();
        for (String t : m.getStringList("objetivo")) {
            targets.addAll(expand(t.toLowerCase(Locale.ROOT).trim()));
        }
        if (targets.isEmpty()) {
            targets.add("*");
        }
        Material icon = Material.matchMaterial(m.getString("icono", "paper"));
        return new Mission(id, m.getString("nombre", id), kind, targets, Math.max(1, m.getInt("cantidad", 1)),
                Math.max(0, m.getDouble("recompensa", 0)), icon == null ? Material.PAPER : icon);
    }

    /** "#logs" = todos los troncos (etiqueta de Minecraft); "zombie", "iron_ore", "*"... tal cual. */
    private Set<String> expand(String t) {
        Set<String> out = new LinkedHashSet<>();
        if (t.startsWith("#")) {
            Tag<Material> tag = Bukkit.getTag(Tag.REGISTRY_BLOCKS, NamespacedKey.minecraft(t.substring(1)), Material.class);
            if (tag == null) {
                plugin.getLogger().warning("Etiqueta de bloques desconocida en misiones: " + t);
            } else {
                tag.getValues().forEach(m -> out.add(m.getKey().getKey()));
            }
        } else {
            out.add(t.replace("minecraft:", ""));
        }
        return out;
    }

    void start() {
        store.load();
        load();
        stop();
        saver = Bukkit.getScheduler().runTaskTimer(plugin, store::saveAsync, 6000L, 6000L);
        board = Bukkit.getScheduler().runTaskTimer(plugin, this::updateBoard, 100L, 1200L);
    }

    void stop() {
        if (saver != null) {
            saver.cancel();
        }
        if (board != null) {
            board.cancel();
        }
    }

    void shutdown() {
        stop();
        store.saveNow();
    }

    // ------------------------------------------------------------------ días

    private ZoneId zone() {
        String z = plugin.getConfig().getString("diario.zona-horaria", "");
        try {
            return z == null || z.isBlank() ? ZoneId.systemDefault() : ZoneId.of(z);
        } catch (Exception e) {
            return ZoneId.systemDefault();
        }
    }

    long today() {
        return LocalDate.now(zone()).toEpochDay();
    }

    // ------------------------------------------------------------------ recompensa diaria

    boolean canClaimDaily(Player p) {
        return store.get(p.getUniqueId()).dailyDay != today();
    }

    /** Día de la racha que tocaría hoy (1..7, y después se queda en 7). */
    int nextStreak(PlayerStore.Data d) {
        long t = today();
        if (d.dailyDay == t) {
            return d.streak;
        }
        return d.dailyDay == t - 1 ? d.streak + 1 : 1;
    }

    private ConfigurationSection rewardFor(int day) {
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("diario.recompensas");
        if (s == null) {
            return null;
        }
        int max = 0;
        for (String k : s.getKeys(false)) {
            try {
                max = Math.max(max, Integer.parseInt(k));
            } catch (NumberFormatException ignored) {
                // claves que no son números se ignoran
            }
        }
        return max == 0 ? null : s.getConfigurationSection(String.valueOf(Math.min(day, max)));
    }

    String rewardText(int day) {
        ConfigurationSection r = rewardFor(day);
        if (r == null) {
            return "-";
        }
        List<String> parts = new ArrayList<>();
        if (r.getDouble("dinero") > 0) {
            parts.add(plugin.shop().money(r.getDouble("dinero")));
        }
        for (String it : r.getStringList("objetos")) {
            String[] a = it.trim().split("\\s+");
            Material m = Material.matchMaterial(a[0]);
            if (m != null) {
                parts.add((a.length > 1 ? a[1] : "1") + " " + niceName(m));
            }
        }
        ConfigurationSection keys = r.getConfigurationSection("llaves");
        if (keys != null) {
            for (String crate : keys.getKeys(false)) {
                Crates.Crate c = plugin.crates().get(crate);
                parts.add(keys.getInt(crate) + " llave(s) " + (c == null ? crate : MM.stripTags(c.name())));
            }
        }
        return String.join(" + ", parts);
    }

    /**
     * T1.5: misión semanal. Cada día con todas las misiones diarias cuenta; al llegar a misiones.semanal.dias
     * en la misma semana (lunes a domingo) se paga misiones.semanal.recompensa una vez. Se guarda en el jugador.
     */
    private void weekly(Player p) {
        if (!plugin.getConfig().getBoolean("misiones.semanal.activa", true)) {
            return;
        }
        var pdc = p.getPersistentDataContainer();
        org.bukkit.NamespacedKey weekKey = new org.bukkit.NamespacedKey(plugin, "semana");
        org.bukkit.NamespacedKey daysKey = new org.bukkit.NamespacedKey(plugin, "semana-dias");
        org.bukkit.NamespacedKey paidKey = new org.bukkit.NamespacedKey(plugin, "semana-pagada");
        long week = java.time.LocalDate.now().with(java.time.DayOfWeek.MONDAY).toEpochDay();
        Long saved = pdc.get(weekKey, org.bukkit.persistence.PersistentDataType.LONG);
        int days = saved != null && saved == week ? pdc.getOrDefault(daysKey, org.bukkit.persistence.PersistentDataType.INTEGER, 0) : 0;
        boolean paid = saved != null && saved == week && pdc.getOrDefault(paidKey, org.bukkit.persistence.PersistentDataType.BYTE, (byte) 0) == 1;
        days++;
        pdc.set(weekKey, org.bukkit.persistence.PersistentDataType.LONG, week);
        pdc.set(daysKey, org.bukkit.persistence.PersistentDataType.INTEGER, days);
        int need = plugin.getConfig().getInt("misiones.semanal.dias", 5);
        double reward = plugin.getConfig().getDouble("misiones.semanal.recompensa", 2500);
        if (paid || days < need) {
            plugin.send(p, "weekly-progress", "dias", String.valueOf(Math.min(days, need)), "total", String.valueOf(need),
                    "reward", plugin.shop().money(reward));
            return;
        }
        if (!plugin.antiAlt().faucet(p, true)) {
            return;
        }
        pdc.set(paidKey, org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1);
        double got = plugin.shop().pay(p, reward, "mision-semanal", "semana " + week);
        plugin.send(p, "weekly-done", "reward", plugin.shop().money(got));
    }

    void claimDaily(Player p) {
        PlayerStore.Data d = store.get(p.getUniqueId());
        if (d.dailyDay == today()) {
            plugin.send(p, "daily-already", "streak", String.valueOf(d.streak));
            return;
        }
        if (!plugin.antiAlt().faucet(p, false)) {
            return;   // T1.3: solo 2 cuentas por conexión cobran el diario
        }
        int day = nextStreak(d);
        ConfigurationSection r = rewardFor(day);
        if (r == null) {
            plugin.send(p, "daily-none");
            return;
        }
        d.dailyDay = today();
        d.streak = day;
        d.bestStreak = Math.max(d.bestStreak, day);
        d.name = p.getName();
        store.saveSoon();   // ya cobró: si el servidor se cae, no puede volver a cobrar
        plugin.progress().seasonPoints(p, 5);
        double money = r.getDouble("dinero");
        if (money > 0) {
            plugin.shop().pay(p, money, "diario", "día " + day);
        }
        for (String it : r.getStringList("objetos")) {
            String[] a = it.trim().split("\\s+");
            Material m = Material.matchMaterial(a[0]);
            if (m == null || !m.isItem()) {
                plugin.getLogger().warning("diario.recompensas: objeto no válido " + it);
                continue;
            }
            int n = a.length > 1 ? parseInt(a[1], 1) : 1;
            give(p, new ItemStack(m, Math.max(1, n)));
        }
        ConfigurationSection keys = r.getConfigurationSection("llaves");
        if (keys != null) {
            for (String crate : keys.getKeys(false)) {
                plugin.crates().giveKeys(p.getUniqueId(), crate, keys.getInt(crate));
            }
        }
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.2f);
        plugin.send(p, "daily-claimed", "day", String.valueOf(day), "reward", rewardText(day));
    }

    private static int parseInt(String s, int def) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static void give(Player p, ItemStack it) {
        for (ItemStack left : p.getInventory().addItem(it).values()) {
            p.getWorld().dropItemNaturally(p.getLocation(), left);
        }
    }

    // ------------------------------------------------------------------ misiones

    /** Misiones de hoy del jugador (se eligen al azar la primera vez del día, siempre las mismas ese día). */
    List<Mission> missions(Player p) {
        PlayerStore.Data d = store.get(p.getUniqueId());
        long t = today();
        if (d.missionDay != t || d.missions.stream().anyMatch(id -> !pool.containsKey(id))) {
            List<String> ids = new ArrayList<>(pool.keySet());
            java.util.Collections.shuffle(ids, new Random(p.getUniqueId().getMostSignificantBits() ^ (t * 0x9E3779B97F4A7C15L)));
            int n = Math.min(ids.size(), Math.max(1, plugin.getConfig().getInt("misiones.por-dia", 3)));
            d.missionDay = t;
            d.missions = new ArrayList<>(ids.subList(0, n));
            d.progress = new ArrayList<>(java.util.Collections.nCopies(n, 0));
            d.done = new ArrayList<>(java.util.Collections.nCopies(n, false));
            d.bonusPaid = false;
            d.name = p.getName();
            store.changed();
        }
        List<Mission> out = new ArrayList<>();
        for (String id : d.missions) {
            out.add(pool.get(id));
        }
        return out;
    }

    PlayerStore store() {
        return store;
    }

    PlayerStore.Data data(Player p) {
        return store.get(p.getUniqueId());
    }

    PlayerStore.Data data(UUID id) {
        return store.get(id);
    }

    /** Cambiaron llaves u otra cosa con valor: se guarda en seguida. */
    void changed() {
        store.saveSoon();
    }

    // ------------------------------------------------------------------ misión de vocación

    private NamespacedKey vocationKey() {
        return new NamespacedKey(plugin, "vocation-mission");
    }

    /** La misión de vocación de hoy (null si no tiene vocación o no hay misiones para ella). */
    Mission vocationMission(Player p) {
        if (!plugin.getConfig().getBoolean("misiones.vocacion-activado", true)) {
            return null;
        }
        String voc = plugin.progress() == null ? "" : plugin.progress().vocation(p);
        List<Mission> list = voc == null ? null : vocationPool.get(voc.toLowerCase(Locale.ROOT));
        if (list == null || list.isEmpty()) {
            return null;
        }
        return list.get(VocationRules.dailyPick(p.getUniqueId().getMostSignificantBits(), today(), list.size()));
    }

    /** {progreso, hecha (1/0)} de la misión de vocación de hoy. */
    int[] vocationState(Player p, Mission m) {
        int[] st = VocationRules.state(p.getPersistentDataContainer().get(vocationKey(), org.bukkit.persistence.PersistentDataType.STRING), today(), m.id());
        return st == null ? new int[] {0, 0} : st;
    }

    private void vocationProgress(Player p, Kind kind, String key, int amount) {
        Mission m = vocationMission(p);
        if (m == null || m.kind() != kind || !m.matches(key)) {
            return;
        }
        int[] st = vocationState(p, m);
        if (st[1] == 1) {
            return;
        }
        int now = Math.min(m.amount(), st[0] + amount);
        boolean done = now >= m.amount();
        p.getPersistentDataContainer().set(vocationKey(), org.bukkit.persistence.PersistentDataType.STRING, VocationRules.state(today(), m.id(), now, done));
        if (!done) {
            if (now * 4 / m.amount() != st[0] * 4 / m.amount()) {
                p.sendActionBar(MM.deserialize("<gold>" + m.name() + ": <yellow>" + now + "/" + m.amount()));
            }
            return;
        }
        plugin.progress().seasonPoints(p, 10);
        if (plugin.pass() != null) {
            plugin.pass().xp(p, "mision-vocacion");
        }
        double paid = m.reward();
        if (plugin.antiAlt().faucet(p, true)) {
            paid = plugin.shop().pay(p, m.reward(), "mision-vocacion", Botanic.MM.stripTags(m.name()));
        }
        int dust = plugin.getConfig().getInt("misiones.vocacion-polvo", 2);
        if (dust > 0 && plugin.items() != null) {
            plugin.items().giveEssence(p, "polvo", dust);
        }
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.7f, 1.3f);
        plugin.send(p, "vocation-mission-done", "mission", m.name(), "reward", plugin.shop().money(paid), "dust", String.valueOf(dust));
    }

    /** Suma progreso a las misiones de ese tipo que coincidan. */
    void progress(Player p, Kind kind, String key, int amount) {
        if (amount <= 0) {
            return;
        }
        if (kind != Kind.SELL) {
            amount = (int) Math.round(amount * plugin.events().multiplier("misiones"));
        }
        vocationProgress(p, kind, key, amount);
        if (pool.isEmpty()) {
            return;
        }
        List<Mission> ms = missions(p);
        PlayerStore.Data d = store.get(p.getUniqueId());
        for (int i = 0; i < ms.size(); i++) {
            Mission m = ms.get(i);
            if (m.kind() != kind || d.done.get(i) || !m.matches(key)) {
                continue;
            }
            int now = Math.min(m.amount(), d.progress.get(i) + amount);
            d.progress.set(i, now);
            store.changed();
            if (now >= m.amount()) {
                store.saveSoon();
                plugin.progress().seasonPoints(p, 10);
                if (plugin.pass() != null) {
                    plugin.pass().xp(p, "mision-diaria");   // T5.6
                }
                d.done.set(i, true);
                d.missionsDone++;
                plugin.antiAlt().missionDone(p);   // T1.5: cuenta para el interés del banco
                double paid = m.reward();
                if (plugin.antiAlt().faucet(p, true)) {   // T1.3: tiempo activo y límite por conexión
                    paid = plugin.shop().pay(p, m.reward(), "mision", Botanic.MM.stripTags(m.name()));
                }
                p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.7f, 1.1f);
                plugin.send(p, "mission-done", "mission", m.name(), "reward", plugin.shop().money(paid));
                if (!d.bonusPaid && d.done.stream().allMatch(b -> b)) {
                    d.bonusPaid = true;
                    double bonus = plugin.getConfig().getDouble("misiones.bonus-todas", 0);
                    if (bonus > 0) {
                        bonus = plugin.shop().pay(p, bonus, "mision-bonus", "todas las misiones");
                        plugin.progress().seasonPoints(p, 20);
                    }
                    if (plugin.pass() != null) {
                        plugin.pass().xp(p, "todas-las-misiones");   // T5.6
                    }
                    plugin.send(p, "mission-all-done", "reward", plugin.shop().money(bonus));
                    String crate = plugin.getConfig().getString("misiones.llave-bonus", "");
                    if (crate != null && !crate.isBlank()) {
                        plugin.crates().giveKeys(p.getUniqueId(), crate, 1);
                    }
                    weekly(p);
                }
            } else if (now * 4 / m.amount() != (now - amount) * 4 / m.amount()) {
                // aviso en la barra cada 25 %
                p.sendActionBar(MM.deserialize("<gray>" + m.name() + ": <yellow>" + now + "/" + m.amount()));
            }
        }
    }

    // ------------------------------------------------------------------ eventos que cuentan

    private static String key(Block b) {
        return b.getWorld().getName() + ":" + b.getX() + ":" + b.getY() + ":" + b.getZ();
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onBreakEarly(BlockBreakEvent e) {
        Block b = e.getBlock();
        if (b.getBlockData() instanceof Ageable a && a.getAge() >= a.getMaximumAge() && isCrop(b.getType())) {
            ripe.put(e.getPlayer().getUniqueId(), key(b) + "|" + b.getType().getKey().getKey());
        }
    }

    private static boolean isCrop(Material m) {
        return m == Material.WHEAT || m == Material.CARROTS || m == Material.POTATOES || m == Material.BEETROOTS
                || m == Material.NETHER_WART || m == Material.COCOA;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onBreak(BlockBreakEvent e) {
        Player p = e.getPlayer();
        Block b = e.getBlock();
        String k = key(b);
        // T2.1: marca persistente en el chunk; se borra al romper (también las cosechas plantadas)
        boolean wasPlaced = !e.isCancelled() && plugin.placedBlocks().consume(b);
        String crop = ripe.remove(p.getUniqueId());
        if (crop != null && crop.startsWith(k + "|")) {
            // la granja del pueblo cancela la rotura y replanta: también cuenta como cosecha
            Village.Placed v = plugin.placedVillage();
            boolean farm = v != null && v.contains(b.getLocation()) && v.inFarm(b.getX(), b.getZ());
            if (!e.isCancelled() || farm) {
                progress(p, Kind.HARVEST, crop.substring(crop.indexOf('|') + 1), 1);
                plugin.progress().harvest(p, b, farm);
            }
            return;
        }
        if (e.isCancelled()) {
            return;
        }
        if (wasPlaced) {
            return;   // lo puso un jugador
        }
        String id = b.getType().getKey().getKey();
        if (id.endsWith("_ore") || b.getType() == Material.ANCIENT_DEBRIS) {
            store.get(p.getUniqueId()).ores++;
            store.changed();
        }
        progress(p, Kind.MINE, id, 1);
        plugin.progress().naturalBreak(p, b);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onKill(EntityDeathEvent e) {
        Player p = e.getEntity().getKiller();
        if (p == null || e.getEntity().fromMobSpawner()) {
            return;
        }
        if (e.getEntity() instanceof Enemy) {
            store.get(p.getUniqueId()).kills++;
            store.changed();
        }
        plugin.progress().kill(p, e.getEntity());
        EntityType t = e.getEntityType();
        String id = t.getKey().getKey();
        // "monstruo" = cualquier enemigo
        if (e.getEntity() instanceof Enemy) {
            progress(p, Kind.KILL, "monstruo", 1);
        }
        progress(p, Kind.KILL, id, 1);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR)
    public void onFish(PlayerFishEvent e) {
        if (e.getState() == PlayerFishEvent.State.CAUGHT_FISH && e.getCaught() instanceof org.bukkit.entity.Item item) {
            progress(e.getPlayer(), Kind.FISH, item.getItemStack().getType().getKey().getKey(), 1);
            plugin.progress().fish(e.getPlayer(), item);
        }
    }

    /** Lo llama la tienda al vender: cuenta el dinero ganado (redondeado). */
    void sold(Player p, double money) {
        progress(p, Kind.SELL, "*", (int) Math.round(money));
        if (plugin.tutorial() != null && money > 0) {
            plugin.tutorial().event(p, "accion:vender");
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        store.get(p.getUniqueId()).name = p.getName();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline() && canClaimDaily(p)) {
                plugin.joinDigest().add(p, plugin.text("daily-reminder", "day", String.valueOf(nextStreak(store.get(p.getUniqueId())))));
            }
        }, 60L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        ripe.remove(e.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ rankings

    Top top(String id) {
        for (Top t : tops) {
            if (t.id().equalsIgnoreCase(id)) {
                return t;
            }
        }
        return null;
    }

    List<Top> tops() {
        return tops;
    }

    /** Los 10 primeros: nombre y valor. */
    List<Map.Entry<String, Integer>> ranking(Top t, int n) {
        List<Map.Entry<String, Integer>> out = new ArrayList<>();
        for (Map.Entry<UUID, PlayerStore.Data> e : store.all()) {
            int v = t.value().applyAsInt(e.getValue());
            if (v > 0) {
                String name = e.getValue().name.isEmpty() ? e.getKey().toString().substring(0, 8) : e.getValue().name;
                out.add(Map.entry(name, v));
            }
        }
        out.sort(Comparator.comparingInt((Map.Entry<String, Integer> x) -> x.getValue()).reversed());
        return out.subList(0, Math.min(n, out.size()));
    }

    List<String> rankingLines(Top t, int n) {
        List<String> lines = new ArrayList<>();
        lines.add("<gold><bold>★ " + t.title() + "</bold></gold>");
        List<Map.Entry<String, Integer>> r = ranking(t, n);
        if (r.isEmpty()) {
            lines.add("<gray>Todavía nadie. ¡Sé el primero!");
        }
        String[] medal = {"<gold>", "<white>", "<#CD7F32>"};
        for (int i = 0; i < r.size(); i++) {
            String c = i < 3 ? medal[i] : "<gray>";
            lines.add(c + (i + 1) + ". <white>" + escape(r.get(i).getKey()) + " <dark_gray>· " + c + r.get(i).getValue());
        }
        lines.add("<dark_gray>/top para ver más");
        return lines;
    }

    private static String escape(String s) {
        return MM.escapeTags(s);
    }

    /** Cartel de la plaza: cada minuto muestra un ranking distinto. */
    private void updateBoard() {
        Village.Placed v = plugin.placedVillage();
        World w = v == null ? null : Bukkit.getWorld(v.world());
        if (w == null || !w.isChunkLoaded(v.cx() >> 4, v.cz() >> 4)) {
            return;
        }
        Top t = tops.get(boardIndex++ % tops.size());
        Component text = Village.lines(rankingLines(t, 5));
        for (Entity e : w.getNearbyEntities(new Location(w, v.cx(), v.ground(), v.cz()), v.radius() + 2, 40, v.radius() + 2)) {
            if (e instanceof TextDisplay d && e.getScoreboardTags().contains(RANKING_TAG)) {
                d.text(text);
            }
        }
    }

    // ------------------------------------------------------------------ menú (Java)

    static final class Menu implements InventoryHolder {
        Inventory inv;

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    private static final int DAILY_SLOT = 22;
    private static final int VOCATION_SLOT = 20;

    void open(Player p) {
        if (plugin.isBedrock(p)) {
            FunForms.missions(plugin, this, p);
            return;
        }
        List<Mission> ms = missions(p);
        PlayerStore.Data d = store.get(p.getUniqueId());
        Menu menu = new Menu();
        menu.inv = Bukkit.createInventory(menu, 27, MM.deserialize("<dark_green>Misiones de hoy"));
        ItemStack pane = item(Material.LIME_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 0; i < 27; i++) {
            menu.inv.setItem(i, pane);
        }
        int[] slots = {11, 13, 15};
        for (int i = 0; i < ms.size() && i < slots.length; i++) {
            Mission m = ms.get(i);
            boolean done = d.done.get(i);
            int pr = d.progress.get(i);
            List<String> lore = new ArrayList<>();
            lore.add(bar(pr, m.amount()) + " <white>" + pr + "/" + m.amount());
            lore.add("<gray>Recompensa: <gold>" + plugin.shop().money(m.reward()));
            lore.add(done ? "<green><bold>¡Completada!" : "<dark_gray>Se cobra sola al completarla");
            menu.inv.setItem(slots[i], item(done ? Material.LIME_DYE : m.icon(), (done ? "<green>✔ " : "<yellow>") + m.name(), lore));
        }
        Mission vm = vocationMission(p);
        if (vm != null) {
            int[] st = vocationState(p, vm);
            boolean vdone = st[1] == 1;
            menu.inv.setItem(VOCATION_SLOT, item(vdone ? Material.LIME_DYE : vm.icon(), (vdone ? "<green>✔ " : "<gold>") + "Vocación: " + vm.name(),
                    List.of(bar(st[0], vm.amount()) + " <white>" + st[0] + "/" + vm.amount(),
                            "<gray>Recompensa: <gold>" + plugin.shop().money(vm.reward()) + "</gold> + polvo estelar",
                            vdone ? "<green><bold>¡Completada!" : "<dark_gray>Una al día, según tu vocación")));
        } else if (plugin.progress() != null && plugin.progress().vocation(p).isEmpty()) {
            menu.inv.setItem(VOCATION_SLOT, item(Material.BOOK, "<gray>Misión de vocación",
                    List.of("<gray>Elige una vocación con <yellow>/profesion</yellow>", "<gray>para tener una misión extra cada día.")));
        }
        menu.inv.setItem(4, item(Material.CLOCK, "<gold>Misiones de hoy",
                List.of("<gray>Cambian cada día a medianoche.",
                        "<gray>Haz las " + ms.size() + " y ganas <gold>" + plugin.shop().money(plugin.getConfig().getDouble("misiones.bonus-todas", 0)) + "</gold> extra.",
                        "<gray>Has completado <white>" + d.missionsDone + "</white> en total.")));
        boolean can = canClaimDaily(p);
        int day = nextStreak(d);
        menu.inv.setItem(DAILY_SLOT, item(can ? Material.CHEST_MINECART : Material.MINECART,
                can ? "<green><bold>Recompensa diaria: ¡cóbrala!" : "<gray>Recompensa diaria: ya cobrada",
                List.of("<gray>Racha: <yellow>" + (can ? day : d.streak) + " día(s)",
                        "<gray>Hoy: <gold>" + rewardText(day),
                        can ? "<green>Clic para cobrar" : "<dark_gray>Vuelve mañana para seguir la racha")));
        p.openInventory(menu.inv);
    }

    static String bar(int now, int total) {
        int n = Math.max(0, Math.min(10, now * 10 / Math.max(1, total)));
        return "<green>" + "■".repeat(n) + "<dark_gray>" + "■".repeat(10 - n);
    }

    static String niceName(Material m) {
        String s = m.getKey().getKey().replace('_', ' ');
        return s.substring(0, 1).toUpperCase(Locale.ROOT) + s.substring(1);
    }

    private static ItemStack item(Material m, String name, List<String> lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(MM.deserialize(name).decoration(TextDecoration.ITALIC, false));
        List<Component> l = new ArrayList<>();
        for (String s : lore) {
            l.add(MM.deserialize(s).decoration(TextDecoration.ITALIC, false));
        }
        meta.lore(l);
        it.setItemMeta(meta);
        return it;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder(false) instanceof Menu)) {
            return;
        }
        e.setCancelled(true);
        if (e.getWhoClicked() instanceof Player p && e.getRawSlot() == DAILY_SLOT) {
            claimDaily(p);
            Bukkit.getScheduler().runTask(plugin, () -> open(p));
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder(false) instanceof Menu) {
            e.setCancelled(true);
        }
    }
}
