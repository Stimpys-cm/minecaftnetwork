package com.minecaftnetwork.survival;

import org.bukkit.Bukkit;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Properties;

/**
 * Botanic Protection: anti-xray de Paper para los tres mundos del Survival.
 *
 * <p>Paper 26.1 guarda la configuración de cada mundo en world/dimensions/minecraft/&lt;dimensión&gt;/paper-world.yml y
 * la lee al cargar el mundo. Este código corre en {@code onLoad}, antes de que se carguen los mundos, así que también
 * vale para un mundo recién regenerado. Valores recomendados por PaperMC (engine-mode 1, https://docs.papermc.io/paper/anti-xray/).
 *
 * <p>No pisa nada: si el archivo ya tiene una sección anti-xray (por ejemplo, editada a mano), se deja como está.
 */
final class AntiXray {

    private static final String OVERWORLD = """
            anticheat:
              anti-xray:
                enabled: true
                engine-mode: 1
                hidden-blocks:
                - copper_ore
                - deepslate_copper_ore
                - raw_copper_block
                - gold_ore
                - deepslate_gold_ore
                - iron_ore
                - deepslate_iron_ore
                - raw_iron_block
                - coal_ore
                - deepslate_coal_ore
                - lapis_ore
                - deepslate_lapis_ore
                - chest
                - diamond_ore
                - deepslate_diamond_ore
                - redstone_ore
                - deepslate_redstone_ore
                - emerald_ore
                - deepslate_emerald_ore
                lava-obscures: false
                max-block-height: 64
                replacement-blocks: []
                update-radius: 2
                use-permission: false
            """;

    private static final String NETHER = """
            anticheat:
              anti-xray:
                enabled: true
                engine-mode: 1
                hidden-blocks:
                - ancient_debris
                - nether_gold_ore
                - nether_quartz_ore
                lava-obscures: false
                max-block-height: 128
                replacement-blocks: []
                update-radius: 2
                use-permission: false
            """;

    private static final String END = """
            anticheat:
              anti-xray:
                enabled: false
            """;

    private AntiXray() {
    }

    static void writeWorldOverrides(NetworkSurvival plugin) {
        if (!plugin.getConfig().getBoolean("anti-xray.activado", true)) {
            return;
        }
        File root = Bukkit.getWorldContainer();
        File level = new File(root, levelName(root));
        File dims = new File(level, "dimensions" + File.separator + "minecraft");
        write(plugin, new File(dims, "overworld"), OVERWORLD);
        write(plugin, new File(dims, "the_nether"), NETHER);
        write(plugin, new File(dims, "the_end"), END);
    }

    /** Anti-xray para un mundo extra (recursos), antes de crearlo o cargarlo. */
    static void writeForWorld(NetworkSurvival plugin, String worldName) {
        if (!plugin.getConfig().getBoolean("anti-xray.activado", true)) {
            return;
        }
        File root = Bukkit.getWorldContainer();
        File level = new File(root, levelName(root));
        write(plugin, new File(level, "dimensions" + File.separator + "minecraft" + File.separator + worldName), OVERWORLD);
    }

    private static String levelName(File root) {
        Properties p = new Properties();
        try (InputStream in = new FileInputStream(new File(root, "server.properties"))) {
            p.load(in);
        } catch (IOException e) {
            return "world";
        }
        String name = p.getProperty("level-name", "world").trim();
        return name.isEmpty() ? "world" : name;
    }

    private static void write(NetworkSurvival plugin, File dir, String block) {
        File file = new File(dir, "paper-world.yml");
        try {
            if (file.exists()) {
                String text = Files.readString(file.toPath(), StandardCharsets.UTF_8);
                if (text.contains("anti-xray:")) {
                    return;   // ya configurado (por nosotros o a mano)
                }
                if (text.lines().anyMatch(l -> l.startsWith("anticheat:"))) {
                    plugin.getLogger().warning(file + " ya tiene una sección anticheat; añade anti-xray a mano.");
                    return;
                }
                String sep = text.isEmpty() || text.endsWith("\n") ? "" : "\n";
                Files.writeString(file.toPath(), text + sep + block, StandardCharsets.UTF_8);
            } else {
                if (!dir.exists() && !dir.mkdirs()) {
                    throw new IOException("no se pudo crear " + dir);
                }
                Files.writeString(file.toPath(), block, StandardCharsets.UTF_8);
            }
            plugin.getLogger().info("Anti-xray activado en " + file);
        } catch (IOException e) {
            plugin.getLogger().warning("No se pudo escribir el anti-xray en " + file + ": " + e.getMessage());
        }
    }
}
