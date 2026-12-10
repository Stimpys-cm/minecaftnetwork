package com.minecaftnetwork.survival;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Mina pública bajo el pueblo: una sala de piedra con un pozo de minerales que se rellena solo cada cierto tiempo
 * o cuando ya se minó la mayor parte. Se entra por la escalera de mano de la caseta de la mina.
 * Mitad de arriba con minerales de piedra, mitad de abajo con los de pizarra profunda (deepslate).
 */
final class Mine {

    /**
     * Geometría de la mina a partir del pozo de la caseta (sx, sz) y del suelo del pueblo (g).
     * Pozo de minerales 21×21×21; alrededor, un pasillo y una sala de 5 de alto; todo dentro de un cascarón.
     */
    record Box(int sx, int sz, int g) {
        static Box of(int sx, int sz, int g) {
            return new Box(sx, sz, g);
        }

        int oreX1() { return sx - 24; }
        int oreX2() { return sx - 4; }
        int oreZ1() { return sz - 10; }
        int oreZ2() { return sz + 10; }
        int oreY1() { return g - 43; }
        int oreY2() { return g - 23; }
        int roomX1() { return sx - 27; }
        int roomX2() { return sx; }
        int roomZ1() { return sz - 13; }
        int roomZ2() { return sz + 13; }
        int floorY() { return g - 23; }
        int ceilY() { return g - 17; }

        boolean inShell(int x, int y, int z) {
            return x >= roomX1() - 1 && x <= roomX2() + 1 && z >= roomZ1() - 1 && z <= roomZ2() + 1
                    && y >= oreY1() - 1 && y <= ceilY();
        }

        /** Escaleras de mano para salir del pozo, una por lado (no se tocan al rellenar). */
        boolean isLadder(int x, int z) {
            int mx = (oreX1() + oreX2()) / 2;
            return (z == sz && (x == oreX1() || x == oreX2())) || (x == mx && (z == oreZ1() || z == oreZ2()));
        }

        boolean inOre(int x, int y, int z) {
            return x >= oreX1() && x <= oreX2() && z >= oreZ1() && z <= oreZ2() && y >= oreY1() && y <= oreY2()
                    && !isLadder(x, z);
        }

        /** Dónde aparece quien baja o quien estaba dentro al reiniciarse: en el pasillo junto a la escalera. */
        Location bottom(World w) {
            return new Location(w, sx - 1 + 0.5, g - 22, sz + 0.5, 90, 0);
        }

        int volume() {
            return (oreX2() - oreX1() + 1) * (oreZ2() - oreZ1() + 1) * (oreY2() - oreY1() + 1) - 4 * (oreY2() - oreY1() + 1);
        }
    }

    private final NetworkSurvival plugin;
    private final Random random = new Random();
    private BukkitTask timer;
    private long lastReset;
    private int mined;
    private boolean warned;
    private boolean resetting;

