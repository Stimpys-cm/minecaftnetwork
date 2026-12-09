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
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.TextDisplay;
import org.bukkit.scheduler.BukkitRunnable;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.zip.GZIPInputStream;

/**
 * Pueblo inicial (spawn) del Survival: lee map/village.mcnmap (generado por tools/survivalgen) y lo coloca
 * en el centro del mundo, a la altura del terreno real.
 * <ol>
 *   <li>Carga los chunks sin bloquear el servidor y mide la altura del terreno natural.</li>
 *   <li>Pega el mapa poco a poco (~30 ms por tick). structure_void = "no tocar".</li>
 *   <li>Rellena huecos bajo el pueblo, limpia lo que sobresale encima y suaviza un anillo hacia el terreno.</li>
 *   <li>Pone los carteles flotantes y fija el spawn.</li>
 * </ol>
 */
@SuppressWarnings("deprecation")
final class Village {

    static final String HOLO_TAG = "mcn_village";
    private static final int MAGIC = 0x4D434E4D;
    private static final MiniMessage MM = MiniMessage.miniMessage();

    record MapFile(int sx, int sy, int sz, int ox, int oy, int oz, BlockData[] palette, short[] blocks, JsonObject markers) {}

    /** Datos del pueblo ya construido (se guardan en config.yml, sección village). */
    record Placed(String world, int cx, int cz, int ground, int radius, int[] farm) {
        boolean contains(Location l) {
            if (!l.getWorld().getName().equals(world)) {
                return false;
            }
            double dx = l.getX() - cx - 0.5, dz = l.getZ() - cz - 0.5;
            return dx * dx + dz * dz <= (radius + 0.5) * (radius + 0.5) && l.getY() >= ground - 16;
        }

        /** Radio que tocó la construcción (pueblo + anillo suavizado). */
        int blendRadius() {
            return radius + 14;
        }

