package com.minecaftnetwork.survival;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/**
 * Avisos al entrar, juntos. En vez de que cada módulo mande su línea suelta (recompensa diaria, ciudad, etc.), cada uno
 * deja su aviso aquí y a los pocos segundos sale un solo bloque: un encabezado y una viñeta por aviso. Si no hay avisos,
 * no sale nada.
 */
final class JoinDigest {

    private final NetworkSurvival plugin;
    private final Map<UUID, List<Component>> pending = new ConcurrentHashMap<>();

    JoinDigest(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    /** Deja un aviso (ya armado, sin prefijo). Los primeros avisos programan la salida del bloque. */
    void add(Player p, Component line) {
        boolean first = pending.get(p.getUniqueId()) == null;
        pending.computeIfAbsent(p.getUniqueId(), k -> new ArrayList<>()).add(line);
        if (first) {
            long wait = Math.max(20L, plugin.getConfig().getLong("entrada.espera-segundos", 7) * 20L);
            Bukkit.getScheduler().runTaskLater(plugin, () -> flush(p), wait);
        }
    }

    private void flush(Player p) {
        List<Component> lines = pending.remove(p.getUniqueId());
        if (lines == null || lines.isEmpty() || !p.isOnline()) {
            return;
        }
        p.sendMessage(plugin.text("digest-header"));
        for (Component line : lines) {
            p.sendMessage(plugin.text("digest-bullet").append(line));
        }
    }

    void forget(UUID id) {
        pending.remove(id);
    }
}
