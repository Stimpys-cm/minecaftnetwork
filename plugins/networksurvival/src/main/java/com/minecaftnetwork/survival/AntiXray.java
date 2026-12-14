package com.minecaftnetwork.survival;

import org.bukkit.Bukkit;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Properties;

/**
 * Botanic Protection: anti-xray de Paper para los mundos del Survival.
 *
 * <p>Paper 26.1 guarda la configuración de cada mundo en world/dimensions/minecraft/&lt;dimensión&gt;/paper-world.yml y
 * la lee al cargar el mundo. Este código corre en {@code onLoad}, antes de que se carguen los mundos, así que también
 * vale para un mundo recién regenerado.
 *
 * <p>Modo 3 con {@code air} entre los bloques ocultos (valores de PaperMC, https://docs.papermc.io/paper/anti-xray/):
 * el cliente recibe menas falsas por todas partes, también en las paredes de las cuevas, así que un paquete de
 * texturas xray solo ve un mar de menas falsas. El modo 1 de antes solo escondía las menas enterradas del todo.
 *
 * <p>Una sección anti-xray hecha a mano se respeta; la que escribimos antes en modo 1 se sube a modo 3.
 */
final class AntiXray {

    private static final List<String> OVERWORLD_HIDDEN = List.of("air", "copper_ore", "deepslate_copper_ore", "raw_copper_block",
            "diamond_ore", "deepslate_diamond_ore", "gold_ore", "deepslate_gold_ore", "iron_ore", "deepslate_iron_ore",
            "raw_iron_block", "lapis_ore", "deepslate_lapis_ore", "redstone_ore", "deepslate_redstone_ore");
    private static final List<String> OVERWORLD_REPLACEMENT = List.of("chest", "amethyst_block", "andesite", "budding_amethyst",
            "calcite", "coal_ore", "deepslate_coal_ore", "deepslate", "diorite", "dirt", "emerald_ore", "deepslate_emerald_ore",
            "granite", "gravel", "oak_planks", "smooth_basalt", "stone", "tuff");
    private static final List<String> NETHER_HIDDEN = List.of("air", "ancient_debris", "bone_block", "glowstone", "magma_block",
            "nether_bricks", "nether_gold_ore", "nether_quartz_ore", "polished_blackstone_bricks");
    private static final List<String> NETHER_REPLACEMENT = List.of("basalt", "blackstone", "gravel", "netherrack", "soul_sand", "soul_soil");

    private record Settings(boolean enabled, List<String> hidden, List<String> replacement, int maxHeight) {
    }

    private static final Settings OVERWORLD = new Settings(true, OVERWORLD_HIDDEN, OVERWORLD_REPLACEMENT, 64);
    private static final Settings NETHER = new Settings(true, NETHER_HIDDEN, NETHER_REPLACEMENT, 128);
    private static final Settings END = new Settings(false, List.of(), List.of(), 0);
    private static final String KEY = "anticheat.anti-xray";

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

    private static void write(NetworkSurvival plugin, File dir, Settings set) {
        File file = new File(dir, "paper-world.yml");
        try {
            YamlConfiguration y = new YamlConfiguration();
            if (file.exists()) {
                y.load(file);
                if (y.isConfigurationSection(KEY) && !ourOldMode1(y)) {
                    return;   // ya en modo nuevo, o editado a mano
                }
            } else if (!dir.exists() && !dir.mkdirs()) {
                throw new IOException("no se pudo crear " + dir);
            }
            boolean upgrade = y.isConfigurationSection(KEY);
            y.set(KEY, null);
            y.set(KEY + ".enabled", set.enabled());
            if (set.enabled()) {
                y.set(KEY + ".engine-mode", 3);
                y.set(KEY + ".hidden-blocks", set.hidden());
                y.set(KEY + ".replacement-blocks", set.replacement());
                y.set(KEY + ".lava-obscures", false);
                y.set(KEY + ".max-block-height", set.maxHeight());
                y.set(KEY + ".update-radius", 2);
                y.set(KEY + ".use-permission", false);
            }
            if (file.exists()) {
                Files.copy(file.toPath(), new File(dir, "paper-world.yml.bak-antixray").toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            y.save(file);
            plugin.getLogger().info((upgrade ? "Anti-xray subido a modo 3 en " : "Anti-xray activado (modo 3) en ") + file);
        } catch (IOException | InvalidConfigurationException e) {
            plugin.getLogger().warning("No se pudo escribir el anti-xray en " + file + ": " + e.getMessage());
        }
    }

    /** La sección que escribía la versión anterior: modo 1 y sin "air" entre los bloques ocultos. */
    private static boolean ourOldMode1(YamlConfiguration y) {
        return y.getInt(KEY + ".engine-mode", 0) == 1 && !y.getStringList(KEY + ".hidden-blocks").contains("air");
    }
}
