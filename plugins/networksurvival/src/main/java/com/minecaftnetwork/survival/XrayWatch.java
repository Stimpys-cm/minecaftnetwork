package com.minecaftnetwork.survival;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Botanic Protection: avisa al staff cuando alguien mina como con xray (muchas vetas valiosas con poca piedra rota).
 * Complementa el anti-xray de Paper (modo 3), que ya hace inútiles los paquetes de texturas xray en Java; esto cubre
 * los trucos que no pasan por el servidor (clientes modificados, Bedrock). Solo avisa: el staff decide.
 */
final class XrayWatch implements Listener, Module {

    private final NetworkSurvival plugin;
    private final Map<UUID, XrayRules> trackers = new HashMap<>();
    private final Map<UUID, Long> lastAlert = new HashMap<>();
    private boolean enabled;
    private XrayRules.Limits limits;
    private long alertEveryMs;
    private int maxY;
    private final Set<Material> ores = new HashSet<>();
    private final Set<Material> stone = new HashSet<>();
    private String message;

    XrayWatch(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "xray";
    }

    @Override
    public void enable() {
        reload();
    }

    @Override
    public void disable() {
        trackers.clear();
    }

    @Override
    public void reload() {
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("anti-xray.alertas");
        enabled = c != null && c.getBoolean("activado", true);
        if (c == null) {
            return;
        }
        limits = new XrayRules.Limits(c.getLong("ventana-minutos", 20) * 60_000L, c.getInt("vetas-minimas", 4), c.getInt("piedra-por-veta", 60));
        alertEveryMs = c.getLong("aviso-cada-minutos", 10) * 60_000L;
        maxY = c.getInt("altura-maxima", 64);
        ores.clear();
        stone.clear();
        for (String s : c.getStringList("menas")) {
            Material m = Material.matchMaterial(s);
            if (m != null) ores.add(m);
        }
        for (String s : c.getStringList("piedra")) {
            Material m = Material.matchMaterial(s);
            if (m != null) stone.add(m);
        }
        message = c.getString("mensaje", "<red>⚠ Posible xray:</red> <white><jugador></white> <gray>encontró <vetas> vetas valiosas en <minutos> min rompiendo solo <piedra> bloques de piedra.");
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (!enabled) {
            return;
        }
        Player p = e.getPlayer();
        if (p.getGameMode() != GameMode.SURVIVAL || p.hasPermission(StaffMode.PERM)) {
            return;
        }
        Block b = e.getBlock();
        Material type = b.getType();
        boolean isOre = ores.contains(type);
        if (!isOre && !stone.contains(type)) {
            return;
        }
        if (b.getY() > maxY && b.getWorld().getEnvironment() == org.bukkit.World.Environment.NORMAL) {
            return;
        }
        if (isOre && plugin.placedBlocks().isPlaced(b)) {
            return;   // menas puestas por jugadores (toque de seda) no cuentan
        }
        long now = System.currentTimeMillis();
        XrayRules t = trackers.computeIfAbsent(p.getUniqueId(), k -> new XrayRules());
        if (!isOre) {
            t.stone(now);
            return;
        }
        if (!t.ore(type.getKey().getKey(), b.getX(), b.getY(), b.getZ(), now)) {
            return;
        }
        XrayRules.Verdict v = t.check(now, limits);
        if (!v.suspicious() || now - lastAlert.getOrDefault(p.getUniqueId(), 0L) < alertEveryMs) {
            return;
        }
        lastAlert.put(p.getUniqueId(), now);
        alert(p, v, b);
    }

    private void alert(Player p, XrayRules.Verdict v, Block b) {
        Component msg = Botanic.MM.deserialize(message,
                Placeholder.unparsed("jugador", p.getName()),
                Placeholder.unparsed("vetas", String.valueOf(v.veins())),
                Placeholder.unparsed("piedra", String.valueOf(v.stone())),
                Placeholder.unparsed("minutos", String.valueOf(limits.windowMs() / 60_000L)))
                .append(Botanic.MM.deserialize(" <click:run_command:'/staff ir " + p.getName() + "'><hover:show_text:'Ir con él (modo staff)'><aqua>[Ir]</aqua></hover></click>"));
        String log = String.format(Locale.ROOT, "Posible xray: %s, %d vetas y %d de piedra en la ventana, en %s %d %d %d",
                p.getName(), v.veins(), v.stone(), b.getWorld().getName(), b.getX(), b.getY(), b.getZ());
        plugin.getLogger().warning(log);
        for (Player s : Bukkit.getOnlinePlayers()) {
            if (s.hasPermission(StaffMode.PERM)) {
                s.sendMessage(msg);
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        // se guarda un rato por si vuelve a entrar para "reiniciar" el contador; se limpia cuando lleva una ventana sin minar
        long now = System.currentTimeMillis();
        trackers.entrySet().removeIf(en -> limits != null && en.getValue().idle(now, limits.windowMs()));
    }
}
