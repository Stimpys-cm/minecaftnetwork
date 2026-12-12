package com.minecaftnetwork.survival;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Villager;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.zip.GZIPInputStream;

/**
 * Pueblo inicial (spawn) del Survival: lee map/village.mcnmap (generado por tools/survivalgen) y lo construye.
 * <ol>
 *   <li>La primera vez busca cerca del centro un sitio plano en un bioma que encaje (pradera, bosque...).</li>
 *   <li>Carga los chunks sin bloquear el servidor y mide la altura del terreno natural.</li>
 *   <li>Pega el mapa poco a poco (~30 ms por tick). structure_void = "no tocar".</li>
 *   <li>Rellena huecos bajo el pueblo, limpia lo que sobresale, suaviza un anillo hacia el terreno con el mismo
 *       suelo y plantas del lugar, y deja todo el pueblo con el bioma del sitio.</li>
 *   <li>Construye la mina pública, pone carteles flotantes y el comerciante, y fija el spawn.</li>
 * </ol>
 */
@SuppressWarnings("deprecation")
final class Village {

    static final String TAG = "mcn_village";
    private static final int MAGIC = 0x4D434E4D;
    private static final MiniMessage MM = Botanic.MM;

    record MapFile(int sx, int sy, int sz, int ox, int oy, int oz, BlockData[] palette, short[] blocks, JsonObject markers) {}

    /** Pueblo ya construido (se guarda en config.yml, sección village). Coordenadas absolutas salvo farm y mine. */
    record Placed(String world, int cx, int cz, int ground, int radius, int blend, int[] farm, int[] shaft) {
        boolean contains(Location l) {
            if (!l.getWorld().getName().equals(world)) {
                return false;
            }
            double dx = l.getX() - cx - 0.5, dz = l.getZ() - cz - 0.5;
            boolean village = dx * dx + dz * dz <= (radius + 0.5) * (radius + 0.5) && l.getY() >= ground - 16;
            return village || inMine(l.getBlockX(), l.getBlockY(), l.getBlockZ());
        }

        boolean inFarm(int x, int z) {
            return farm != null && x >= cx + farm[0] && x <= cx + farm[2] && z >= cz + farm[1] && z <= cz + farm[3];
        }

        Mine.Box mine() {
            return shaft == null ? null : Mine.Box.of(cx + shaft[0], cz + shaft[1], ground);
        }

        boolean inMine(int x, int y, int z) {
            Mine.Box b = mine();
            return b != null && b.inShell(x, y, z);
        }
    }

    private final NetworkSurvival plugin;
    private boolean building;

