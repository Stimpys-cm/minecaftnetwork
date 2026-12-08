package com.minecaftnetwork.lobby;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;

import java.util.List;

/** Un modo de juego del selector (Survival, SkyWars...). */
public record Mode(String id, String server, String name, Material icon, int slot, String bedrockImage, String skin,
                   List<String> description) {

    static Mode from(String id, ConfigurationSection s) {
        Material icon = Material.matchMaterial(s.getString("icon", "GRASS_BLOCK"));
        return new Mode(id, s.getString("server", id), s.getString("name", id),
                icon == null ? Material.GRASS_BLOCK : icon, s.getInt("slot", 13),
                s.getString("bedrock-image", ""), s.getString("skin", null), s.getStringList("description"));
    }
}
