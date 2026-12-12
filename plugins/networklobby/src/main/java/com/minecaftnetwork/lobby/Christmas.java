package com.minecaftnetwork.lobby;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.block.data.type.Snow;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;

import java.io.File;
import java.io.IOException;
import java.time.LocalDate;
import java.time.MonthDay;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Evento de Navidad: árboles, nieve y regalos escondidos en el lobby.
 *
 * Seguridad del mapa: solo se colocan bloques donde hay AIRE, y se apunta cada uno en christmas.yml.
 * Al quitar la decoración (al apagar el servidor, al terminar el evento, antes de /lobby save...)
 * solo se vuelve a poner aire donde sigue estando el bloque que puso el plugin. Nada del mapa se reemplaza.
 */
public final class Christmas implements Listener {

    private static final Material[] ORNAMENTS = {
            Material.SHROOMLIGHT, Material.SEA_LANTERN, Material.PEARLESCENT_FROGLIGHT,
            Material.OCHRE_FROGLIGHT, Material.RED_WOOL, Material.SHROOMLIGHT};
    private static final Material[] DECO_PRESENTS = {
            Material.RED_SHULKER_BOX, Material.WHITE_SHULKER_BOX, Material.LIME_SHULKER_BOX, Material.YELLOW_SHULKER_BOX};
    private static final int[] TREE_RADIUS = {3, 3, 2, 3, 2, 2, 1, 2, 1, 1, 0};

    private record Placed(int x, int y, int z, String original, Material type) {}

    private final NetworkLobby plugin;
    private final File file;
    private final Map<Long, Placed> placed = new LinkedHashMap<>();
    /** Regalos del juego (posiciones "x,y,z"), editables con /lobby navidad regalo. */
    private final List<String> spots = new ArrayList<>();
    /** Regalos que sí se pudieron colocar ahora (los que cuentan). */
    private final Set<String> activeGifts = new LinkedHashSet<>();
    private final Set<Long> decoPresents = new LinkedHashSet<>();
    private String mode = "auto";
    private boolean decorated;
    private boolean suspended;
    private final Random random = new Random();

