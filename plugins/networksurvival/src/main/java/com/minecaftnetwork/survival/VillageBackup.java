package com.minecaftnetwork.survival;

import org.bukkit.Bukkit;
import org.bukkit.ChunkSnapshot;
import org.bukkit.HeightMap;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Copia del terreno original donde va el pueblo, tomada antes de tocar un solo bloque.
 * <ul>
 *   <li>Sirve para deshacer: si la construcción falla o se cancela, se pega de vuelta (bloques y biomas).</li>
 *   <li>Sirve para reanudar: las alturas del terreno natural se miden siempre sobre esta copia, así que una
 *       construcción interrumpida a medias da exactamente el mismo resultado al continuar.</li>
 * </ul>
 * Se guarda en plugins/NetworkSurvival/backups/pueblo_X_Z.bin (solo bloques y biomas; el contenido de cofres
 * naturales que hubiera en el terreno y las entidades no se guardan).
 */
@SuppressWarnings("deprecation")
final class VillageBackup {

    private static final int MAGIC = 0x4D434E42;   // "MCNB"

    final int x0, y0, z0, sx, sy, sz;
    final BlockData[] palette;
    final short[] blocks;
    /** Biomas por celdas de 4×4×4 alineadas al mundo, desde bx0/by0/bz0. */
    final int bx0, by0, bz0, bsx, bsy, bsz;
    final String[] biomePalette;
    final short[] biomes;

    private VillageBackup(int x0, int y0, int z0, int sx, int sy, int sz, BlockData[] palette, short[] blocks,
                          int bx0, int by0, int bz0, int bsx, int bsy, int bsz, String[] biomePalette, short[] biomes) {
        this.x0 = x0;
        this.y0 = y0;
        this.z0 = z0;
        this.sx = sx;
        this.sy = sy;
        this.sz = sz;
        this.palette = palette;
        this.blocks = blocks;
        this.bx0 = bx0;
        this.by0 = by0;
        this.bz0 = bz0;
        this.bsx = bsx;
        this.bsy = bsy;
        this.bsz = bsz;
        this.biomePalette = biomePalette;
        this.biomes = biomes;
    }

    static File file(File dataFolder, int cx, int cz) {
        return new File(new File(dataFolder, "backups"), "pueblo_" + cx + "_" + cz + ".bin");
    }

    // ------------------------------------------------------------------ consultas (terreno original)

    BlockData at(int x, int y, int z) {
        int ix = x - x0, iy = y - y0, iz = z - z0;
        if (ix < 0 || iy < 0 || iz < 0 || ix >= sx || iy >= sy || iz >= sz) {
            return null;
        }
        return palette[blocks[(iy * sz + iz) * sx + ix]];
    }

    Material type(int x, int y, int z) {
        BlockData d = at(x, y, z);
        return d == null ? Material.AIR : d.getMaterial();
    }

    /** Bloque más alto que no es aire (como el mapa de alturas WORLD_SURFACE). */
    int surface(int x, int z) {
        for (int y = y0 + sy - 1; y > y0; y--) {
            if (!type(x, y, z).isAir()) {
                return y;
            }
        }
        return y0;
    }

    /** Suelo natural (sin árboles, plantas ni agua), igual que Village.naturalGround pero sobre la copia. */
    int naturalGround(int x, int z) {
        int y = y0 + sy - 1;
        while (y > y0) {
            if (!Village.notGround(type(x, y, z))) {
                return y;
            }
            y--;
        }
        return y0;
    }

    // ------------------------------------------------------------------ tomar la copia