    Mine(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    // ------------------------------------------------------------------ construcción

    /** Construye el cascarón, la sala, el pozo de entrada y las escaleras, y rellena los minerales. */
    void construct(World w, Box b, Runnable done) {
        BlockData shell = Material.DEEPSLATE_BRICKS.createBlockData();
        BlockData shellAlt = Material.CRACKED_DEEPSLATE_BRICKS.createBlockData();
        BlockData floor = Material.POLISHED_DEEPSLATE.createBlockData();
        BlockData light = Material.SEA_LANTERN.createBlockData();
        BlockData air = Material.AIR.createBlockData();
        BlockData bricks = Material.STONE_BRICKS.createBlockData();
        List<int[]> cells = new ArrayList<>();
        for (int x = b.roomX1() - 1; x <= b.roomX2() + 1; x++) {
            for (int z = b.roomZ1() - 1; z <= b.roomZ2() + 1; z++) {
                cells.add(new int[]{x, z});
            }
        }
        new BukkitRunnable() {
            int i = 0;

            @Override
            public void run() {
                long deadline = System.nanoTime() + 30_000_000L;
                while (i < cells.size() && System.nanoTime() < deadline) {
                    int x = cells.get(i)[0], z = cells.get(i)[1];
                    i++;
                    boolean inRoom = x >= b.roomX1() && x <= b.roomX2() && z >= b.roomZ1() && z <= b.roomZ2();
                    boolean oreCol = x >= b.oreX1() && x <= b.oreX2() && z >= b.oreZ1() && z <= b.oreZ2();
                    for (int y = b.oreY1() - 1; y <= b.ceilY(); y++) {
                        BlockData d;
                        if (!inRoom || y == b.ceilY() || y < b.oreY1()) {
                            boolean lamp = y == b.ceilY() && inRoom && (x - b.roomX1()) % 5 == 2 && (z - b.roomZ1()) % 5 == 2;
                            d = lamp ? light : ((x * 7 + y * 13 + z * 3) % 9 == 0 ? shellAlt : shell);
                        } else if (y > b.floorY()) {
                            d = air;                      // sala de 5 de alto
                        } else if (oreCol) {
                            d = b.isLadder(x, z) ? ladder(b, x, z) : air;   // los minerales se ponen en reset()
                        } else if (y == b.floorY()) {
                            d = floor;                    // pasillo alrededor del pozo
                        } else {
                            d = shell;
                        }
                        w.getBlockAt(x, y, z).setBlockData(d, false);
                    }
                }
                if (i < cells.size()) {
                    return;
                }
                cancel();
                // pozo de entrada: desde el piso de la caseta hasta la sala, con escalera de mano y paredes
                int sx = b.sx(), sz = b.sz();
                BlockData ladder = Bukkit.createBlockData("minecraft:ladder[facing=south]");
                for (int y = b.floorY() + 1; y <= b.g() + 1; y++) {
                    if (y <= b.g()) {
                        w.getBlockAt(sx, y, sz - 1).setBlockData(bricks, false);
                    }
                    if (y >= b.ceilY() && y <= b.g()) {
                        w.getBlockAt(sx - 1, y, sz).setBlockData(bricks, false);
                        w.getBlockAt(sx + 1, y, sz).setBlockData(bricks, false);
                        w.getBlockAt(sx, y, sz + 1).setBlockData(bricks, false);
                    }
                    w.getBlockAt(sx, y, sz).setBlockData(ladder, false);
                }
                // faroles en el pasillo junto a la escalera
                w.getBlockAt(sx - 2, b.floorY() + 1, sz - 2).setBlockData(Bukkit.createBlockData("minecraft:lantern[hanging=false]"), false);
                w.getBlockAt(sx - 2, b.floorY() + 1, sz + 2).setBlockData(Bukkit.createBlockData("minecraft:lantern[hanging=false]"), false);
                Village.hologram(new Location(w, sx - 2 + 0.5, b.floorY() + 3.2, sz + 0.5), List.of(
                        "<aqua><bold>Mina pública</bold></aqua>",
                        "<gray>Se reinicia cada <yellow>" + minutes() + " min</yellow> o al <yellow>" + percent() + "%</yellow> minado",
                        "<gray>Vende lo que saques en el Mercado: <yellow>/tienda</yellow>",
                        "<gray>Sal por las escaleras de los lados o con <yellow>/spawn</yellow>"));
                reset(w, b, done);
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    private static BlockData ladder(Box b, int x, int z) {
        String facing = x == b.oreX1() ? "east" : x == b.oreX2() ? "west" : z == b.oreZ1() ? "south" : "north";
        return Bukkit.createBlockData("minecraft:ladder[facing=" + facing + "]");
    }

    // ------------------------------------------------------------------ minerales

    private int minutes() {
        return Math.max(1, plugin.getConfig().getInt("mine.reset-minutes", 15));
    }

    private int percent() {
        return Math.max(10, Math.min(100, plugin.getConfig().getInt("mine.reset-when-mined", 70)));
    }

    private record Weighted(Material stone, Material deep, double weight) {}

    private List<Weighted> weights() {
        List<Weighted> out = new ArrayList<>();
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("mine.ores");
        if (s != null) {
            for (String k : s.getKeys(false)) {
                Material m = Material.matchMaterial(k);
                double wgt = s.getDouble(k);
                if (m == null || !m.isBlock() || wgt <= 0) {
                    plugin.getLogger().warning("mine.ores: bloque no válido " + k);
                    continue;
                }
                Material deep = m == Material.STONE ? Material.DEEPSLATE : Material.matchMaterial("DEEPSLATE_" + m.name());
                out.add(new Weighted(m, deep == null ? m : deep, wgt));
            }
        }
        if (out.isEmpty()) {
            out.add(new Weighted(Material.STONE, Material.DEEPSLATE, 1));
        }
        return out;
    }

    /** Saca a quien esté dentro del pozo y lo rellena. */
    void reset(World w, Box b, Runnable done) {
        if (resetting) {
            return;
        }
        resetting = true;
        for (Player p : w.getPlayers()) {
            Location l = p.getLocation();
            if (l.getBlockX() >= b.oreX1() - 1 && l.getBlockX() <= b.oreX2() + 1 && l.getBlockZ() >= b.oreZ1() - 1
                    && l.getBlockZ() <= b.oreZ2() + 1 && l.getY() >= b.oreY1() - 1 && l.getY() <= b.floorY() + 1) {
                p.teleportAsync(b.bottom(w));
            }
        }
        List<Weighted> ws = weights();
        double total = ws.stream().mapToDouble(Weighted::weight).sum();
        int midY = (b.oreY1() + b.oreY2()) / 2;
        new BukkitRunnable() {
            int x = b.oreX1();

            @Override
            public void run() {
                long deadline = System.nanoTime() + 25_000_000L;
                while (x <= b.oreX2() && System.nanoTime() < deadline) {
                    for (int z = b.oreZ1(); z <= b.oreZ2(); z++) {
                        if (b.isLadder(x, z)) {
                            continue;
                        }
                        for (int y = b.oreY1(); y <= b.oreY2(); y++) {
                            double r = random.nextDouble() * total;
                            Weighted pick = ws.getLast();
                            for (Weighted wt : ws) {
                                r -= wt.weight();
                                if (r <= 0) {
                                    pick = wt;
                                    break;
                                }
                            }
                            w.getBlockAt(x, y, z).setType(y < midY ? pick.deep() : pick.stone(), false);
                        }
                    }
                    x++;
                }
                if (x > b.oreX2()) {
                    cancel();
                    mined = 0;
                    warned = false;
                    lastReset = System.currentTimeMillis();
                    resetting = false;
                    for (Player p : w.getPlayers()) {
                        if (b.inShell(p.getLocation().getBlockX(), p.getLocation().getBlockY(), p.getLocation().getBlockZ())) {
                            plugin.send(p, "mine-reset");
                        }
                    }
                    done.run();
                }
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    // ------------------------------------------------------------------ temporizador

    void start() {
        stop();
        lastReset = System.currentTimeMillis();
        timer = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 200L, 200L);
    }

    void stop() {
        if (timer != null) {
            timer.cancel();
            timer = null;
        }
    }

    void mined() {
        mined++;
    }

    /** Segundos hasta el próximo reinicio por tiempo. */
    long secondsLeft() {
        return Math.max(0, (lastReset + minutes() * 60_000L - System.currentTimeMillis()) / 1000L);
    }

    /** Porcentaje del pozo ya minado (aprox., por bloques rotos desde el último reinicio). */
    int percentMined(Box b) {
        return (int) Math.min(100, mined * 100L / Math.max(1, b.volume()));
    }

    int resetPercent() {
        return percent();
    }

    boolean isResetting() {
        return resetting;
    }

    /** Reinicio manual (staff). Devuelve false si los chunks no están cargados o ya se está reiniciando. */
    boolean resetNow(World w, Box b) {
        if (resetting) {
            return false;
        }
        w.getChunkAtAsync(b.oreX1() >> 4, b.oreZ1() >> 4).thenRun(() -> reset(w, b, () -> { }));
        return true;
    }

    /** Entrada de la mina: dentro de la caseta, junto al pozo. */
    static Location entrance(World w, Box b) {
        return new Location(w, b.sx() + 0.5, b.g() + 2, b.sz() + 1.5, 180, 30);
    }

    private void tick() {
        Village.Placed v = plugin.placedVillage();
        Box b = v == null ? null : v.mine();
        World w = v == null ? null : Bukkit.getWorld(v.world());
        if (b == null || w == null || resetting || plugin.villageBuilding()) {
            return;
        }
        long left = lastReset + minutes() * 60_000L - System.currentTimeMillis();
        boolean empty = mined * 100L >= (long) b.volume() * percent();
        if (left <= 30_000L && left > 0 && !warned) {
            warned = true;
            for (Player p : w.getPlayers()) {
                if (b.inShell(p.getLocation().getBlockX(), p.getLocation().getBlockY(), p.getLocation().getBlockZ())) {
                    plugin.send(p, "mine-reset-soon");
                }
            }
        }
        if (left <= 0 || empty) {
            // los chunks de la mina pueden estar descargados si nadie anda cerca: solo se rellena si están cargados
            if (w.isChunkLoaded(b.oreX1() >> 4, b.oreZ1() >> 4) && w.isChunkLoaded(b.oreX2() >> 4, b.oreZ2() >> 4)) {
                reset(w, b, () -> { });
            }
        }
    }
}