        boolean inFarm(int x, int z) {
            return farm != null && x >= cx + farm[0] && x <= cx + farm[2] && z >= cz + farm[1] && z <= cz + farm[3];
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
    private static boolean notGround(Block b) {
        Material m = b.getType();
        return m.isAir() || !m.isSolid() || Tag.LOGS.isTagged(m) || Tag.LEAVES.isTagged(m)
                || m == Material.MUSHROOM_STEM || m == Material.BROWN_MUSHROOM_BLOCK || m == Material.RED_MUSHROOM_BLOCK
                || m == Material.BAMBOO || m == Material.CACTUS || m == Material.PUMPKIN || m == Material.MELON
                || m == Material.BEE_NEST || m == Material.MOSS_CARPET || m == Material.SNOW;
    }

    /** Altura del suelo natural (sin árboles ni agua) en x, z. */
    private static int naturalGround(World w, int x, int z) {
        int y = w.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
        int min = w.getMinHeight();
        while (y > min && notGround(w.getBlockAt(x, y, z))) {
            y--;
        }
        return y;
    }

    private static boolean isFluid(Material m) {
        return m == Material.WATER || m == Material.LAVA || m == Material.BUBBLE_COLUMN
                || m == Material.KELP || m == Material.KELP_PLANT || m == Material.SEAGRASS || m == Material.TALL_SEAGRASS;
    }

    // ------------------------------------------------------------------ construcción

    void build(World w, CommandSender who, Runnable done) {
        if (building) {
            plugin.send(who, "village-busy");
            return;
        }
        MapFile map;
        try (InputStream in = plugin.getResource("map/village.mcnmap")) {
            if (in == null) {
                throw new IOException("falta map/village.mcnmap en el plugin");
            }
            map = read(in, plugin.getLogger());
        } catch (IOException e) {
            plugin.getLogger().severe("No se pudo leer el pueblo: " + e.getMessage());
            return;
        }
        building = true;
        int cx = plugin.getConfig().getInt("village.center-x", 0);
        int cz = plugin.getConfig().getInt("village.center-z", 0);
        JsonObject m = map.markers();
        int nominal = m.get("ground").getAsInt();
        int radius = m.get("radius").getAsInt();
        int blend = m.get("blend").getAsInt();

        // 1. cargar los chunks sin congelar el servidor y retenerlos mientras se construye
        List<CompletableFuture<Chunk>> futures = new ArrayList<>();
        for (int x = (cx - blend - 2) >> 4; x <= (cx + blend + 2) >> 4; x++) {
            for (int z = (cz - blend - 2) >> 4; z <= (cz + blend + 2) >> 4; z++) {
                futures.add(w.getChunkAtAsync(x, z, true));
            }
        }
        plugin.send(who, "village-start");
        CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).whenComplete((v, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (err != null) {
                building = false;
                plugin.getLogger().severe("No se pudieron cargar los chunks del pueblo: " + err);
                return;
            }
            List<Chunk> chunks = futures.stream().map(CompletableFuture::join).toList();
            chunks.forEach(c -> c.addPluginChunkTicket(plugin));

            // 2. altura: mediana del suelo natural dentro del pueblo, sin bajar del nivel del mar
            List<Integer> samples = new ArrayList<>();
            for (int x = -radius; x <= radius; x += 4) {
                for (int z = -radius; z <= radius; z += 4) {
                    if (x * x + z * z <= radius * radius) {
                        samples.add(naturalGround(w, cx + x, cz + z));
                    }
                }
            }
            samples.sort(Integer::compare);
            int median = samples.get(samples.size() / 2);
            int ground = Math.max(w.getSeaLevel() + 1, Math.min(w.getMaxHeight() - 80, median));
            int dy = ground - nominal;

            // alturas originales del anillo (antes de tocar nada)
            int size = 2 * blend + 1;
            int[] ringGround = new int[size * size];
            int[] ringTop = new int[size * size];
            for (int x = -blend; x <= blend; x++) {
                for (int z = -blend; z <= blend; z++) {
                    double d = Math.hypot(x, z);
                    int i = (x + blend) * size + (z + blend);
                    if (d > radius && d <= blend) {
                        ringGround[i] = naturalGround(w, cx + x, cz + z);
                        ringTop[i] = w.getHighestBlockYAt(cx + x, cz + z, HeightMap.WORLD_SURFACE);
                    }
                }
            }
            plugin.getLogger().info("Pueblo: suelo en y=" + ground + " (mediana del terreno " + median + ").");
            paste(w, map, cx, cz, dy, who, () -> fixColumns(w, map, cx, cz, ground, radius, blend, ringGround, ringTop, who, () -> {
                chunks.forEach(c -> c.removePluginChunkTicket(plugin));
                int[] farm = null;
                if (m.has("farm")) {
                    JsonArray f = m.getAsJsonArray("farm");
                    farm = new int[]{f.get(0).getAsInt(), f.get(1).getAsInt(), f.get(2).getAsInt(), f.get(3).getAsInt()};
                }
                Placed placed = new Placed(w.getName(), cx, cz, ground, radius, farm);
                cleanEntities(w, placed);
                spawnHolograms(w, m, cx, cz, dy, placed);
                JsonArray s = m.getAsJsonArray("spawn");
                Location spawn = new Location(w, cx + s.get(0).getAsDouble(), s.get(1).getAsDouble() + dy, cz + s.get(2).getAsDouble(),
                        s.get(3).getAsFloat(), s.size() > 4 ? s.get(4).getAsFloat() : 0f);
                building = false;
                plugin.villageBuilt(placed, spawn);
                plugin.send(who, "village-done");
                done.run();
            }));
        }));
    }

