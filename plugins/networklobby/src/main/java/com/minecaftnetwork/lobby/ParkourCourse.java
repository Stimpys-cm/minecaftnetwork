package com.minecaftnetwork.lobby;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Pista de parkour generada al azar que cambia sola cada cierto tiempo.
 *
 * Sale de la plataforma de inicio del mapa hacia el vacío. Cada salto se valida con límites de distancia según la
 * altura que se sube o se baja y el ancho del bloque (bloque, losa, valla, panel), escalados por la dificultad.
 * Los bloques colocados se guardan en parkour-course.yml para quitarlos en el siguiente cambio.
 */
public final class ParkourCourse {

    /** Bloque de la pista: posición del bloque que se pisa, altura de su cara superior y medio ancho. */
    private record Step(int x, int y, int z, double top, double half, String block, int size) {
        double surface() {
            return y + top;
        }
    }

    private final NetworkLobby plugin;
    private final File file;
    private final List<int[]> placed = new ArrayList<>();
    private int number;
    private long nextChange;
    private boolean warned60;
    private boolean warned10;

    public ParkourCourse(NetworkLobby plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "parkour-course.yml");
        load();
    }

    private ConfigurationSection cfg() {
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("parkour.generator");
        return s != null ? s : new YamlConfiguration();
    }

    public boolean enabled() {
        return cfg().getBoolean("enabled", true);
    }

    public int number() {
        return number;
    }

    public long minutesLeft() {
        return Math.max(0, (nextChange - System.currentTimeMillis() + 59_999) / 60_000);
    }

    // ------------------------------------------------------------------ persistencia

    private void load() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        number = y.getInt("number", 0);
        nextChange = y.getLong("next-change", 0);
        placed.clear();
        for (String s : y.getStringList("blocks")) {
            String[] p = s.split(",");
            try {
                placed.add(new int[]{Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2])});
            } catch (RuntimeException ignored) {
                // línea inválida
            }
        }
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("number", number);
        y.set("next-change", nextChange);
        y.set("blocks", placed.stream().map(b -> b[0] + "," + b[1] + "," + b[2]).toList());
        try {
            y.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("No se pudo guardar parkour-course.yml: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ ciclo

    /** Al arrancar: si no hay pista (o ya le tocaba cambiar), genera una. */
    public void startup() {
        if (!enabled()) {
            return;
        }
        if (placed.isEmpty() || plugin.data().parkourEnd == null || System.currentTimeMillis() >= nextChange) {
            regenerate(false);
        }
    }

    /** Se llama cada segundo: avisos y cambio de pista. */
    public void tick() {
        if (!enabled() || nextChange == 0 || plugin.isPasting()) {
            return;
        }
        long left = nextChange - System.currentTimeMillis();
        if (left <= 60_000 && !warned60) {
            warned60 = true;
            broadcast("parkour-rotate-warn", "time", "1 minuto");
        }
        if (left <= 10_000 && !warned10) {
            warned10 = true;
            broadcast("parkour-rotate-warn", "time", "10 segundos");
        }
        if (left <= 0) {
            regenerate(true);
        }
    }

    private void broadcast(String key, String... pairs) {
        for (Player p : plugin.world().getPlayers()) {
            Msg.send(p, key, pairs);
        }
    }

    /** Quita la pista actual y genera una nueva. */
    public boolean regenerate(boolean announce) {
        LobbyData d = plugin.data();
        World w = plugin.world();
        if (d.parkourStart == null) {
            plugin.getLogger().warning("No hay inicio de parkour: usa /lobby build o /lobby parkour start.");
            return false;
        }
        // quien esté corriendo vuelve al inicio
        for (Player p : w.getPlayers()) {
            if (plugin.parkour().isRunning(p)) {
                plugin.parkour().leave(p, false);
                plugin.parkour().teleportToStart(p);
                Msg.send(p, "parkour-rotated-you");
            }
        }
        // anuncia al ganador de la pista anterior y limpia los récords
        List<LobbyData.Record> top = d.top(1);
        if (announce && !top.isEmpty()) {
            broadcast("parkour-rotate-winner", "number", String.valueOf(number), "name", top.get(0).name(),
                    "time", Parkour.format(top.get(0).millis()));
        }
        if (cfg().getBoolean("reset-records", true)) {
            d.records.clear();
        }
        BlockData air = Material.AIR.createBlockData();
        for (int[] b : placed) {
            w.getBlockAt(b[0], b[1], b[2]).setBlockData(air, false);
        }
        placed.clear();

        long seed = System.nanoTime() ^ (number * 0x9E3779B97F4A7C15L);
        List<Step> course = null;
        for (int attempt = 0; attempt < 60 && course == null; attempt++) {
            course = generate(new Random(seed + attempt * 7919L));
        }
        if (course == null) {
            plugin.getLogger().warning("No se pudo generar una pista de parkour válida.");
            return false;
        }
        number++;
        d.checkpoints.clear();
        for (int i = 0; i < course.size(); i++) {
            Step s = course.get(i);
            place(w, s, i == course.size() - 1);
            if (s.size() == 3) {
                d.checkpoints.add(new Location(w, s.x(), s.y() + 1, s.z()));
            } else if (s.size() == 5) {
                d.parkourEnd = new Location(w, s.x(), s.y() + 1, s.z());
            }
        }
        d.save();
        long minutes = Math.max(1, cfg().getLong("rotate-minutes", 60));
        nextChange = System.currentTimeMillis() + minutes * 60_000L;
        warned60 = false;
        warned10 = false;
        save();
        plugin.parkour().refreshBoard();
        if (announce) {
            broadcast("parkour-rotated", "number", String.valueOf(number));
            for (Player p : w.getPlayers()) {
                p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1f, 1.2f);
            }
        }
        plugin.getLogger().info("Pista de parkour #" + number + " generada (" + course.size() + " saltos, "
                + d.checkpoints.size() + " checkpoints).");
        return true;
    }

    // ------------------------------------------------------------------ colocación

    private void set(World w, int x, int y, int z, String block) {
        w.getBlockAt(x, y, z).setBlockData(Bukkit.createBlockData(block), false);
        placed.add(new int[]{x, y, z});
    }

    private void place(World w, Step s, boolean last) {
        if (s.size() == 1) {
            set(w, s.x(), s.y(), s.z(), s.block());
            return;
        }
        int r = s.size() / 2;
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                boolean border = Math.abs(dx) == r || Math.abs(dz) == r;
                String b = last ? (border ? "minecraft:gold_block" : "minecraft:yellow_concrete")
                        : (border ? "minecraft:stripped_dark_oak_log[axis=y]" : "minecraft:spruce_planks");
                set(w, s.x() + dx, s.y(), s.z() + dz, b);
                if (!border || last) {
                    set(w, s.x() + dx, s.y() - 1, s.z() + dz, "minecraft:dirt");
                }
            }
        }
        set(w, s.x(), s.y() + 1, s.z(), "minecraft:heavy_weighted_pressure_plate");
        if (last) {
            for (int[] c : new int[][]{{-r, -r}, {r, -r}, {-r, r}, {r, r}}) {
                set(w, s.x() + c[0], s.y() + 1, s.z() + c[1], "minecraft:end_rod[facing=up]");
            }
        }
    }

    // ------------------------------------------------------------------ generación

    private static final String[] COLORS = {
            "minecraft:yellow_concrete", "minecraft:purple_concrete", "minecraft:light_blue_concrete",
            "minecraft:green_concrete", "minecraft:spruce_planks", "minecraft:moss_block", "minecraft:white_concrete",
            "minecraft:oak_leaves[persistent=true]"
    };

    /** Factor de dificultad: escala el hueco máximo permitido y la preferencia por saltos largos. */
    private double difficulty() {
        return switch (cfg().getString("difficulty", "hard").toLowerCase()) {
            case "easy", "facil", "fácil" -> 0.72;
            case "normal" -> 0.84;
            case "extreme", "extremo" -> 1.0;
            default -> 0.93;
        };
    }

    /** Hueco máximo (de borde a borde) que se puede saltar corriendo según cuánto se sube o se baja. */
    private static double maxGap(double rise) {
        if (rise > 1.25) {
            return -1;
        }
        if (rise > 0.5) {
            return 3.0;    // subir un bloque
        }
        if (rise > 0) {
            return 3.4;    // subir media altura
        }
        if (rise > -0.75) {
            return 3.7;    // mismo nivel (4 es el máximo absoluto)
        }
        if (rise > -1.75) {
            return 4.0;    // bajar uno
        }
        return 4.3;        // bajar dos o más
    }

    private List<Step> generate(Random r) {
        LobbyData d = plugin.data();
        int sx = d.parkourStart.getBlockX();
        int sy = d.parkourStart.getBlockY() - 1;   // bloque bajo la placa de inicio
        int sz = d.parkourStart.getBlockZ();
        // hacia afuera de la isla (desde el centro del mundo hacia el inicio)
        int fx, fz;
        if (Math.abs(sx) > Math.abs(sz)) {
            fx = Integer.signum(sx);
            fz = 0;
        } else {
            fx = 0;
            fz = sz >= 0 ? 1 : -1;
        }
        int lx = -fz, lz = fx;   // eje lateral
        ConfigurationSection c = cfg();
        int jumps = Math.max(8, c.getInt("jumps", 36));
        int every = Math.max(4, c.getInt("checkpoint-every", 9));
        int depthMax = c.getInt("max-length", 56);
        int widthMax = c.getInt("max-width", 22);
        int climb = c.getInt("max-height", 30);
        int fall = plugin.getConfig().getInt("parkour.fall-distance", 10);
        double diff = difficulty();
        boolean thin = c.getBoolean("thin-blocks", true);

        List<Step> out = new ArrayList<>();
        Set<Long> used = new HashSet<>();
        // la plataforma de inicio (5x5) cuenta como ocupada
        for (int a = -2; a <= 2; a++) {
            for (int b = -2; b <= 2; b++) {
                used.add(key(sx + a, sy, sz + b));
            }
        }
        Step cur = new Step(sx, sy, sz, 1.0, 2.5, "", 5);
        int floor = sy - 2;
        for (int i = 1; i <= jumps; i++) {
            boolean checkpoint = i % every == 0 && i < jumps;
            boolean last = i == jumps;
            int size = last ? 5 : checkpoint ? 3 : 1;
            Step next = null;
            for (int tries = 0; tries < 400 && next == null; tries++) {
                String block;
                double top = 1.0, half = 0.5;
                if (size > 1) {
                    block = "";
                    half = size / 2.0;
                } else {
                    double t = r.nextDouble();
                    if (thin && t < 0.12 * diff) {
                        block = "minecraft:dark_oak_fence";
                        top = 1.5;
                        half = 0.125;
                    } else if (thin && t < 0.2 * diff) {
                        block = "minecraft:purple_stained_glass_pane";
                        half = 0.2;
                    } else if (t < 0.32) {
                        block = "minecraft:spruce_slab[type=bottom]";
                        top = 0.5;
                    } else {
                        block = COLORS[r.nextInt(COLORS.length)];
                    }
                }
                // la pista tiende a subir (se ve desde la isla y no se hunde bajo ella)
                int dy = r.nextInt(10) < 6 ? 1 : r.nextInt(3) - 2;   // 60% sube 1; si no, -2..0
                if (cur.y() + dy > sy + climb) {
                    dy = -Math.abs(dy);
                }
                double rise = (cur.y() + dy + top) - cur.surface();
                double limit = maxGap(rise);
                if (limit < 0) {
                    continue;
                }
                limit *= diff;
                // dirección: casi siempre hacia afuera, a veces de lado o en diagonal
                int fwd = r.nextInt(9) - 1;             // -1..7 (los límites de hueco filtran)
                int lat = r.nextInt(13) - 6;            // -6..6
                if (fwd == 0 && lat == 0) {
                    continue;
                }
                double len = Math.hypot(fwd, lat);
                double ux = Math.abs(fwd) / len, uz = Math.abs(lat) / len;
                double ext = (ux + uz);                  // extensión de un cuadrado en esa dirección (1 a 1.41)
                double gap = len - (cur.half() + half) * ext;
                if (gap < 1.0 || gap > limit) {
                    continue;
                }
                // los difíciles prefieren saltos largos
                if (gap < limit * (0.45 + 0.4 * diff) && r.nextDouble() < diff) {
                    continue;
                }
                int nx = cur.x() + fx * fwd + lx * lat;
                int nz = cur.z() + fz * fwd + lz * lat;
                int ny = cur.y() + dy;
                int depth = (nx - sx) * fx + (nz - sz) * fz;
                int side = (nx - sx) * lx + (nz - sz) * lz;
                if (depth < 4 + size / 2 || depth > depthMax || Math.abs(side) > widthMax || ny < floor) {
                    continue;
                }
                Step cand = new Step(nx, ny, nz, top, half, block, size);
                if (!free(cand, used, cur) || !clearAir(plugin.world(), cand)) {
                    continue;
                }
                next = cand;
            }
            if (next == null) {
                return null;
            }
            int r2 = next.size() / 2;
            for (int a = -r2; a <= r2; a++) {
                for (int b = -r2; b <= r2; b++) {
                    used.add(key(next.x() + a, next.y(), next.z() + b));
                }
            }
            out.add(next);
            cur = next;
            if (size == 3) {
                floor = Math.max(sy - 2, next.y() - (fall - 3));
            }
        }
        return out;
    }

    /** Que el bloque nuevo no choque ni quite espacio para la cabeza a ningún bloque ya puesto (salvo el anterior). */
    private static boolean free(Step s, Set<Long> used, Step prev) {
        int r = s.size() / 2 + 1;
        for (int a = -r; a <= r; a++) {
            for (int b = -r; b <= r; b++) {
                for (int dy = -3; dy <= 3; dy++) {
                    int x = s.x() + a, y = s.y() + dy, z = s.z() + b;
                    if (!used.contains(key(x, y, z))) {
                        continue;
                    }
                    int pr = prev.size() / 2;
                    boolean isPrev = y == prev.y() && Math.abs(x - prev.x()) <= pr && Math.abs(z - prev.z()) <= pr;
                    if (!isPrev) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /** Que en el mundo no haya nada (la isla, árboles) donde va el bloque ni en el espacio para saltar. */
    private static boolean clearAir(World w, Step s) {
        int r = s.size() / 2 + 1;
        for (int a = -r; a <= r; a++) {
            for (int b = -r; b <= r; b++) {
                for (int y = s.y() - 2; y <= s.y() + 3; y++) {
                    if (!w.getBlockAt(s.x() + a, y, s.z() + b).isEmpty()) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private static long key(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }

    /** Bloques de la pista actual (para que /lobby save no los guarde en el mapa). */
    public Set<Long> courseKeys() {
        Set<Long> out = new HashSet<>();
        for (int[] b : placed) {
            out.add(key(b[0], b[1], b[2]));
        }
        return out;
    }

    public static long blockKey(int x, int y, int z) {
        return key(x, y, z);
    }

    /** Datos para el holograma del top. */
    public Map<String, String> info() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("number", String.valueOf(number));
        m.put("minutes", String.valueOf(minutesLeft()));
        return m;
    }
}
