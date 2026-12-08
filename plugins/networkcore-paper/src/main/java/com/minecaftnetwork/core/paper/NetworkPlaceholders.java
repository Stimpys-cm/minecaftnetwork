package com.minecaftnetwork.core.paper;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.Statistic;
import org.bukkit.entity.Player;
import org.bukkit.plugin.RegisteredServiceProvider;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

/**
 * Placeholders %mcn_<nombre>% con datos reales del servidor:
 * balance, kills, deaths, kdr, playtime, level, exp, health, x, y, z, world, online, tps y tps_colored.
 * Si un dato no existe (por ejemplo, sin economía) devuelve "0" o "-", nunca un error.
 */
final class NetworkPlaceholders extends PlaceholderExpansion {

    private final NetworkCorePaper plugin;
    private final DecimalFormat money = new DecimalFormat("#,##0.##", DecimalFormatSymbols.getInstance(Locale.US));
    private final DecimalFormat ratio = new DecimalFormat("0.00", DecimalFormatSymbols.getInstance(Locale.US));
    private final DecimalFormat tps = new DecimalFormat("0.0", DecimalFormatSymbols.getInstance(Locale.US));
    private Economy economy;
    private boolean economyChecked;

    NetworkPlaceholders(NetworkCorePaper plugin) {
        this.plugin = plugin;
    }

    @Override
    public String getIdentifier() {
        return "mcn";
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

    private Economy economy() {
        if (!economyChecked || economy == null) {
            economyChecked = true;
            try {
                RegisteredServiceProvider<Economy> rsp = Bukkit.getServicesManager().getRegistration(Economy.class);
                economy = rsp == null ? null : rsp.getProvider();
            } catch (NoClassDefFoundError e) {
                economy = null; // Vault no instalado
            }
        }
        return economy;
    }

    /** TPS del último minuto según Paper, sin pasar de 20. */
    private static double tps() {
        return Math.min(20.0, Bukkit.getTPS()[0]);
    }

    @Override
    public String onRequest(OfflinePlayer offline, String params) {
        if (params.equalsIgnoreCase("online")) {
            return String.valueOf(Bukkit.getOnlinePlayers().size());
        }
        if (params.equalsIgnoreCase("tps")) {
            return tps.format(tps());
        }
        if (params.equalsIgnoreCase("tps_colored")) {
            double v = tps();
            String color = v >= 18 ? "&a" : v >= 15 ? "&e" : "&c";
            return color + tps.format(v);
        }
        if (offline == null) {
            return "";
        }
        Player p = offline.getPlayer();
        switch (params.toLowerCase(Locale.ROOT)) {
            case "balance": {
                Economy eco = economy();
                return eco == null ? "0" : money.format(eco.getBalance(offline));
            }
            case "kills":
                return p == null ? "0" : String.valueOf(p.getStatistic(Statistic.PLAYER_KILLS));
            case "deaths":
                return p == null ? "0" : String.valueOf(p.getStatistic(Statistic.DEATHS));
            case "kdr": {
                if (p == null) {
                    return "0.00";
                }
                int k = p.getStatistic(Statistic.PLAYER_KILLS);
                int d = p.getStatistic(Statistic.DEATHS);
                return ratio.format(d == 0 ? k : (double) k / d);
            }
            case "playtime": {
                if (p == null) {
                    return "0m";
                }
                long minutes = p.getStatistic(Statistic.PLAY_ONE_MINUTE) / 20L / 60L;
                long hours = minutes / 60;
                return hours > 0 ? hours + "h " + (minutes % 60) + "m" : minutes + "m";
            }
            case "level":
                return p == null ? "0" : String.valueOf(p.getLevel());
            case "health":
                return p == null ? "0" : String.valueOf((int) Math.ceil(p.getHealth()));
            case "exp":
                return p == null ? "0%" : Math.round(p.getExp() * 100) + "%";
            case "x":
                return p == null ? "-" : String.valueOf(p.getLocation().getBlockX());
            case "y":
                return p == null ? "-" : String.valueOf(p.getLocation().getBlockY());
            case "z":
                return p == null ? "-" : String.valueOf(p.getLocation().getBlockZ());
            case "world":
                return p == null ? "-" : p.getWorld().getName();
            default:
                return null;
        }
    }
}
