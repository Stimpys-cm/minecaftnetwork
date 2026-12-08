package com.minecaftnetwork.lobby;

import net.luckperms.api.LuckPermsProvider;
import org.bukkit.entity.Player;

/** Prefijo del rango desde LuckPerms. Esta clase solo se usa si LuckPerms está instalado en el lobby. */
final class RankInfo {

    private RankInfo() {}

    /** Prefijo en formato & (por ejemplo "&a[VIP] &a"), o vacío. */
    static String prefix(Player p) {
        String prefix = LuckPermsProvider.get().getPlayerAdapter(Player.class).getMetaData(p).getPrefix();
        return prefix == null ? "" : prefix;
    }
}
