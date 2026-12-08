package com.minecaftnetwork.lobby;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.command.CommandSender;
import org.bukkit.scheduler.BukkitRunnable;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.GZIPInputStream;

/**
 * Coloca el mapa del lobby (archivo .mcnmap generado por tools/lobbygen) poco a poco para no congelar el servidor.
 * Formato: GZIP { "MCNM", versión, tamaño, origen, paleta de block data, bloques en RLE (y, z, x), marcadores JSON }.
 */
@SuppressWarnings("deprecation")
public final class MapPaster {

    private static final int MAGIC = 0x4D434E4D;

    public record MapFile(int sx, int sy, int sz, int ox, int oy, int oz, BlockData[] palette, short[] blocks, JsonObject markers) {}

    private MapPaster() {}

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

    public static MapFile read(InputStream raw, java.util.logging.Logger logger) throws IOException {
        try (DataInputStream in = new DataInputStream(new GZIPInputStream(raw))) {
            if (in.readInt() != MAGIC) {
                throw new IOException("No es un mapa .mcnmap");
            }
            int version = in.readInt();
            if (version != 1) {
                throw new IOException("Versión de mapa no soportada: " + version);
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
                    logger.warning("Bloque desconocido en el mapa: " + s + " (se usa piedra)");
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
            int jsonLen = in.readInt();
            byte[] json = in.readNBytes(jsonLen);
            JsonObject markers = JsonParser.parseString(new String(json, java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
            return new MapFile(sx, sy, sz, ox, oy, oz, palette, blocks, markers);
        }
    }

    private static Location loc(World w, JsonElement e) {
        if (e == null || !e.isJsonArray()) {
            return null;
        }
        JsonArray a = e.getAsJsonArray();
        return new Location(w, a.get(0).getAsDouble(), a.get(1).getAsDouble(), a.get(2).getAsDouble(),
                a.size() > 3 ? a.get(3).getAsFloat() : 0f, a.size() > 4 ? a.get(4).getAsFloat() : 0f);
    }

    /** Pasa los marcadores del mapa (spawn, NPCs, parkour) a data.yml. Conserva los récords. */
    public static void applyMarkers(NetworkLobby plugin, World w, JsonObject m) {
        LobbyData d = plugin.data();
        Location spawn = loc(w, m.get("spawn"));
        if (spawn != null) {
            d.spawn = spawn;
        }
        if (m.has("npcs")) {
            d.npcs.clear();
            for (JsonElement e : m.getAsJsonArray("npcs")) {
                JsonObject o = e.getAsJsonObject();
                d.npcs.add(new LobbyData.Npc(o.get("mode").getAsString(), loc(w, o.get("pos")),
                        o.has("skin") ? o.get("skin").getAsString() : null));
            }
        }
        if (m.has("parkour")) {
            JsonObject p = m.getAsJsonObject("parkour");
            d.parkourStart = loc(w, p.get("start"));
            d.parkourEnd = loc(w, p.get("end"));
            d.leaderboard = loc(w, p.get("leaderboard"));
            d.checkpoints.clear();
            if (p.has("checkpoints")) {
                for (JsonElement e : p.getAsJsonArray("checkpoints")) {
                    d.checkpoints.add(loc(w, e));
                }
            }
        }
        d.save();
    }

    public static void paste(NetworkLobby plugin, World w, MapFile map, CommandSender who, Runnable done) {
        plugin.setPasting(true);
        new BukkitRunnable() {
            int pos = 0;
            int lastPercent = -1;
            final int total = map.blocks().length;

            @Override
            public void run() {
                long deadline = System.nanoTime() + 35_000_000L; // ~35 ms por tick
                while (pos < total) {
                    int idx = pos;
                    int x = idx % map.sx();
                    int rest = idx / map.sx();
                    int z = rest % map.sz();
                    int y = rest / map.sz();
                    BlockData data = map.palette()[map.blocks()[idx]];
                    Block b = w.getBlockAt(map.ox() + x, map.oy() + y, map.oz() + z);
                    if (data.getMaterial().isAir()) {
                        if (!b.getType().isAir()) {
                            b.setBlockData(data, false);
                        }
                    } else {
                        b.setBlockData(data, false);
                    }
                    pos++;
                    if ((pos & 1023) == 0 && System.nanoTime() > deadline) {
                        break;
                    }
                }
                int percent = (int) (pos * 100L / total);
                if (percent / 10 != lastPercent / 10) {
                    lastPercent = percent;
                    Msg.send(who, "map-building", "percent", String.valueOf(percent));
                }
                if (pos >= total) {
                    cancel();
                    // reenvía los chunks a los jugadores para que vean los cambios sin reconectarse
                    int cx1 = map.ox() >> 4, cz1 = map.oz() >> 4;
                    int cx2 = (map.ox() + map.sx() - 1) >> 4, cz2 = (map.oz() + map.sz() - 1) >> 4;
                    for (int cx = cx1; cx <= cx2; cx++) {
                        for (int cz = cz1; cz <= cz2; cz++) {
                            if (w.isChunkLoaded(cx, cz)) {
                                w.refreshChunk(cx, cz);
                            }
                        }
                    }
                    plugin.setPasting(false);
                    done.run();
                }
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }
}