    Village(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    boolean isBuilding() {
        return building;
    }

    // ------------------------------------------------------------------ lectura del mapa

    private static int varint(DataInputStream in) throws IOException {
        int value = 0;
        int shift = 0;
        while (true) {
            int b = in.readUnsignedByte();
            value |= (b & 0x7F) << shift;
            if ((b & 0x80) == 0) {
                return value;
            }
            shift += 7;
        }
    }

    static MapFile read(InputStream raw, java.util.logging.Logger logger) throws IOException {
        try (DataInputStream in = new DataInputStream(new GZIPInputStream(raw))) {
            if (in.readInt() != MAGIC) {
                throw new IOException("No es un mapa .mcnmap");
            }
            if (in.readInt() != 1) {
                throw new IOException("Versión de mapa no soportada");
            }
            int sx = in.readInt(), sy = in.readInt(), sz = in.readInt();
            int ox = in.readInt(), oy = in.readInt(), oz = in.readInt();
            int n = in.readInt();
            BlockData[] palette = new BlockData[n];
            for (int i = 0; i < n; i++) {
                String s = in.readUTF();
                try {
                    palette[i] = Bukkit.createBlockData(s);
                } catch (IllegalArgumentException e) {
                    logger.warning("Bloque desconocido en el pueblo: " + s + " (se usa piedra)");
                    palette[i] = Bukkit.createBlockData("minecraft:stone");
                }
            }
            short[] blocks = new short[sx * sy * sz];
            int pos = 0;
            while (pos < blocks.length) {
                int run = varint(in);
                short idx = (short) varint(in);
                for (int i = 0; i < run && pos < blocks.length; i++) {
                    blocks[pos++] = idx;
                }
            }
            byte[] json = in.readNBytes(in.readInt());
            JsonObject markers = JsonParser.parseString(new String(json, StandardCharsets.UTF_8)).getAsJsonObject();
            return new MapFile(sx, sy, sz, ox, oy, oz, palette, blocks, markers);
        }
    }

    // ------------------------------------------------------------------ terreno

    /** Bloques que no cuentan como suelo: árboles, plantas, nieve, agua, lava. */
    static boolean notGround(Block b) {
        return notGround(b.getType());
    }

    static boolean notGround(Material m) {
        return m.isAir() || !m.isSolid() || Tag.LOGS.isTagged(m) || Tag.LEAVES.isTagged(m)
                || m == Material.MUSHROOM_STEM || m == Material.BROWN_MUSHROOM_BLOCK || m == Material.RED_MUSHROOM_BLOCK
                || m == Material.BAMBOO || m == Material.CACTUS || m == Material.PUMPKIN || m == Material.MELON
                || m == Material.BEE_NEST || m == Material.MOSS_CARPET || m == Material.SNOW;
    }

    /** Altura del suelo natural (sin árboles ni agua) en x, z. */
    static int naturalGround(World w, int x, int z) {
        int y = w.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
        int min = w.getMinHeight();
        while (y > min && notGround(w.getBlockAt(x, y, z))) {
            y--;
        }
        return y;
    }

    static boolean isFluid(Material m) {
        return m == Material.WATER || m == Material.LAVA || m == Material.BUBBLE_COLUMN
                || m == Material.KELP || m == Material.KELP_PLANT || m == Material.SEAGRASS || m == Material.TALL_SEAGRASS;
    }

    private static List<CompletableFuture<Chunk>> loadChunks(World w, int cx, int cz, int r) {
        List<CompletableFuture<Chunk>> futures = new ArrayList<>();
        for (int x = (cx - r) >> 4; x <= (cx + r) >> 4; x++) {
            for (int z = (cz - r) >> 4; z <= (cz + r) >> 4; z++) {
                futures.add(w.getChunkAtAsync(x, z, true));
            }
        }
        return futures;
    }

    // ------------------------------------------------------------------ búsqueda del sitio

    private Set<String> goodBiomes() {
        return new HashSet<>(plugin.getConfig().getStringList("village.biomes"));
    }

    private static String key(Biome b) {
        return b.getKey().getKey();
    }

    record Site(int x, int z, double score) {}

    /**
     * Busca un sitio para el pueblo: candidatos en una rejilla alrededor del centro, ordenados por distancia,
     * cuyo bioma calculado (sin generar chunks) es bueno en el centro y en dos anillos. Después carga los chunks de
     * los mejores y mide lo plano que es y cuánta agua tiene. Se queda con el primero que cumple, o el mejor.
     */
    private void findSite(World w, int ox, int oz, int radius, Consumer<Site> result) {
        Set<String> good = goodBiomes();
        int max = plugin.getConfig().getInt("village.search-radius", 1500);
        int step = 64;
        List<int[]> candidates = new ArrayList<>();
        for (int x = -max; x <= max; x += step) {
            for (int z = -max; z <= max; z += step) {
                if (x * x + z * z <= max * max) {
                    candidates.add(new int[]{ox + x, oz + z});
                }
            }
        }
        candidates.sort(Comparator.comparingDouble(c -> Math.hypot(c[0] - ox, c[1] - oz)));
        List<int[]> ok = new ArrayList<>();
        for (int[] c : candidates) {
            if (biomeFits(w, c[0], c[1], radius, good)) {
                ok.add(c);
                if (ok.size() >= 8) {
                    break;
                }
            }
        }
        if (ok.isEmpty()) {
            plugin.getLogger().warning("No se encontró un bioma de pradera o bosque a menos de " + max
                    + " bloques: el pueblo va en el centro.");
            result.accept(new Site(ox, oz, 0));
            return;
        }
        evaluate(w, ok, 0, radius, null, result);
    }

    private static boolean biomeFits(World w, int x, int z, int radius, Set<String> good) {
        int y = w.getSeaLevel() + 4;
        if (!good.contains(key(w.getComputedBiome(x, y, z)))) {
            return false;
        }
        for (double r : new double[]{radius * 0.6, radius + 12}) {
            for (int k = 0; k < 8; k++) {
                double a = k * Math.PI / 4;
                if (!good.contains(key(w.getComputedBiome(x + (int) (Math.cos(a) * r), y, z + (int) (Math.sin(a) * r))))) {
                    return false;
                }
            }
        }
        return true;
    }

    private void evaluate(World w, List<int[]> ok, int i, int radius, Site best, Consumer<Site> result) {
        if (i >= ok.size()) {
            plugin.getLogger().info("Pueblo: ningún sitio es del todo plano, se usa el mejor.");
            result.accept(best);
            return;
        }
        int[] c = ok.get(i);
        List<CompletableFuture<Chunk>> futures = loadChunks(w, c[0], c[1], radius);
        CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).whenComplete((v, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (err != null) {
                evaluate(w, ok, i + 1, radius, best, result);
                return;
            }
            List<Integer> heights = new ArrayList<>();
            int water = 0, total = 0;
            for (int x = -radius; x <= radius; x += 5) {
                for (int z = -radius; z <= radius; z += 5) {
                    if (x * x + z * z > radius * radius) {
                        continue;
                    }
                    total++;
                    heights.add(naturalGround(w, c[0] + x, c[1] + z));
                    Block top = w.getHighestBlockAt(c[0] + x, c[1] + z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
                    if (isFluid(top.getType())) {
                        water++;
                    }
                }
            }
            heights.sort(Integer::compare);
            int spread = heights.get(heights.size() * 9 / 10) - heights.get(heights.size() / 10);
            double waterPct = water * 100.0 / Math.max(1, total);
            double dist = Math.hypot(c[0], c[1]);
            double score = spread + waterPct * 2 + dist / 300.0;
            Site site = new Site(c[0], c[1], score);
            Site newBest = best == null || score < best.score() ? site : best;
            if (spread <= plugin.getConfig().getInt("village.max-height-difference", 8) && waterPct <= 3) {
                plugin.getLogger().info("Pueblo: sitio en " + c[0] + ", " + c[1] + " (bioma "
                        + key(w.getComputedBiome(c[0], w.getSeaLevel() + 4, c[1])) + ", desnivel " + spread + ").");
                result.accept(site);
            } else {
                evaluate(w, ok, i + 1, radius, newBest, result);
            }
        }));
    }