    private void paste(World w, MapFile map, int cx, int cz, int dy, CommandSender who, Runnable next) {
        Material keep = Material.STRUCTURE_VOID;
        new BukkitRunnable() {
            int pos = 0;
            int lastTenth = -1;
            final int total = map.blocks().length;

            @Override
            public void run() {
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
                int tenth = (int) (pos * 10L / total);
                if (tenth != lastTenth) {
                    lastTenth = tenth;
                    plugin.send(who, "village-progress", "percent", String.valueOf(tenth * 9));
                }
                if (pos >= total) {
                    cancel();
                    next.run();
                }
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    /** Relleno bajo el pueblo, limpieza encima y anillo suavizado hacia el terreno natural. */
    private void fixColumns(World w, MapFile map, int cx, int cz, int ground, int radius, int blend,
                            int[] ringGround, int[] ringTop, CommandSender who, Runnable next) {
        int size = 2 * blend + 1;
        int bottom = map.oy() + (ground - map.markers().get("ground").getAsInt());
        int top = bottom + map.sy();
        BlockData air = Material.AIR.createBlockData();
        BlockData grass = Material.GRASS_BLOCK.createBlockData();
        BlockData dirt = Material.DIRT.createBlockData();
        BlockData stone = Material.STONE.createBlockData();
        new BukkitRunnable() {
            int i = 0;

            @Override
            public void run() {
                long deadline = System.nanoTime() + 30_000_000L;
                while (i < size * size && System.nanoTime() < deadline) {
                    int x = i / size - blend, z = i % size - blend;
                    int idx = i++;
                    double d = Math.hypot(x, z);
                    int wx = cx + x, wz = cz + z;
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
                    } else if (d <= blend) {
                        // anillo: altura que va del suelo del pueblo al terreno natural
                        double t = (d - radius) / (blend - radius);
                        t = t * t * (3 - 2 * t);
                        int natural = ringGround[idx];
                        int h = (int) Math.round(ground * (1 - t) + natural * t);
                        if (h < natural) {
                            for (int y = Math.max(ringTop[idx], natural); y > h; y--) {
                                Block b = w.getBlockAt(wx, y, wz);
                                if (!isFluid(b.getType())) {
                                    b.setBlockData(air, false);
                                }
                            }
                            w.getBlockAt(wx, h, wz).setBlockData(grass, false);
                        } else if (h > natural) {
                            for (int y = natural + 1; y <= h; y++) {
                                w.getBlockAt(wx, y, wz).setBlockData(y == h ? grass : (h - y <= 3 ? dirt : stone), false);
                            }
                            // árboles o plantas que quedaron enterrados por encima se quitan
                            for (int y = h + 1; y <= h + 2; y++) {
                                Block b = w.getBlockAt(wx, y, wz);
                                if (!b.getType().isAir() && !isFluid(b.getType()) && !Tag.LOGS.isTagged(b.getType())) {
                                    b.setBlockData(air, false);
                                }
                            }
                        }
                    }
                }
                if (i >= size * size) {
                    cancel();
                    int c1x = (cx - blend) >> 4, c2x = (cx + blend) >> 4, c1z = (cz - blend) >> 4, c2z = (cz + blend) >> 4;
                    for (int a = c1x; a <= c2x; a++) {
                        for (int b = c1z; b <= c2z; b++) {
                            w.refreshChunk(a, b);
                        }
                    }
                    next.run();
                }
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    /** Quita objetos tirados y bloques cayendo, y los animales que quedaron dentro de bloques. */
    private void cleanEntities(World w, Placed p) {
        int removed = 0;
        for (Entity e : w.getNearbyEntities(new Location(w, p.cx(), p.ground(), p.cz()), p.radius() + 2, 80, p.radius() + 2)) {
            if (e instanceof org.bukkit.entity.Player || e.getScoreboardTags().contains(HOLO_TAG)) {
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

    // ------------------------------------------------------------------ carteles flotantes

    void removeHolograms(World w, Placed p) {
        for (Entity e : w.getNearbyEntities(new Location(w, p.cx(), p.ground(), p.cz()), p.radius() + 4, 64, p.radius() + 4)) {
            if (e.getScoreboardTags().contains(HOLO_TAG)) {
                e.remove();
            }
        }
    }

    private void spawnHolograms(World w, JsonObject m, int cx, int cz, int dy, Placed p) {
        removeHolograms(w, p);
        if (!m.has("holograms")) {
            return;
        }
        for (JsonElement el : m.getAsJsonArray("holograms")) {
            JsonObject o = el.getAsJsonObject();
            JsonArray pos = o.getAsJsonArray("pos");
            Location l = new Location(w, cx + pos.get(0).getAsDouble(), pos.get(1).getAsDouble() + dy, cz + pos.get(2).getAsDouble());
            Component text = Component.empty();
            List<String> lines = new ArrayList<>();
            o.getAsJsonArray("lines").forEach(x -> lines.add(x.getAsString()));
            for (int i = 0; i < lines.size(); i++) {
                text = text.append(MM.deserialize(lines.get(i)));
                if (i < lines.size() - 1) {
                    text = text.append(Component.newline());
                }
            }
            Component finalText = text;
            w.spawn(l, TextDisplay.class, d -> {
                d.text(finalText);
                d.setBillboard(Display.Billboard.CENTER);
                d.setShadowed(true);
                d.setPersistent(true);
                d.setViewRange(0.6f);
                d.addScoreboardTag(HOLO_TAG);
            });
        }
    }

    static int[] parseFarm(List<Integer> list) {
        return list == null || list.size() != 4 ? null : list.stream().mapToInt(Integer::intValue).toArray();
    }
}