    public Christmas(NetworkLobby plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "christmas.yml");
    }

    // ------------------------------------------------------------------ config y estado

    private ConfigurationSection cfg() {
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("christmas");
        if (s == null && plugin.getConfig().getDefaults() != null) {
            s = plugin.getConfig().getDefaults().getConfigurationSection("christmas");
        }
        return s;
    }

    private long num(String path, long def) {
        ConfigurationSection s = cfg();
        return s == null ? def : s.getLong(path, def);
    }

    private static MonthDay monthDay(String s, MonthDay def) {
        try {
            String[] p = s.trim().split("-");
            return MonthDay.of(Integer.parseInt(p[0]), Integer.parseInt(p[1]));
        } catch (RuntimeException e) {
            return def;
        }
    }

    /** ¿Está el evento en marcha? (/lobby navidad on|off manda sobre las fechas de config.yml). */
    public boolean active() {
        if (mode.equals("on")) {
            return true;
        }
        if (mode.equals("off")) {
            return false;
        }
        ConfigurationSection s = cfg();
        String enabled = s == null ? "auto" : String.valueOf(s.get("enabled", "auto")).toLowerCase();
        if (enabled.equals("true")) {
            return true;
        }
        if (enabled.equals("false")) {
            return false;
        }
        MonthDay start = monthDay(s == null ? "12-01" : s.getString("start", "12-01"), MonthDay.of(12, 1));
        MonthDay end = monthDay(s == null ? "01-06" : s.getString("end", "01-06"), MonthDay.of(1, 6));
        MonthDay today = MonthDay.now();
        if (!start.isAfter(end)) {
            return !today.isBefore(start) && !today.isAfter(end);
        }
        return !today.isBefore(start) || !today.isAfter(end);
    }

    /** Temporada: la Navidad de diciembre 2026 y enero 2027 es la "2026". */
    private static String season() {
        LocalDate d = LocalDate.now();
        return String.valueOf(d.getMonthValue() >= 7 ? d.getYear() : d.getYear() - 1);
    }

    private static long key(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }

    private static int[] xyz(String s) {
        try {
            String[] p = s.trim().split(",");
            return new int[]{Integer.parseInt(p[0].trim()), Integer.parseInt(p[1].trim()), Integer.parseInt(p[2].trim())};
        } catch (RuntimeException e) {
            return null;
        }
    }

    public void load() {
        placed.clear();
        spots.clear();
        YamlConfiguration y = file.exists() ? YamlConfiguration.loadConfiguration(file) : new YamlConfiguration();
        mode = y.getString("mode", "auto").toLowerCase();
        if (y.isList("gifts")) {
            spots.addAll(y.getStringList("gifts"));
        } else {
            ConfigurationSection s = cfg();
            if (s != null) {
                spots.addAll(s.getStringList("gifts"));
            }
        }
        for (String line : y.getStringList("placed")) {
            String[] p = line.split("\\|");
            int[] c = p.length == 3 ? xyz(p[0]) : null;
            Material type = c == null ? null : Material.matchMaterial(p[2]);
            if (type != null) {
                placed.put(key(c[0], c[1], c[2]), new Placed(c[0], c[1], c[2], p[1], type));
            }
        }
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.options().setHeader(List.of(
                "Estado del evento de Navidad (lo escribe NetworkLobby).",
                "mode: auto (según las fechas de config.yml), on u off. Se cambia con /lobby navidad on|off|auto.",
                "gifts: dónde están los regalos escondidos. Se cambian con /lobby navidad regalo agregar|quitar.",
                "placed: bloques que puso el evento, para poder quitarlos sin tocar el mapa. No lo edites."));
        y.set("mode", mode);
        y.set("gifts", new ArrayList<>(spots));
        List<String> list = new ArrayList<>();
        for (Placed pl : placed.values()) {
            list.add(pl.x() + "," + pl.y() + "," + pl.z() + "|" + pl.original() + "|" + pl.type().name());
        }
        y.set("placed", list);
        try {
            y.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("No se pudo guardar christmas.yml: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ decoración

    /** Al arrancar: limpia lo que haya quedado de un cierre inesperado y decora si toca. */
    public void startup() {
        if (!placed.isEmpty()) {
            plugin.getLogger().info("Navidad: quitando " + placed.size() + " bloques de decoración que quedaron del último arranque.");
            undecorate();
        }
        apply();
    }

    /** Pone o quita la decoración según el estado del evento. */
    public void apply() {
        if (suspended || plugin.isPasting()) {
            return;
        }
        boolean want = active() && cfg() != null && cfg().getBoolean("decorations", true);
        if (want && !decorated) {
            decorate();
        } else if (!want && decorated) {
            undecorate();
        }
    }

    /** Antes de /lobby save o /lobby build: quita la decoración para que no acabe dentro del mapa. */
    public void suspend() {
        suspended = true;
        undecorate();
    }

    public void resume() {
        suspended = false;
        apply();
    }

    private boolean put(World w, int x, int y, int z, BlockData data) {
        Block b = w.getBlockAt(x, y, z);
        long k = key(x, y, z);
        if (!b.getType().isAir() || placed.containsKey(k)) {
            return false;
        }
        placed.put(k, new Placed(x, y, z, b.getBlockData().getAsString(), data.getMaterial()));
        b.setBlockData(data, false);
        return true;
    }

    private void decorate() {
        World w = plugin.world();
        ConfigurationSection s = cfg();
        if (w == null || s == null) {
            return;
        }
        activeGifts.clear();
        decoPresents.clear();
        int treeNumber = 0;
        for (String t : s.getStringList("trees")) {
            int[] c = xyz(t);
            if (c != null) {
                tree(w, c[0], c[1], c[2], treeNumber++);
            }
        }
        int i = 0;
        for (String spot : spots) {
            int[] c = xyz(spot);
            if (c == null) {
                continue;
            }
            Block b = w.getBlockAt(c[0], c[1], c[2]);
            long k = key(c[0], c[1], c[2]);
            boolean ours = placed.containsKey(k);
            if (!ours && (!b.getType().isAir() || !b.getRelative(BlockFace.DOWN).getType().isSolid())) {
                plugin.getLogger().warning("Navidad: el regalo en " + spot + " no se puso (el sitio ya no está libre o no tiene suelo).");
                continue;
            }
            if (ours || put(w, c[0], c[1], c[2], (i % 2 == 0 ? Material.RED_SHULKER_BOX : Material.LIME_SHULKER_BOX).createBlockData())) {
                activeGifts.add(norm(c));
            }
            i++;
        }
        decorated = true;
        save();
        plugin.getLogger().info("Navidad: decoración puesta (" + placed.size() + " bloques, " + activeGifts.size() + " regalos).");
    }

    private void tree(World w, int x, int y, int z, int seed) {
        Random r = new Random(1225L + seed * 31L);
        BlockData log = Material.SPRUCE_LOG.createBlockData();
        BlockData leaves = Material.SPRUCE_LEAVES.createBlockData(d -> ((Leaves) d).setPersistent(true));
        int height = TREE_RADIUS.length;
        for (int dy = 0; dy < height; dy++) {
            put(w, x, y + dy, z, log);
        }
        for (int i = 0; i < height; i++) {
            int rad = TREE_RADIUS[i];
            int ly = y + 1 + i;
            for (int dx = -rad; dx <= rad; dx++) {
                for (int dz = -rad; dz <= rad; dz++) {
                    int d2 = dx * dx + dz * dz;
                    if ((dx == 0 && dz == 0 && i < height - 1) || d2 > rad * rad + (rad > 1 ? 1 : 0)) {
                        continue;
                    }
                    boolean edge = d2 >= (rad - 1) * (rad - 1) + 1 && rad > 0;
                    BlockData data = edge && r.nextInt(100) < 22
                            ? ORNAMENTS[r.nextInt(ORNAMENTS.length)].createBlockData() : leaves;
                    put(w, x + dx, ly, z + dz, data);
                }
            }
        }
        put(w, x, y + height + 1, z, Material.GOLD_BLOCK.createBlockData());
        put(w, x, y + height + 2, z, Material.END_ROD.createBlockData());
        // regalos de adorno al pie del árbol
        int[][] around = {{2, 1}, {-1, 2}, {-2, -1}, {1, -2}};
        for (int i = 0; i < around.length; i++) {
            int px = x + around[i][0], pz = z + around[i][1];
            if (w.getBlockAt(px, y - 1, pz).getType().isSolid()
                    && put(w, px, y, pz, DECO_PRESENTS[(i + seed) % DECO_PRESENTS.length].createBlockData())) {
                decoPresents.add(key(px, y, pz));
            }
        }
        // nieve alrededor (capas finas, solo sobre suelo firme y sin tapar nada)
        BlockData snow = Material.SNOW.createBlockData(d -> ((Snow) d).setLayers(1));
        int ring = (int) Math.max(2, Math.min(10, num("snow-radius", 6)));
        for (int dx = -ring; dx <= ring; dx++) {
            for (int dz = -ring; dz <= ring; dz++) {
                if (dx * dx + dz * dz > ring * ring || r.nextInt(100) >= 75) {
                    continue;
                }
                for (int gy = y + 2; gy >= y - 3; gy--) {
                    Block ground = w.getBlockAt(x + dx, gy - 1, z + dz);
                    Block above = w.getBlockAt(x + dx, gy, z + dz);
                    if (!above.getType().isAir()) {
                        continue;
                    }
                    if (ground.getType().isAir()) {
                        continue;
                    }
                    if (ground.getBlockData().isFaceSturdy(BlockFace.UP, org.bukkit.block.BlockSupport.FULL)
                            && !placed.containsKey(key(x + dx, gy - 1, z + dz))) {
                        put(w, x + dx, gy, z + dz, snow);
                    }
                    break;
                }
            }
        }
    }

    /** Quita solo lo que puso el evento y sigue en su sitio. */
    public void undecorate() {
        World w = plugin.world();
        if (w != null) {
            for (Placed pl : placed.values()) {
                Block b = w.getBlockAt(pl.x(), pl.y(), pl.z());
                if (b.getType() == pl.type()) {
                    BlockData original;
                    try {
                        original = Bukkit.createBlockData(pl.original());
                    } catch (IllegalArgumentException e) {
                        original = Material.AIR.createBlockData();
                    }
                    b.setBlockData(original, false);
                }
            }
        }
        boolean had = !placed.isEmpty();
        placed.clear();
        activeGifts.clear();
        decoPresents.clear();
        decorated = false;
        if (had || file.exists()) {
            save();
        }
    }

    public void shutdown() {
        undecorate();
    }

    // ------------------------------------------------------------------ regalos

    private static String norm(int[] c) {
        return c[0] + "," + c[1] + "," + c[2];
    }

    public int total() {
        if (decorated) {
            return activeGifts.size();
        }
        int n = 0;
        for (String s : spots) {
            if (xyz(s) != null) {
                n++;
            }
        }
        return n;
    }

    public int found(Player p) {
        Set<String> current = new LinkedHashSet<>();
        if (decorated) {
            current.addAll(activeGifts);
        } else {
            for (String s : spots) {
                int[] c = xyz(s);
                if (c != null) {
                    current.add(norm(c));
                }
            }
        }
        String prefix = season() + ":";
        int n = 0;
        for (String f : plugin.prefs().get(p.getUniqueId()).giftsFound) {
            if (f.startsWith(prefix) && current.contains(f.substring(prefix.length()))) {
                n++;
            }
        }
        return n;
    }

    public boolean foundAll(Player p) {
        int total = total();
        return total > 0 && found(p) >= total;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onClick(PlayerInteractEvent e) {
        if (AuthGate.locked(e.getPlayer())) {
            return;
        }
        Block b = e.getClickedBlock();
        if (!decorated || b == null || e.getHand() != EquipmentSlot.HAND
                || (e.getAction() != Action.RIGHT_CLICK_BLOCK && e.getAction() != Action.LEFT_CLICK_BLOCK)
                || !b.getWorld().equals(plugin.world()) || plugin.isBuilder(e.getPlayer())) {
            return;
        }
        long k = key(b.getX(), b.getY(), b.getZ());
        Player p = e.getPlayer();
        String at = b.getX() + "," + b.getY() + "," + b.getZ();
        if (activeGifts.contains(at) && placed.containsKey(k)) {
            e.setCancelled(true);
            claim(p, at, b.getLocation().add(0.5, 0.8, 0.5));
        } else if (decoPresents.contains(k)) {
            e.setCancelled(true);
            Msg.send(p, "gift-decoration", "found", String.valueOf(found(p)), "total", String.valueOf(total()));
        }
    }

    private void claim(Player p, String at, Location fx) {
        PlayerPrefs.Prefs pr = plugin.prefs().get(p.getUniqueId());
        String id = season() + ":" + at;
        if (!pr.giftsFound.add(id)) {
            Msg.send(p, "gift-already", "found", String.valueOf(found(p)), "total", String.valueOf(total()));
            p.playSound(fx, Sound.BLOCK_NOTE_BLOCK_BASS, 0.5f, 1.2f);
            return;
        }
        long petals = num("gift-petals", 25);
        pr.petals += petals;
        pr.petalsEarned += petals;
        plugin.prefs().changed();
        int found = found(p);
        int total = total();
        Msg.send(p, "gift-found", "found", String.valueOf(found), "total", String.valueOf(total),
                "petals", String.valueOf(petals));
        p.playSound(fx, Sound.ENTITY_PLAYER_LEVELUP, 0.6f, 1.8f);
        p.playSound(fx, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1f, 1.2f);
        p.spawnParticle(Particle.TOTEM_OF_UNDYING, fx, 25, 0.3, 0.4, 0.3, 0.25);
        plugin.missions().progress(p, "gift", 1);
        if (total > 0 && found >= total) {
            complete(p);
        }
        plugin.achievements().check(p);
    }

    private void complete(Player p) {
        PlayerPrefs.Prefs pr = plugin.prefs().get(p.getUniqueId());
        long petals = num("complete.petals", 500);
        int boxes = (int) num("complete.boxes", 2);
        pr.petals += petals;
        pr.petalsEarned += petals;
        String trail = cfg() == null ? "navidad" : cfg().getString("complete.trail", "navidad");
        Cosmetics.Item item = Cosmetics.find(Cosmetics.Category.TRAIL, trail);
        String prize = "";
        if (item != null && pr.owned.add(item.key())) {
            prize = item.name();
        }
        plugin.prefs().changed();
        Msg.sendRich(p, "gift-complete", "petals", String.valueOf(petals), "boxes", Msg.boxes(boxes),
                "prize", prize.isEmpty() ? "" : " <gray>y la estela " + prize);
        p.showTitle(net.kyori.adventure.title.Title.title(
                Msg.MM.deserialize("<gradient:#E04848:#4A8B5C><bold>¡FELIZ NAVIDAD!"),
                Msg.MM.deserialize("<white>Encontraste todos los regalos")));
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1f);
        if (boxes > 0) {
            plugin.boxes().give(p, boxes, false);
        }
        Component announce = Msg.get("gift-complete-announce", "player", p.getName());
        for (Player other : plugin.world().getPlayers()) {
            if (!other.equals(p)) {
                other.sendMessage(announce);
            }
        }
    }

    // ------------------------------------------------------------------ efectos

    /** Cada 5 ticks: copos cayendo alrededor de cada jugador (solo los ve él). */
    public void tickSnow() {
        if (!decorated || cfg() == null || !cfg().getBoolean("snow-particles", true)) {
            return;
        }
        for (Player p : plugin.world().getPlayers()) {
            Location base = p.getLocation();
            for (int i = 0; i < 5; i++) {
                Location at = base.clone().add(random.nextDouble() * 16 - 8, 3 + random.nextDouble() * 5, random.nextDouble() * 16 - 8);
                p.spawnParticle(Particle.SNOWFLAKE, at, 0, 0, -0.06, 0, 1);
            }
        }
    }

    /** Cada segundo: un brillo suave sobre los regalos que el jugador aún no encontró, si está muy cerca. */
    public void tickHints() {
        if (!decorated || activeGifts.isEmpty()) {
            return;
        }
        String prefix = season() + ":";
        for (Player p : plugin.world().getPlayers()) {
            Set<String> found = plugin.prefs().get(p.getUniqueId()).giftsFound;
            Location pl = p.getLocation();
            for (String g : activeGifts) {
                if (found.contains(prefix + g)) {
                    continue;
                }
                int[] c = xyz(g);
                Location at = new Location(pl.getWorld(), c[0] + 0.5, c[1] + 1.1, c[2] + 0.5);
                if (at.distanceSquared(pl) < 64) {
                    p.spawnParticle(Particle.END_ROD, at, 1, 0.2, 0.1, 0.2, 0.01);
                }
            }
        }
    }

    public void onJoin(Player p) {
        if (!decorated) {
            return;
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline() && decorated) {
                plugin.joinDigest().add(p, foundAll(p) ? "christmas-join-done" : "christmas-join",
                        "found", String.valueOf(found(p)), "total", String.valueOf(total()));
            }
        }, 140L);
    }

    // ------------------------------------------------------------------ administración

    public void command(CommandSender s, Player p, String[] a) {
        String sub = a.length < 2 ? "" : a[1].toLowerCase();
        switch (sub) {
            case "on", "off", "auto" -> {
                mode = sub;
                save();
                apply();
                Msg.send(s, "christmas-mode", "mode", sub, "state", active() ? "activo" : "apagado");
            }
            case "recolocar" -> {
                undecorate();
                apply();
                Msg.send(s, "christmas-redecorated", "blocks", String.valueOf(placed.size()),
                        "gifts", String.valueOf(activeGifts.size()));
            }
            case "regalos" -> {
                Msg.send(s, "christmas-status", "mode", mode, "state", active() ? "activo" : "apagado",
                        "gifts", String.valueOf(activeGifts.size()), "total", String.valueOf(spots.size()));
                for (int i = 0; i < spots.size(); i++) {
                    String spot = spots.get(i);
                    int[] c = xyz(spot);
                    boolean on = c != null && activeGifts.contains(norm(c));
                    s.sendMessage(Msg.MM.deserialize("<click:run_command:'/lobby navidad ir " + (i + 1) + "'>"
                            + "<gray>#" + (i + 1) + " <white>" + spot + (on ? " <green>(puesto)" : decorated ? " <red>(no cabe)" : "")
                            + " <yellow>[ir]</click>"));
                }
            }
            case "ir" -> {
                if (p == null || a.length < 3) {
                    return;
                }
                try {
                    int[] c = xyz(spots.get(Integer.parseInt(a[2]) - 1));
                    if (c != null) {
                        p.teleport(new Location(plugin.world(), c[0] + 0.5, c[1] + 1, c[2] + 1.5, 180, 30));
                    }
                } catch (RuntimeException e) {
                    Msg.send(s, "christmas-gift-none");
                }
            }
            case "regalo" -> gift(s, p, a);
            default -> Msg.send(s, "christmas-status", "mode", mode, "state", active() ? "activo" : "apagado",
                    "gifts", String.valueOf(activeGifts.size()), "total", String.valueOf(spots.size()));
        }
    }

    private void gift(CommandSender s, Player p, String[] a) {
        if (p == null || a.length < 3) {
            s.sendMessage(Msg.MM.deserialize("<yellow>/lobby navidad regalo agregar|quitar <gray>(donde estás parado)"));
            return;
        }
        Block feet = p.getLocation().getBlock();
        int[] here = {feet.getX(), feet.getY(), feet.getZ()};
        if (a[2].equalsIgnoreCase("agregar")) {
            if (!feet.getType().isAir() || !feet.getRelative(BlockFace.DOWN).getType().isSolid()) {
                Msg.send(s, "christmas-gift-blocked");
                return;
            }
            spots.add(norm(here));
            if (decorated && put(plugin.world(), here[0], here[1], here[2], Material.RED_SHULKER_BOX.createBlockData())) {
                activeGifts.add(norm(here));
            }
            save();
            p.teleport(p.getLocation().add(0, 1, 0));
            Msg.send(s, "christmas-gift-added", "number", String.valueOf(spots.size()), "where", norm(here));
            return;
        }
        // quitar: el regalo más cercano a menos de 3 bloques
        int best = -1;
        double bestD = 9.01;
        for (int i = 0; i < spots.size(); i++) {
            int[] c = xyz(spots.get(i));
            if (c == null) {
                continue;
            }
            double d = Math.pow(c[0] - here[0], 2) + Math.pow(c[1] - here[1], 2) + Math.pow(c[2] - here[2], 2);
            if (d < bestD) {
                bestD = d;
                best = i;
            }
        }
        if (best < 0) {
            Msg.send(s, "christmas-gift-none");
            return;
        }
        int[] c = xyz(spots.remove(best));
        long k = key(c[0], c[1], c[2]);
        Placed pl = placed.remove(k);
        if (pl != null) {
            Block b = plugin.world().getBlockAt(c[0], c[1], c[2]);
            if (b.getType() == pl.type()) {
                b.setBlockData(Bukkit.createBlockData(pl.original()), false);
            }
        }
        activeGifts.remove(norm(c));
        save();
        Msg.send(s, "christmas-gift-removed", "where", norm(c));
    }

    public List<String> spotsForTab() {
        List<String> out = new ArrayList<>();
        for (int i = 1; i <= spots.size(); i++) {
            out.add(String.valueOf(i));
        }
        return out;
    }
}