    /**
     * Toma la copia de los chunks (ya cargados) que cubren el cuadrado cx±r, z±r, repartida en varios ticks.
     * La codificación y la escritura del archivo van en otro hilo para no congelar el servidor.
     */
    static void capture(NetworkSurvival plugin, World w, int cx, int cz, int r, File out,
                        BooleanSupplier cancelled, Consumer<VillageBackup> done, Consumer<Throwable> failed) {
        int cx1 = (cx - r) >> 4, cx2 = (cx + r) >> 4, cz1 = (cz - r) >> 4, cz2 = (cz + r) >> 4;
        Map<Long, ChunkSnapshot> snaps = new HashMap<>();
        List<int[]> todo = new ArrayList<>();
        for (int a = cx1; a <= cx2; a++) {
            for (int b = cz1; b <= cz2; b++) {
                todo.add(new int[]{a, b});
            }
        }
        new BukkitRunnable() {
            int i = 0;

            @Override
            public void run() {
                try {
                    if (cancelled.getAsBoolean()) {
                        cancel();
                        failed.accept(new java.util.concurrent.CancellationException());
                        return;
                    }
                    long deadline = System.nanoTime() + 20_000_000L;
                    while (i < todo.size() && System.nanoTime() < deadline) {
                        int[] c = todo.get(i++);
                        snaps.put(key(c[0], c[1]), w.getChunkAt(c[0], c[1]).getChunkSnapshot(true, true, false));
                    }
                    if (i < todo.size()) {
                        return;
                    }
                    cancel();
                    int min = w.getMinHeight(), max = w.getMaxHeight() - 1, sea = w.getSeaLevel();
                    Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                        try {
                            VillageBackup b = encode(snaps, cx - r, cz - r, 2 * r + 1, min, max, sea);
                            b.write(out);
                            Bukkit.getScheduler().runTask(plugin, () -> done.accept(b));
                        } catch (Throwable t) {
                            Bukkit.getScheduler().runTask(plugin, () -> failed.accept(t));
                        }
                    });
                } catch (Throwable t) {
                    cancel();
                    failed.accept(t);
                }
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    private static long key(int a, int b) {
        return ((long) a << 32) ^ (b & 0xFFFFFFFFL);
    }

    private static VillageBackup encode(Map<Long, ChunkSnapshot> snaps, int x0, int z0, int size, int minY, int maxY, int sea) {
        // rango vertical: desde 100 bloques por debajo de la superficie más baja (la mina y el relleno quedan
        // dentro) hasta 60 por encima de la más alta (el pueblo y lo que se limpia por encima quedan dentro)
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (int x = x0; x < x0 + size; x++) {
            for (int z = z0; z < z0 + size; z++) {
                ChunkSnapshot s = snaps.get(key(x >> 4, z >> 4));
                int h = s.getHighestBlockYAt(x & 15, z & 15);
                lo = Math.min(lo, h);
                hi = Math.max(hi, h);
            }
        }
        lo = Math.min(lo, sea);
        int y0 = Math.max(minY, lo - 100);
        int y1 = Math.min(maxY, Math.max(hi, sea) + 60);
        int sy = y1 - y0 + 1;
        short[] blocks = new short[size * sy * size];
        Map<BlockData, Short> index = new HashMap<>();
        List<BlockData> palette = new ArrayList<>();
        for (int y = y0; y <= y1; y++) {
            for (int z = z0; z < z0 + size; z++) {
                for (int x = x0; x < x0 + size; x++) {
                    ChunkSnapshot s = snaps.get(key(x >> 4, z >> 4));
                    BlockData d = s.getBlockData(x & 15, y, z & 15);
                    Short id = index.get(d);
                    if (id == null) {
                        id = (short) palette.size();
                        index.put(d, id);
                        palette.add(d);
                    }
                    blocks[((y - y0) * size + (z - z0)) * size + (x - x0)] = id;
                }
            }
        }
        int bx0 = Math.floorDiv(x0, 4) * 4, by0 = Math.floorDiv(y0, 4) * 4, bz0 = Math.floorDiv(z0, 4) * 4;
        int bsx = (x0 + size - 1 - bx0) / 4 + 1, bsy = (y1 - by0) / 4 + 1, bsz = (z0 + size - 1 - bz0) / 4 + 1;
        short[] biomes = new short[bsx * bsy * bsz];
        Map<String, Short> bIndex = new HashMap<>();
        List<String> bPalette = new ArrayList<>();
        for (int j = 0; j < bsy; j++) {
            for (int k = 0; k < bsz; k++) {
                for (int i = 0; i < bsx; i++) {
                    int x = Math.max(x0, Math.min(x0 + size - 1, bx0 + i * 4));
                    int z = Math.max(z0, Math.min(z0 + size - 1, bz0 + k * 4));
                    int y = Math.max(minY, Math.min(maxY, by0 + j * 4));
                    String b = snaps.get(key(x >> 4, z >> 4)).getBiome(x & 15, y, z & 15).getKey().getKey();
                    Short id = bIndex.get(b);
                    if (id == null) {
                        id = (short) bPalette.size();
                        bIndex.put(b, id);
                        bPalette.add(b);
                    }
                    biomes[(j * bsz + k) * bsx + i] = id;
                }
            }
        }
        return new VillageBackup(x0, y0, z0, size, sy, size, palette.toArray(BlockData[]::new), blocks,
                bx0, by0, bz0, bsx, bsy, bsz, bPalette.toArray(String[]::new), biomes);
    }

    // ------------------------------------------------------------------ archivo

    private static void varint(DataOutputStream out, int v) throws IOException {
        while ((v & ~0x7F) != 0) {
            out.writeByte((v & 0x7F) | 0x80);
            v >>>= 7;
        }
        out.writeByte(v);
    }

    private static int varint(DataInputStream in) throws IOException {
        int value = 0, shift = 0;
        while (true) {
            int b = in.readUnsignedByte();
            value |= (b & 0x7F) << shift;
            if ((b & 0x80) == 0) {
                return value;
            }
            shift += 7;
        }
    }

    private static void rle(DataOutputStream out, short[] data) throws IOException {
        int i = 0;
        while (i < data.length) {
            int j = i;
            while (j < data.length && data[j] == data[i]) {
                j++;
            }
            varint(out, j - i);
            varint(out, data[i]);
            i = j;
        }
    }

    private static short[] unrle(DataInputStream in, int n) throws IOException {
        short[] data = new short[n];
        int pos = 0;
        while (pos < n) {
            int run = varint(in);
            short v = (short) varint(in);
            for (int i = 0; i < run && pos < n; i++) {
                data[pos++] = v;
            }
        }
        return data;
    }

    /** Escribe primero a un archivo temporal y lo renombra: nunca queda una copia a medias. */
    void write(File out) throws IOException {
        File dir = out.getParentFile();
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("no se pudo crear " + dir);
        }
        File tmp = new File(dir, out.getName() + ".tmp");
        try (DataOutputStream o = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(new FileOutputStream(tmp))))) {
            o.writeInt(MAGIC);
            o.writeInt(1);
            for (int v : new int[]{x0, y0, z0, sx, sy, sz}) {
                o.writeInt(v);
            }
            o.writeInt(palette.length);
            for (BlockData d : palette) {
                o.writeUTF(d.getAsString());
            }
            rle(o, blocks);
            for (int v : new int[]{bx0, by0, bz0, bsx, bsy, bsz}) {
                o.writeInt(v);
            }
            o.writeInt(biomePalette.length);
            for (String b : biomePalette) {
                o.writeUTF(b);
            }
            rle(o, biomes);
        }
        try {
            Files.move(tmp.toPath(), out.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            Files.move(tmp.toPath(), out.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    static VillageBackup read(File f) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(new FileInputStream(f))))) {
            if (in.readInt() != MAGIC || in.readInt() != 1) {
                throw new IOException("no es una copia del pueblo");
            }
            int x0 = in.readInt(), y0 = in.readInt(), z0 = in.readInt(), sx = in.readInt(), sy = in.readInt(), sz = in.readInt();
            BlockData[] palette = new BlockData[in.readInt()];
            for (int i = 0; i < palette.length; i++) {
                String s = in.readUTF();
                try {
                    palette[i] = Bukkit.createBlockData(s);
                } catch (IllegalArgumentException e) {
                    palette[i] = Material.STONE.createBlockData();
                }
            }
            short[] blocks = unrle(in, sx * sy * sz);
            int bx0 = in.readInt(), by0 = in.readInt(), bz0 = in.readInt(), bsx = in.readInt(), bsy = in.readInt(), bsz = in.readInt();
            String[] bp = new String[in.readInt()];
            for (int i = 0; i < bp.length; i++) {
                bp[i] = in.readUTF();
            }
            short[] biomes = unrle(in, bsx * bsy * bsz);
            return new VillageBackup(x0, y0, z0, sx, sy, sz, palette, blocks, bx0, by0, bz0, bsx, bsy, bsz, bp, biomes);
        }
    }

    // ------------------------------------------------------------------ deshacer

    /** Pega de vuelta el terreno original (~25 ms por tick) y sus biomas. */
    BukkitTask restore(NetworkSurvival plugin, World w, Consumer<Integer> progress, Runnable done) {
        return new BukkitRunnable() {
            int pos = 0;
            int lastTenth = -1;
            final int total = blocks.length;

            @Override
            public void run() {
                long deadline = System.nanoTime() + 25_000_000L;
                while (pos < total) {
                    int idx = pos++;
                    BlockData d = palette[blocks[idx]];
                    int x = idx % sx, rest = idx / sx, z = rest % sz, y = rest / sz;
                    Block b = w.getBlockAt(x0 + x, y0 + y, z0 + z);
                    if (!b.getBlockData().equals(d)) {
                        b.setBlockData(d, false);
                    }
                    if ((pos & 1023) == 0 && System.nanoTime() > deadline) {
                        break;
                    }
                }
                int tenth = (int) (pos * 10L / total);
                if (tenth != lastTenth) {
                    lastTenth = tenth;
                    progress.accept(tenth * 10);
                }
                if (pos < total) {
                    return;
                }
                cancel();
                for (int j = 0; j < bsy; j++) {
                    for (int k = 0; k < bsz; k++) {
                        for (int i = 0; i < bsx; i++) {
                            Biome biome = Registry.BIOME.get(NamespacedKey.minecraft(biomePalette[biomes[(j * bsz + k) * bsx + i]]));
                            int y = by0 + j * 4;
                            if (biome != null && y >= w.getMinHeight() && y < w.getMaxHeight()) {
                                w.setBiome(bx0 + i * 4, y, bz0 + k * 4, biome);
                            }
                        }
                    }
                }
                for (int a = x0 >> 4; a <= (x0 + sx - 1) >> 4; a++) {
                    for (int b = z0 >> 4; b <= (z0 + sz - 1) >> 4; b++) {
                        w.refreshChunk(a, b);
                    }
                }
                done.run();
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    static int liveSurface(World w, int x, int z) {
        return w.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES) + 1;
    }
}
