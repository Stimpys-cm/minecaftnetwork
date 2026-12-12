package com.minecaftnetwork.survival;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Directional;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

/**
 * Bloques naturales (T2.1): marca en el PDC de cada chunk los bloques que puso un jugador, para que no den XP,
 * esencias ni progreso de misiones al romperlos. Sobrevive a reinicios. Los pistones mueven la marca y las
 * explosiones la borran. Todo en el main thread (el PDC del chunk está en memoria).
 */
final class PlacedBlocks implements Listener {

    private final NetworkSurvival plugin;
    private final NamespacedKey key;
    private final Map<String, PlacedBits> cache = new HashMap<>();   // "mundo:chunkKey"
    private final Set<String> dirty = new HashSet<>();
    private BukkitTask task;

    PlacedBlocks(NetworkSurvival plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "colocados");
    }

    void start() {
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::saveAll, 6000L, 6000L);
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        saveAll();
    }

    private static String id(World w, int cx, int cz) {
        return w.getName() + ":" + Chunk.getChunkKey(cx, cz);
    }

    private PlacedBits bits(Block b) {
        String id = id(b.getWorld(), b.getX() >> 4, b.getZ() >> 4);
        PlacedBits bits = cache.get(id);
        if (bits == null) {
            Chunk c = b.getChunk();
            bits = PlacedBits.fromBytes(c.getPersistentDataContainer().get(key, PersistentDataType.BYTE_ARRAY));
            cache.put(id, bits);
        }
        return bits;
    }

    boolean isPlaced(Block b) {
        return bits(b).get(b.getX(), b.getY(), b.getZ());
    }

    void mark(Block b) {
        PlacedBits bits = bits(b);
        if (!bits.get(b.getX(), b.getY(), b.getZ())) {
            bits.set(b.getX(), b.getY(), b.getZ());
            dirty.add(id(b.getWorld(), b.getX() >> 4, b.getZ() >> 4));
        }
    }

    void unmark(Block b) {
        PlacedBits bits = bits(b);
        if (bits.get(b.getX(), b.getY(), b.getZ())) {
            bits.clear(b.getX(), b.getY(), b.getZ());
            dirty.add(id(b.getWorld(), b.getX() >> 4, b.getZ() >> 4));
        }
    }

    /** ¿Lo puso un jugador? Y borra la marca (el bloque se está rompiendo). */
    boolean consume(Block b) {
        boolean placed = isPlaced(b);
        if (placed) {
            unmark(b);
        }
        return placed;
    }

    private void write(Chunk c, String id) {
        PlacedBits bits = cache.get(id);
        if (bits == null) {
            return;
        }
        if (bits.isEmpty()) {
            c.getPersistentDataContainer().remove(key);
        } else {
            c.getPersistentDataContainer().set(key, PersistentDataType.BYTE_ARRAY, bits.toBytes());
        }
    }

    /** Escribe los chunks cambiados que siguen cargados (cada 5 min y al apagar). */
    void saveAll() {
        for (String id : new ArrayList<>(dirty)) {
            int sep = id.lastIndexOf(':');
            World w = Bukkit.getWorld(id.substring(0, sep));
            long ck = Long.parseLong(id.substring(sep + 1));
            int cx = (int) ck;
            int cz = (int) (ck >> 32);
            if (w != null && w.isChunkLoaded(cx, cz)) {
                write(w.getChunkAt(cx, cz), id);
            }
            dirty.remove(id);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onUnload(ChunkUnloadEvent e) {
        String id = id(e.getWorld(), e.getChunk().getX(), e.getChunk().getZ());
        if (dirty.remove(id)) {
            write(e.getChunk(), id);
        }
        cache.remove(id);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        mark(e.getBlockPlaced());
    }

    private void move(List<Block> blocks, BlockFace dir) {
        List<Block> was = new ArrayList<>();
        for (Block b : blocks) {
            if (isPlaced(b)) {
                was.add(b);
                unmark(b);
            }
        }
        for (Block b : was) {
            mark(b.getRelative(dir));
        }
    }

    private static BlockFace facing(Block piston) {
        return piston.getBlockData() instanceof Directional d ? d.getFacing() : null;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonOut(BlockPistonExtendEvent e) {
        BlockFace f = facing(e.getBlock());
        if (f != null) {
            move(e.getBlocks(), f);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonIn(BlockPistonRetractEvent e) {
        BlockFace f = facing(e.getBlock());
        if (f != null) {
            move(e.getBlocks(), f.getOppositeFace());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        e.blockList().forEach(this::unmark);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().forEach(this::unmark);
    }
}
