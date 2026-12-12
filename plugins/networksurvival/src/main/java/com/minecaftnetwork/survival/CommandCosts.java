package com.minecaftnetwork.survival;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

/**
 * Cobra /home, /tpa y /warp de EssentialsX con Botanic Economy (antes los cobraba Essentials con su propia
 * economía, que ya no se usa). Se revisa el saldo al escribir el comando y se cobra solo cuando Essentials
 * teletransporta de verdad (causa COMMAND). Costos en costos-viaje; el staff no paga.
 */
final class CommandCosts implements Listener {

    private record Pending(String key, double cost, long until) {}

    private static final Map<String, String> COMMANDS = new HashMap<>();
    static {
        for (String c : List.of("home", "homes", "ehome", "ehomes")) COMMANDS.put(c, "home");
        for (String c : List.of("tpa", "call", "tpask", "etpa", "ecall", "etpask")) COMMANDS.put(c, "tpa");
        for (String c : List.of("warp", "ewarp")) COMMANDS.put(c, "warp");
    }

    private final NetworkSurvival plugin;
    private final Map<UUID, Pending> pending = new HashMap<>();

    CommandCosts(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        Player p = e.getPlayer();
        String[] parts = e.getMessage().substring(1).trim().split("\\s+");
        String label = parts[0].toLowerCase(Locale.ROOT);
        label = label.substring(label.indexOf(':') + 1);
        String key = COMMANDS.get(label);
        if (key == null || free(p) || (key.equals("warp") && parts.length < 2)) {
            return;   // /warp solo lista los warps
        }
        double cost = Math.max(0, plugin.getConfig().getDouble("costos-viaje." + key, 0));
        if (cost <= 0 || !plugin.shop().hasEconomy()) {
            return;
        }
        if (plugin.shop().balance(p) < cost) {
            e.setCancelled(true);
            plugin.send(p, "trip-no-money", "cost", plugin.shop().money(cost), "balance", plugin.shop().money(plugin.shop().balance(p)));
            return;
        }
        // /tpa espera a que el otro acepte (Essentials: 120 s); los demás teletransportan en pocos segundos
        long window = plugin.getConfig().getLong("costos-viaje.espera-segundos." + key, key.equals("tpa") ? 130 : 20);
        pending.put(p.getUniqueId(), new Pending(key, cost, System.currentTimeMillis() + window * 1000));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        if (e.getCause() != PlayerTeleportEvent.TeleportCause.COMMAND) {
            return;
        }
        Pending t = pending.remove(e.getPlayer().getUniqueId());
        if (t == null || t.until() < System.currentTimeMillis()) {
            return;
        }
        Player p = e.getPlayer();
        if (!plugin.shop().withdraw(p, t.cost(), "viaje-" + t.key(), "/" + t.key())) {
            e.setCancelled(true);
            plugin.send(p, "trip-no-money", "cost", plugin.shop().money(t.cost()), "balance", plugin.shop().money(plugin.shop().balance(p)));
            return;
        }
        plugin.send(p, "travel-paid", "cost", plugin.shop().money(t.cost()));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        pending.remove(e.getPlayer().getUniqueId());
    }

    private static boolean free(Player p) {
        return p.hasPermission("essentials.nocommandcost.all") || p.hasPermission(Commands.ADMIN);
    }
}