    // ------------------------------------------------------------------ construcción
    //
    // Fases: backup -> paste -> columns -> mine -> markers. Cada fase guarda su avance en config.yml
    // (village.progress) cada pocos segundos. Todas las fases se pueden repetir sin duplicar nada (escriben
    // bloques en posiciones fijas y las alturas del terreno se miden sobre la copia original), así que si el
    // servidor se apaga a medias, al arrancar se continúa desde el último punto guardado.
    // Si algo falla, o un admin cancela, se pega de vuelta la copia y el terreno queda como estaba.

    static final String PROGRESS = "village.progress";
    private static final List<String> PHASES = List.of("backup", "paste", "columns", "mine", "markers");

    private boolean cancelRequested;
    private BukkitTask task;
    private List<Chunk> tickets = List.of();
    private long lastSave;

    /** Hay una construcción a medias guardada (el servidor se apagó mientras se construía). */
    boolean hasPendingBuild() {
        return plugin.getConfig().isString(PROGRESS + ".phase");
    }

    private void checkpoint(String phase, int index, boolean force) {
        plugin.getConfig().set(PROGRESS + ".phase", phase);
        plugin.getConfig().set(PROGRESS + ".index", index);
        long now = System.currentTimeMillis();
        if (force || now - lastSave > 5000) {
            lastSave = now;
            plugin.saveConfig();
        }
    }

    private void clearProgress() {
        plugin.getConfig().set(PROGRESS, null);
        plugin.saveConfig();
    }

    /** Granja comunal según el mapa del pueblo (x1, z1, x2, z2 relativos a la fuente), o null. */
    int[] mapFarm() {
        MapFile m = readMap();
        if (m == null || !m.markers().has("farm")) {
            return null;
        }
        JsonArray f = m.markers().getAsJsonArray("farm");
        return new int[]{f.get(0).getAsInt(), f.get(1).getAsInt(), f.get(2).getAsInt(), f.get(3).getAsInt()};
    }

    private MapFile readMap() {
        try (InputStream in = plugin.getResource("map/village.mcnmap")) {
            if (in == null) {
                throw new IOException("falta map/village.mcnmap en el plugin");
            }
            return read(in, plugin.getLogger());
        } catch (IOException e) {
            plugin.getLogger().severe("No se pudo leer el pueblo: " + e.getMessage());
            return null;
        }
    }

    void build(World w, CommandSender who, Runnable done) {
        if (building) {
            plugin.send(who, "village-busy");
            return;
        }
        MapFile map = readMap();
        if (map == null) {
            return;
        }
        building = true;
        cancelRequested = false;
        plugin.send(who, "village-start");
        int radius = map.markers().get("radius").getAsInt();
        if (plugin.getConfig().getBoolean("village.center-chosen", false)
                || !plugin.getConfig().getBoolean("village.find-biome", true)) {
            begin(w, map, plugin.getConfig().getInt("village.center-x"), plugin.getConfig().getInt("village.center-z"), who, done, "backup", 0);
            return;
        }
        plugin.send(who, "village-searching");
        findSite(w, plugin.getConfig().getInt("village.center-x"), plugin.getConfig().getInt("village.center-z"), radius, site -> {
            if (cancelRequested) {
                stopped(who, "village-cancelled");
                return;
            }
            plugin.getConfig().set("village.center-x", site.x());
            plugin.getConfig().set("village.center-z", site.z());
            plugin.getConfig().set("village.center-chosen", true);
            plugin.saveConfig();
            begin(w, map, site.x(), site.z(), who, done, "backup", 0);
        });
    }

    /** Continúa una construcción interrumpida (lo llama el plugin al arrancar). */
    void resume(CommandSender who) {
        if (building) {
            return;
        }
        FileConfiguration c = plugin.getConfig();
        String phase = c.getString(PROGRESS + ".phase", "backup");
        World w = Bukkit.getWorld(c.getString(PROGRESS + ".world", ""));
        MapFile map = readMap();
        if (w == null || map == null || !PHASES.contains(phase)) {
            plugin.getLogger().severe("No se puede continuar el pueblo a medias (mundo o mapa no encontrado). "
                    + "Usa /networksurvival pueblo restaurar o pueblo confirmar.");
            return;
        }
        building = true;
        cancelRequested = false;
        plugin.send(who, "village-resuming", "phase", phase);
        begin(w, map, c.getInt(PROGRESS + ".cx"), c.getInt(PROGRESS + ".cz"), who, () -> { }, phase, c.getInt(PROGRESS + ".index", 0));
    }

    /** /networksurvival pueblo cancelar: se detiene en el siguiente tick y deja el terreno como estaba. */
    boolean requestCancel() {
        if (!building) {
            return false;
        }
        cancelRequested = true;
        return true;
    }

