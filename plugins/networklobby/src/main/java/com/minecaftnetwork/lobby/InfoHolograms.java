package com.minecaftnetwork.lobby;

import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Hologramas de información del config.yml (sección holograms) con datos en vivo:
 * <online>, <count:servidor> y <status:servidor>.
 */
public final class InfoHolograms {

    private static final Pattern TOKEN = Pattern.compile("<(count|status):([a-zA-Z0-9_-]+)>");

    private final NetworkLobby plugin;
    private final NamespacedKey tag;
    private final Map<String, Hologram> holograms = new LinkedHashMap<>();
    private final Map<String, List<String>> templates = new LinkedHashMap<>();

    public InfoHolograms(NetworkLobby plugin) {
        this.plugin = plugin;
        this.tag = new NamespacedKey(plugin, "info_hologram");
    }

    public void spawnAll() {
        despawnAll();
        // Si el config.yml es de una versión anterior y no tiene la sección, se usan los del plugin.
        ConfigurationSection sec = plugin.getConfig().isConfigurationSection("holograms")
                ? plugin.getConfig().getConfigurationSection("holograms")
                : plugin.getConfig().getDefaults() == null ? null
                : plugin.getConfig().getDefaults().getConfigurationSection("holograms");
        if (sec == null) {
            return;
        }
        for (String id : sec.getKeys(false)) {
            ConfigurationSection h = sec.getConfigurationSection(id);
            if (h == null || !h.getBoolean("enabled", true)) {
                continue;
            }
            Location at = parse(h.getString("location", ""));
            if (at == null) {
                plugin.getLogger().warning("Holograma " + id + ": location debe ser \"x,y,z\".");
                continue;
            }
            holograms.put(id, new Hologram(tag, at));
            templates.put(id, h.getStringList("lines"));
        }
        refresh();
    }

    private Location parse(String s) {
        String[] p = s.split(",");
        if (p.length < 3) {
            return null;
        }
        try {
            return new Location(plugin.world(), Double.parseDouble(p[0].trim()), Double.parseDouble(p[1].trim()),
                    Double.parseDouble(p[2].trim()));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Sustituye los datos en vivo de una línea (también la usan los NPCs y el selector). */
    public String fill(String line) {
        String out = line.replace("<online>", String.valueOf(plugin.link().total()));
        Matcher m = TOKEN.matcher(out);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String server = m.group(2);
            String value = m.group(1).equals("count")
                    ? String.valueOf(plugin.link().count(server))
                    : statusText(server);
            m.appendReplacement(sb, Matcher.quoteReplacement(value));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    public String statusText(String server) {
        Boolean online = plugin.link().online(server);
        if (plugin.link().maintenance()) {
            return Msg.raw("status-maintenance");
        }
        if (online == null) {
            return Msg.raw("status-unknown");
        }
        return Msg.raw(online ? "status-online" : "status-offline");
    }

    public void refresh() {
        for (var e : holograms.entrySet()) {
            List<Component> lines = new ArrayList<>();
            for (String l : templates.getOrDefault(e.getKey(), List.of())) {
                lines.add(Msg.MM.deserialize(fill(l)));
            }
            e.getValue().set(lines);
        }
    }

    public void despawnAll() {
        holograms.values().forEach(Hologram::remove);
        holograms.clear();
        templates.clear();
    }
}
