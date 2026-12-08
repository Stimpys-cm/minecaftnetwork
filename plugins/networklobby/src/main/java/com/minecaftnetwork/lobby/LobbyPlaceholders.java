package com.minecaftnetwork.lobby;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;

/**
 * Placeholders %lobby_<dato>% para el scoreboard de TAB y otros plugins:
 * petals, streak, best_streak, reward (¡Lista! o el tiempo que falta), pvp_kills, pvp_deaths,
 * boxes, missions (hechas/de hoy), missions_total, achievements (conseguidos/total) y gifts (regalos de Navidad).
 * Solo se carga si PlaceholderAPI está instalado.
 */
final class LobbyPlaceholders extends PlaceholderExpansion {

    private final NetworkLobby plugin;

    LobbyPlaceholders(NetworkLobby plugin) {
        this.plugin = plugin;
    }

    @Override
    public String getIdentifier() {
        return "lobby";
    }

    @Override
    public String getAuthor() {
        return "Botánica Network";
    }

    @Override
    public String getVersion() {
        return plugin.getPluginMeta().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public String onRequest(OfflinePlayer player, String params) {
        if (player == null) {
            return "";
        }
        PlayerPrefs.Prefs p = plugin.prefs().get(player.getUniqueId());
        return switch (params.toLowerCase()) {
            case "petals", "petalos" -> String.valueOf(p.petals);
            case "streak", "racha" -> String.valueOf(plugin.rewards().currentStreak(p));
            case "best_streak" -> String.valueOf(p.bestStreak);
            case "reward", "recompensa" -> {
                var online = player.getPlayer();
                if (online == null || !plugin.rewards().enabled()) {
                    yield "-";
                }
                yield plugin.rewards().canClaim(online) ? Msg.raw("reward-placeholder-ready")
                        : Msg.raw("reward-placeholder-wait").replace("<time>", plugin.rewards().timeLeft());
            }
            case "pvp_kills" -> String.valueOf(p.pvpKills);
            case "pvp_deaths" -> String.valueOf(p.pvpDeaths);
            case "boxes", "cajas" -> String.valueOf(p.boxes);
            case "missions", "misiones" -> java.time.LocalDate.now().toString().equals(p.missionsDay)
                    ? p.missionsDone.size() + "/" + p.missionProgress.size() : "0/3";
            case "missions_total" -> String.valueOf(p.missionsTotal);
            case "achievements", "logros" -> p.achievements.size() + "/" + plugin.achievements().total();
            case "gifts", "regalos" -> {
                var online = player.getPlayer();
                yield online == null || !plugin.christmas().active() ? "-"
                        : plugin.christmas().found(online) + "/" + plugin.christmas().total();
            }
            default -> null;
        };
    }
}