    private void begin(World w, MapFile map, int cx, int cz, CommandSender who, Runnable done, String fromPhase, int fromIndex) {
        int blend = map.markers().get("blend").getAsInt();
        plugin.getConfig().set(PROGRESS + ".world", w.getName());
        plugin.getConfig().set(PROGRESS + ".cx", cx);
        plugin.getConfig().set(PROGRESS + ".cz", cz);
        checkpoint(fromPhase, fromIndex, true);
        List<CompletableFuture<Chunk>> futures = loadChunks(w, cx, cz, blend + 2);
        CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).whenComplete((v, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (err != null) {
                plugin.getLogger().severe("No se pudieron cargar los chunks del pueblo: " + err);
                stopped(who, "village-failed");
                return;
            }
            tickets = futures.stream().map(CompletableFuture::join).toList();
            tickets.forEach(c -> c.addPluginChunkTicket(plugin));
            File file = VillageBackup.file(plugin.getDataFolder(), cx, cz);
            if (file.exists()) {
                Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                    try {
                        VillageBackup b = VillageBackup.read(file);
                        Bukkit.getScheduler().runTask(plugin, () -> afterBackup(w, map, cx, cz, b, who, done, fromPhase, fromIndex));
                    } catch (IOException e) {
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            plugin.getLogger().severe("La copia del terreno está dañada (" + file + "): " + e.getMessage());
                            stopped(who, "village-no-backup");
                        });
                    }
                });
                return;
            }
            if (!"backup".equals(fromPhase)) {
                // el mundo ya se tocó y no hay copia: no se puede medir el terreno original con seguridad
                plugin.getLogger().severe("Falta la copia del terreno " + file + ": no se continúa para no deformar el pueblo.");
                stopped(who, "village-no-backup");
                return;
            }
            plugin.send(who, "village-backup");
            VillageBackup.capture(plugin, w, cx, cz, blend, file, () -> cancelRequested,
                    b -> {
                        plugin.getLogger().info("Pueblo: copia del terreno original guardada en " + file.getName() + ".");
                        afterBackup(w, map, cx, cz, b, who, done, "paste", 0);
                    },
                    t -> {
                        if (!(t instanceof java.util.concurrent.CancellationException)) {
                            plugin.getLogger().log(java.util.logging.Level.SEVERE, "No se pudo copiar el terreno", t);
                        }
                        // todavía no se tocó ningún bloque: no hace falta deshacer
                        stopped(who, t instanceof java.util.concurrent.CancellationException ? "village-cancelled" : "village-failed");
                    });
        }));
    }

    private void afterBackup(World w, MapFile map, int cx, int cz, VillageBackup bk, CommandSender who, Runnable done,
                             String fromPhase, int fromIndex) {
        JsonObject m = map.markers();
        int nominal = m.get("ground").getAsInt();
        int radius = m.get("radius").getAsInt();
        int blend = m.get("blend").getAsInt();
        // altura: mediana del suelo natural (medido en la copia original) dentro del pueblo, sin bajar del mar
        List<Integer> samples = new ArrayList<>();
        for (int x = -radius; x <= radius; x += 4) {
            for (int z = -radius; z <= radius; z += 4) {
                if (x * x + z * z <= radius * radius) {
                    samples.add(bk.naturalGround(cx + x, cz + z));
                }
            }
        }
        samples.sort(Integer::compare);
        int median = samples.get(samples.size() / 2);
        int ground = Math.max(w.getSeaLevel() + 1, Math.min(w.getMaxHeight() - 80, median));
        int dy = ground - nominal;
        Biome biome = biomeFor(w, cx, cz);
        // anillo: alturas y suelo originales
        int size = 2 * blend + 1;
        int[] ringGround = new int[size * size];
        int[] ringTop = new int[size * size];
        Material[] ringSoil = new Material[size * size];
        for (int x = -blend; x <= blend; x++) {
            for (int z = -blend; z <= blend; z++) {
                double d = Math.hypot(x, z);
                int i = (x + blend) * size + (z + blend);
                if (d > radius && d <= blend) {
                    int g = bk.naturalGround(cx + x, cz + z);
                    ringGround[i] = g;
                    ringTop[i] = bk.surface(cx + x, cz + z);
                    ringSoil[i] = bk.type(cx + x, g, cz + z);
                }
            }
        }
        plugin.getLogger().info("Pueblo: suelo en y=" + ground + " (mediana del terreno " + median + "), bioma "
                + (biome == null ? "sin cambiar" : key(biome)) + ", fase " + fromPhase + ".");
        int[] shaft = null;
        if (m.has("mine") && m.getAsJsonObject("mine").has("shaft")) {
            JsonArray s = m.getAsJsonObject("mine").getAsJsonArray("shaft");
            shaft = new int[]{s.get(0).getAsInt(), s.get(1).getAsInt()};
        }
        int[] farm = null;
        if (m.has("farm")) {
            JsonArray f = m.getAsJsonArray("farm");
            farm = new int[]{f.get(0).getAsInt(), f.get(1).getAsInt(), f.get(2).getAsInt(), f.get(3).getAsInt()};
        }
        Placed placed = new Placed(w.getName(), cx, cz, ground, radius, blend, farm, shaft);
        int start = PHASES.indexOf(fromPhase);
        Runnable finish = () -> {
            checkpoint("markers", 0, true);
            tickets.forEach(c -> c.removePluginChunkTicket(plugin));
            tickets = List.of();
            cleanEntities(w, placed);
            spawnMarkers(w, m, cx, cz, dy, placed);
            JsonArray s = m.getAsJsonArray("spawn");
            Location spawn = new Location(w, cx + s.get(0).getAsDouble(), s.get(1).getAsDouble() + dy,
                    cz + s.get(2).getAsDouble(), s.get(3).getAsFloat(), s.size() > 4 ? s.get(4).getAsFloat() : 0f);
            building = false;
            task = null;
            plugin.getConfig().set(PROGRESS, null);
            plugin.villageBuilt(placed, spawn, biome);   // guarda config.yml
            plugin.send(who, "village-done");
            done.run();
        };
        Runnable mine = () -> {
            if (cancelRequested) {
                rollback(w, bk, placed, who, "village-cancelled");
                return;
            }
            Mine.Box box = placed.mine();
            if (box == null || start > PHASES.indexOf("mine")) {
                finish.run();
                return;
            }
            checkpoint("mine", 0, true);
            plugin.mine().construct(w, box, () -> {
                if (cancelRequested) {
                    rollback(w, bk, placed, who, "village-cancelled");
                } else {
                    finish.run();
                }
            });
        };
        Runnable columns = () -> {
            if (start > PHASES.indexOf("columns")) {
                mine.run();
                return;
            }
            fixColumns(w, map, bk, placed, cx, cz, ground, radius, blend, biome, ringGround, ringTop, ringSoil,
                    "columns".equals(fromPhase) ? fromIndex : 0, who, mine);
        };
        if (start > PHASES.indexOf("paste")) {
            columns.run();
        } else {
            paste(w, map, bk, placed, cx, cz, dy, "paste".equals(fromPhase) ? fromIndex : 0, who, columns);
        }
    }

    /** Envuelve cada tick: si hay que cancelar o algo falla, se detiene y se deshace. */
    private abstract class Step extends BukkitRunnable {
        final World w;
        final VillageBackup bk;
        final Placed placed;
        final CommandSender who;

        Step(World w, VillageBackup bk, Placed placed, CommandSender who) {
            this.w = w;
            this.bk = bk;
            this.placed = placed;
            this.who = who;
        }

        abstract boolean tick();   // true = terminó

        abstract void next();

        @Override
        public final void run() {
            if (cancelRequested) {
                cancel();
                rollback(w, bk, placed, who, "village-cancelled");
                return;
            }
            boolean finished;
            try {
                finished = tick();
            } catch (Throwable t) {
                cancel();
                plugin.getLogger().log(java.util.logging.Level.SEVERE, "Error construyendo el pueblo: se deshace", t);
                rollback(w, bk, placed, who, "village-failed");
                return;
            }
            if (finished) {
                cancel();
                next();
            }
        }
    }

    private Biome biomeFor(World w, int cx, int cz) {
        String saved = plugin.getConfig().getString("village.biome", "");
        Biome b = null;
        if (!saved.isEmpty()) {
            b = Registry.BIOME.get(NamespacedKey.minecraft(saved));
        }
        if (b == null) {
            Biome here = w.getComputedBiome(cx, w.getSeaLevel() + 4, cz);
            if (goodBiomes().contains(key(here))) {
                b = here;
            }
        }
        return b;
    }

    private void paste(World w, MapFile map, VillageBackup bk, Placed placed, int cx, int cz, int dy, int from,
                       CommandSender who, Runnable next) {
        Material keep = Material.STRUCTURE_VOID;
        int total = map.blocks().length;
        task = new Step(w, bk, placed, who) {
            int pos = Math.max(0, Math.min(from, total));
            int lastTenth = -1;

            @Override
            boolean tick() {
                long deadline = System.nanoTime() + 30_000_000L;
                while (pos < total) {
                    int idx = pos++;
                    BlockData data = map.palette()[map.blocks()[idx]];
                    if (data.getMaterial() == keep) {
                        continue;
                    }
                    int x = idx % map.sx();
                    int rest = idx / map.sx();
                    int z = rest % map.sz();
                    int y = rest / map.sz();
                    Block b = w.getBlockAt(cx + map.ox() + x, map.oy() + y + dy, cz + map.oz() + z);
                    if (!data.getMaterial().isAir() || !b.getType().isAir()) {
                        b.setBlockData(data, false);
                    }
                    if ((pos & 1023) == 0 && System.nanoTime() > deadline) {
                        break;
                    }
                }
                checkpoint("paste", pos, false);
                int tenth = (int) (pos * 10L / total);
                if (tenth != lastTenth) {
                    lastTenth = tenth;
                    plugin.send(who, "village-progress", "percent", String.valueOf(tenth * 8));
                }
                return pos >= total;
            }

            @Override
            void next() {
                next.run();
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    /** Suelo natural que se puede usar como superficie del anillo (si no, pasto). */
    private static boolean usableSoil(Material m) {
        return m != null && m.isSolid() && m.isOccluding() && !Tag.LOGS.isTagged(m) && !Tag.LEAVES.isTagged(m)
                && m != Material.FARMLAND && m != Material.DIRT_PATH && !m.hasGravity();
    }

    /** Relleno bajo el pueblo, limpieza encima, anillo suavizado, plantas del lugar y bioma. */
    private void fixColumns(World w, MapFile map, VillageBackup bk, Placed placed, int cx, int cz, int ground, int radius,
                            int blend, Biome biome, int[] ringGround, int[] ringTop, Material[] ringSoil, int from,
                            CommandSender who, Runnable next) {
        int size = 2 * blend + 1;
        int bottom = map.oy() + (ground - map.markers().get("ground").getAsInt());
        int top = bottom + map.sy();
        BlockData air = Material.AIR.createBlockData();
        BlockData dirt = Material.DIRT.createBlockData();
        BlockData stone = Material.STONE.createBlockData();
        Material[] plants = {Material.SHORT_GRASS, Material.SHORT_GRASS, Material.SHORT_GRASS, Material.FERN,
                Material.DANDELION, Material.POPPY, Material.OXEYE_DAISY, Material.CORNFLOWER};
        checkpoint("columns", from, true);
        task = new Step(w, bk, placed, who) {
            int i = Math.max(0, from);

            @Override
            boolean tick() {
                long deadline = System.nanoTime() + 30_000_000L;
                while (i < size * size && System.nanoTime() < deadline) {
                    int x = i / size - blend, z = i % size - blend;
                    int idx = i++;
                    double d = Math.hypot(x, z);
                    int wx = cx + x, wz = cz + z;
                    if (d > blend) {
                        continue;
                    }
                    if (biome != null) {
                        for (int y = ground - 48; y <= ground + 48; y += 4) {
                            w.setBiome(wx, y, wz, biome);
                        }
                    }
                    if (d <= radius) {
                        // debajo: tapar cuevas y agua hasta 40 bloques para que el pueblo no flote
                        for (int y = bottom - 1, n = 0; y > w.getMinHeight() && n < 40; y--, n++) {
                            Block b = w.getBlockAt(wx, y, wz);
                            if (!b.getType().isAir() && !isFluid(b.getType())) {
                                break;
                            }
                            b.setBlockData(stone, false);
                        }
                        // encima: quitar montañas y árboles que sobresalgan del mapa
                        int hi = w.getHighestBlockYAt(wx, wz, HeightMap.WORLD_SURFACE);
                        for (int y = top; y <= hi; y++) {
                            w.getBlockAt(wx, y, wz).setBlockData(air, false);
                        }
                        continue;
                    }
                    // anillo: altura que va del suelo del pueblo al terreno natural, con el suelo de ese lugar
                    double t = (d - radius) / (blend - radius);
                    t = t * t * (3 - 2 * t);
                    int natural = ringGround[idx];
                    int h = (int) Math.round(ground * (1 - t) + natural * t);
                    Material soil = usableSoil(ringSoil[idx]) ? ringSoil[idx] : Material.GRASS_BLOCK;
                    BlockData surface = soil.createBlockData();
                    boolean changed = false;
                    if (h < natural) {
                        for (int y = Math.max(ringTop[idx], natural); y > h; y--) {
                            Block b = w.getBlockAt(wx, y, wz);
                            if (!isFluid(b.getType())) {
                                b.setBlockData(air, false);
                            }
                        }
                        w.getBlockAt(wx, h, wz).setBlockData(surface, false);
                        changed = true;
                    } else if (h > natural) {
                        for (int y = natural + 1; y <= h; y++) {
                            w.getBlockAt(wx, y, wz).setBlockData(y == h ? surface : (h - y <= 3 ? dirt : stone), false);
                        }
                        for (int y = h + 1; y <= h + 2; y++) {
                            Block b = w.getBlockAt(wx, y, wz);
                            if (!b.getType().isAir() && !isFluid(b.getType()) && !Tag.LOGS.isTagged(b.getType())) {
                                b.setBlockData(air, false);
                            }
                        }
                        changed = true;
                    }
                    // plantas como las de alrededor sobre el suelo nuevo (misma semilla por columna: al reanudar
                    // sale lo mismo)
                    Random rnd = new Random((cx * 31L + cz) * 1_000_003L + idx);
                    if (changed && soil == Material.GRASS_BLOCK && rnd.nextDouble() < 0.28) {
                        Block above = w.getBlockAt(wx, h + 1, wz);
                        if (above.getType().isAir()) {
                            above.setType(plants[rnd.nextInt(plants.length)], false);
                        }
                    }
                }
                checkpoint("columns", i, false);
                return i >= size * size;
            }

            @Override
            void next() {
                int c1x = (cx - blend) >> 4, c2x = (cx + blend) >> 4, c1z = (cz - blend) >> 4, c2z = (cz + blend) >> 4;
                for (int a = c1x; a <= c2x; a++) {
                    for (int b = c1z; b <= c2z; b++) {
                        w.refreshChunk(a, b);
                    }
                }
                next.run();
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    // ------------------------------------------------------------------ deshacer

    /** Se detuvo antes de tocar bloques: solo limpia el estado. */
    private void stopped(CommandSender who, String key) {
        tickets.forEach(c -> c.removePluginChunkTicket(plugin));
        tickets = List.of();
        building = false;
        cancelRequested = false;
        task = null;
        clearProgress();
        plugin.send(who, key);
    }

    /** Deja el terreno como estaba antes del pueblo, con la copia original. */
    private void rollback(World w, VillageBackup bk, Placed placed, CommandSender who, String reason) {
        plugin.send(who, reason);
        plugin.send(who, "village-restoring");
        plugin.mine().stop();
        removeMarkers(w, placed);
        task = bk.restore(plugin, w, pct -> plugin.send(who, "village-progress", "percent", String.valueOf(pct)), () -> {
            tickets.forEach(c -> c.removePluginChunkTicket(plugin));
            tickets = List.of();
            building = false;
            cancelRequested = false;
            task = null;
            plugin.getConfig().set(PROGRESS, null);
            Location safe = new Location(w, placed.cx() + 0.5, VillageBackup.liveSurface(w, placed.cx(), placed.cz()), placed.cz() + 0.5);
            plugin.villageRemoved(safe);   // guarda config.yml: built=false, auto-build=false
            plugin.send(who, "village-restored");
        });
    }

    /** /networksurvival pueblo restaurar confirmar: quita el pueblo construido y deja el terreno original. */
    void restore(CommandSender who) {
        if (building) {
            plugin.send(who, "village-busy");
            return;
        }
        Placed p = plugin.placedVillage();
        World w = p == null ? null : Bukkit.getWorld(p.world());
        if (w == null) {
            plugin.send(who, "village-not-built");
            return;
        }
        File file = VillageBackup.file(plugin.getDataFolder(), p.cx(), p.cz());
        if (!file.exists()) {
            plugin.send(who, "village-no-backup");
            return;
        }
        building = true;
        cancelRequested = false;
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                VillageBackup bk = VillageBackup.read(file);
                Bukkit.getScheduler().runTask(plugin, () -> {
                    List<CompletableFuture<Chunk>> futures = loadChunks(w, p.cx(), p.cz(), p.blend() + 2);
                    CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).whenComplete((v, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
                        if (err != null) {
                            stopped(who, "village-failed");
                            return;
                        }
                        tickets = futures.stream().map(CompletableFuture::join).toList();
                        tickets.forEach(c -> c.addPluginChunkTicket(plugin));
                        rollback(w, bk, p, who, "village-restore-start");
                    }));
                });
            } catch (IOException e) {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    building = false;
                    plugin.getLogger().severe("Copia del terreno dañada: " + e.getMessage());
                    plugin.send(who, "village-no-backup");
                });
            }
        });
    }

    /** Al apagar el servidor: el avance ya está guardado; se continúa al arrancar. */
    void shutdown() {
        if (task != null) {
            task.cancel();
        }
        if (building) {
            plugin.saveConfig();
            plugin.getLogger().warning("El pueblo se estaba construyendo: se continuará al arrancar de nuevo.");
        }
    }

    // ------------------------------------------------------------------ entidades

    /** Quita objetos tirados, bloques cayendo, monstruos y animales atrapados dentro de bloques. */
    private void cleanEntities(World w, Placed p) {
        int removed = 0;
        for (Entity e : w.getNearbyEntities(new Location(w, p.cx(), p.ground(), p.cz()), p.radius() + 2, 80, p.radius() + 2)) {
            if (e instanceof org.bukkit.entity.Player || e.getScoreboardTags().contains(TAG)) {
                continue;
            }
            boolean junk = e instanceof org.bukkit.entity.Item || e instanceof org.bukkit.entity.ExperienceOrb
                    || e instanceof org.bukkit.entity.FallingBlock;
            boolean stuck = e instanceof org.bukkit.entity.LivingEntity le && le.getEyeLocation().getBlock().getType().isOccluding();
            if ((junk || stuck || e instanceof org.bukkit.entity.Enemy) && p.contains(e.getLocation())) {
                e.remove();
                removed++;
            }
        }
        if (removed > 0) {
            plugin.getLogger().info("Pueblo: se quitaron " + removed + " entidades sueltas o atrapadas.");
        }
    }

    /** Quita carteles y personajes del pueblo (todos llevan la etiqueta mcn_village). */
    void removeMarkers(World w, Placed p) {
        for (Entity e : w.getNearbyEntities(new Location(w, p.cx(), p.ground(), p.cz()), p.blend() + 4, 96, p.blend() + 4)) {
            if (e.getScoreboardTags().contains(TAG)) {
                e.remove();
            }
        }
    }

    static Component lines(List<String> lines) {
        Component text = Component.empty();
        for (int i = 0; i < lines.size(); i++) {
            text = text.append(MM.deserialize(lines.get(i)));
            if (i < lines.size() - 1) {
                text = text.append(Component.newline());
            }
        }
        return text;
    }

    static TextDisplay hologram(Location l, List<String> lines) {
        Component text = lines(lines);
        return l.getWorld().spawn(l, TextDisplay.class, d -> {
            d.text(text);
            d.setBillboard(Display.Billboard.CENTER);
            d.setShadowed(true);
            d.setPersistent(true);
            d.setViewRange(0.6f);
            d.addScoreboardTag(TAG);
        });
    }

    private void spawnMarkers(World w, JsonObject m, int cx, int cz, int dy, Placed p) {
        removeMarkers(w, p);
        if (m.has("holograms")) {
            for (JsonElement el : m.getAsJsonArray("holograms")) {
                JsonObject o = el.getAsJsonObject();
                JsonArray pos = o.getAsJsonArray("pos");
                List<String> lines = new ArrayList<>();
                o.getAsJsonArray("lines").forEach(x -> lines.add(x.getAsString()));
                boolean board = o.has("id") && "anuncios".equals(o.get("id").getAsString());
                TextDisplay d = hologram(new Location(w, cx + pos.get(0).getAsDouble(), pos.get(1).getAsDouble() + dy,
                        cz + pos.get(2).getAsDouble()), board ? announcements(lines) : lines);
                if (board) {
                    d.addScoreboardTag(BOARD_TAG);
                }
                if (o.has("id") && "ranking".equals(o.get("id").getAsString())) {
                    d.addScoreboardTag(Fun.RANKING_TAG);
                }
            }
        }
        if (m.has("npcs")) {
            for (JsonElement el : m.getAsJsonArray("npcs")) {
                JsonObject o = el.getAsJsonObject();
                JsonArray pos = o.getAsJsonArray("pos");
                Location l = new Location(w, cx + pos.get(0).getAsDouble(), pos.get(1).getAsDouble() + dy,
                        cz + pos.get(2).getAsDouble(), pos.get(3).getAsFloat(), 0f);
                if ("shop".equals(o.get("type").getAsString())) {
                    w.spawn(l, Villager.class, v -> {
                        v.customName(MM.deserialize("<green><bold>Comerciante</bold></green>"));
                        v.setCustomNameVisible(true);
                        v.setProfession(Villager.Profession.TOOLSMITH);
                        v.setVillagerLevel(5);
                        v.setRecipes(java.util.List.of());   // sin tratos (abre la tienda)
                        v.setAI(false);
                        v.setSilent(true);
                        v.setInvulnerable(true);
                        v.setCollidable(false);
                        v.setRemoveWhenFarAway(false);
                        v.setPersistent(true);
                        v.addScoreboardTag(TAG);
                        v.addScoreboardTag(Shop.NPC_TAG);
                    });
                }
            }
        }
    }

    static final String BOARD_TAG = "mcn_anuncios";

    /** Título del tablón (las dos líneas del mapa) más los anuncios de village.announcements. */
    private List<String> announcements(List<String> base) {
        List<String> news = plugin.getConfig().getStringList("village.announcements");
        if (news.isEmpty()) {
            return base;
        }
        List<String> out = new ArrayList<>();
        out.add(base.getFirst());
        out.addAll(news.subList(0, Math.min(6, news.size())));
        return out;
    }

    /** /networksurvival reload: actualiza el texto del tablón de anuncios sin reconstruir nada. */
    void refreshBoard(Placed p) {
        World w = p == null ? null : Bukkit.getWorld(p.world());
        if (w == null) {
            return;
        }
        MapFile map = readMap();
        if (map == null || !map.markers().has("holograms")) {
            return;
        }
        for (JsonElement el : map.markers().getAsJsonArray("holograms")) {
            JsonObject o = el.getAsJsonObject();
            if (!o.has("id") || !"anuncios".equals(o.get("id").getAsString())) {
                continue;
            }
            List<String> lines = new ArrayList<>();
            o.getAsJsonArray("lines").forEach(x -> lines.add(x.getAsString()));
            Component text = lines(announcements(lines));
            for (Entity e : w.getNearbyEntities(new Location(w, p.cx(), p.ground(), p.cz()), p.radius() + 2, 40, p.radius() + 2)) {
                if (e instanceof TextDisplay d && e.getScoreboardTags().contains(BOARD_TAG)) {
                    d.text(text);
                }
            }
        }
    }

    /**
     * Puntos de vista para revisar el pueblo con capturas reales (/networksurvival pueblo vista 1-5):
     * 1 isométrica, 2 frontal (desde el sur), 3 lateral (desde el este), 4 cenital, 5 el spawn.
     */
    static Location view(World w, Placed p, int n, Location spawn) {
        int cx = p.cx(), cz = p.cz(), g = p.ground();
        Location l = switch (n) {
            case 1 -> new Location(w, cx + 62.5, g + 48, cz + 62.5);
            case 2 -> new Location(w, cx + 0.5, g + 14, cz + 78.5);
            case 3 -> new Location(w, cx + 78.5, g + 14, cz + 0.5);
            case 4 -> new Location(w, cx + 0.5, g + 115, cz + 0.5);
            default -> spawn.clone();
        };
        if (n >= 1 && n <= 3) {
            l.setDirection(new Location(w, cx + 0.5, g + 4, cz + 0.5).toVector().subtract(l.toVector()));
        } else if (n == 4) {
            l.setYaw(180f);
            l.setPitch(90f);
        }
        return l;
    }

    static int[] parseInts(List<Integer> list, int size) {
        return list == null || list.size() != size ? null : list.stream().mapToInt(Integer::intValue).toArray();
    }
}
