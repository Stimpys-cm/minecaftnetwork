package com.minecaftnetwork.lobby;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.bukkit.Bukkit;
import org.bukkit.ChunkSnapshot;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPOutputStream;

/**
 * /lobby save: guarda el lobby tal como está ahora (con lo construido a mano) en plugins/NetworkLobby/lobby.mcnmap.
 * Desde entonces /lobby build reconstruye esa versión. La versión anterior queda como copia en backups/.
 * No guarda la pista de parkour (se genera sola) ni el contenido de cofres, carteles o estandartes con diseño.
 */
public final class LobbySaver {

    private static final int MAGIC = 0x4D434E4D;

    private LobbySaver() {}

    /** Caja que se guarda: la del mapa actual (archivo propio o el de fábrica). */
    private static int[] box(NetworkLobby plugin) throws IOException {
        File custom = new File(plugin.getDataFolder(), "lobby.mcnmap");
        try (InputStream in = custom.exists() ? new FileInputStream(custom) : plugin.getResource("map/lobby.mcnmap")) {
            if (in == null) {
                return new int[]{169, 120, 204, -84, 24, -84};
            }
            MapPaster.MapFile m = MapPaster.read(in, plugin.getLogger());
            return new int[]{m.sx(), m.sy(), m.sz(), m.ox(), m.oy(), m.oz()};
        }
    }

    private static JsonArray pos(Location l, boolean yaw) {
        JsonArray a = new JsonArray();
        a.add(l.getX());
        a.add(l.getY());
        a.add(l.getZ());
        if (yaw) {
            a.add(l.getYaw());
        }
        return a;
    }

    private static JsonObject markers(LobbyData d) {
        JsonObject m = new JsonObject();
        if (d.spawn != null) {
            m.add("spawn", pos(d.spawn, true));
        }
        JsonArray npcs = new JsonArray();
        for (LobbyData.Npc n : d.npcs) {
            JsonObject o = new JsonObject();
            o.addProperty("mode", n.mode());
            o.add("pos", pos(n.location(), true));
            if (n.skin() != null) {
                o.addProperty("skin", n.skin());
            }
            npcs.add(o);
        }
        m.add("npcs", npcs);
        JsonObject p = new JsonObject();
        if (d.parkourStart != null) {
            p.add("start", pos(d.parkourStart, true));
        }
        p.add("checkpoints", new JsonArray());
        if (d.leaderboard != null) {
            p.add("leaderboard", pos(d.leaderboard, false));
        }
        m.add("parkour", p);
        return m;
    }

    private static void varint(DataOutputStream out, int v) throws IOException {
        while ((v & ~0x7F) != 0) {
            out.writeByte((v & 0x7F) | 0x80);
            v >>>= 7;
        }
        out.writeByte(v);
    }

    public static void save(NetworkLobby plugin, CommandSender who) {
        if (plugin.isPasting()) {
            Msg.send(who, "save-busy");
            return;
        }
        int[] b;
        try {
            b = box(plugin);
        } catch (IOException | RuntimeException e) {
            Msg.send(who, "save-failed", "error", String.valueOf(e.getMessage()));
            return;
        }
        int sx = b[0], sy = b[1], sz = b[2], ox = b[3], oy = b[4], oz = b[5];
        World w = plugin.world();
        Msg.send(who, "save-start");
        // en el hilo principal: fotos de los chunks (rápido); el resto en segundo plano
        Map<Long, ChunkSnapshot> snaps = new HashMap<>();
        // la decoración de Navidad no se guarda en el mapa: se quita para la foto y se vuelve a poner
        plugin.christmas().suspend();
        try {
            for (int cx = ox >> 4; cx <= (ox + sx - 1) >> 4; cx++) {
                for (int cz = oz >> 4; cz <= (oz + sz - 1) >> 4; cz++) {
                    snaps.put(((long) cx << 32) | (cz & 0xFFFFFFFFL), w.getChunkAt(cx, cz).getChunkSnapshot(false, false, false));
                }
            }
        } finally {
            plugin.christmas().resume();
        }
        Set<Long> course = plugin.course().courseKeys();
        JsonObject markers = markers(plugin.data());
        File target = new File(plugin.getDataFolder(), "lobby.mcnmap");
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                Map<String, Integer> index = new HashMap<>();
                List<String> palette = new ArrayList<>();
                palette.add("minecraft:air");
                index.put("minecraft:air", 0);
                ByteArrayOutputStream body = new ByteArrayOutputStream();
                DataOutputStream rle = new DataOutputStream(body);
                int run = 0, last = -1;
                long solid = 0;
                for (int y = 0; y < sy; y++) {
                    for (int z = 0; z < sz; z++) {
                        for (int x = 0; x < sx; x++) {
                            int wx = ox + x, wy = oy + y, wz = oz + z;
                            int id = 0;
                            if (!course.contains(ParkourCourse.blockKey(wx, wy, wz))) {
                                ChunkSnapshot s = snaps.get(((long) (wx >> 4) << 32) | ((wz >> 4) & 0xFFFFFFFFL));
                                String data = s.getBlockData(wx & 15, wy, wz & 15).getAsString();
                                if (data.startsWith("minecraft:air") || data.startsWith("minecraft:cave_air")
                                        || data.startsWith("minecraft:void_air")) {
                                    id = 0;
                                } else {
                                    Integer i = index.get(data);
                                    if (i == null) {
                                        i = palette.size();
                                        palette.add(data);
                                        index.put(data, i);
                                    }
                                    id = i;
                                    solid++;
                                }
                            }
                            if (id == last) {
                                run++;
                            } else {
                                if (run > 0) {
                                    varint(rle, run);
                                    varint(rle, last);
                                }
                                last = id;
                                run = 1;
                            }
                        }
                    }
                }
                varint(rle, run);
                varint(rle, last);
                rle.flush();

                File tmp = new File(target.getParentFile(), "lobby.mcnmap.tmp");
                try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(new FileOutputStream(tmp)))) {
                    out.writeInt(MAGIC);
                    out.writeInt(1);
                    out.writeInt(sx);
                    out.writeInt(sy);
                    out.writeInt(sz);
                    out.writeInt(ox);
                    out.writeInt(oy);
                    out.writeInt(oz);
                    out.writeInt(palette.size());
                    for (String p : palette) {
                        out.writeUTF(p);
                    }
                    body.writeTo(out);
                    byte[] json = markers.toString().getBytes(StandardCharsets.UTF_8);
                    out.writeInt(json.length);
                    out.write(json);
                }
                String backup = null;
                if (target.exists()) {
                    File dir = new File(plugin.getDataFolder(), "backups");
                    dir.mkdirs();
                    File old = new File(dir, "lobby-" + new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss").format(new Date()) + ".mcnmap");
                    Files.copy(target.toPath(), old.toPath(), StandardCopyOption.REPLACE_EXISTING);
                    backup = old.getName();
                }
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
                long blocks = solid;
                String bk = backup;
                Bukkit.getScheduler().runTask(plugin, () -> {
                    Msg.send(who, "save-done", "blocks", String.valueOf(blocks), "kb", String.valueOf(target.length() / 1024));
                    if (bk != null) {
                        Msg.send(who, "save-backup", "file", bk);
                    }
                    plugin.getLogger().info("Lobby guardado en " + target.getPath() + " (" + blocks + " bloques).");
                });
            } catch (IOException | RuntimeException e) {
                plugin.getLogger().severe("No se pudo guardar el lobby: " + e);
                Bukkit.getScheduler().runTask(plugin, () -> Msg.send(who, "save-failed", "error", String.valueOf(e.getMessage())));
            }
        });
    }
}
