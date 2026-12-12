package com.minecaftnetwork.lobby;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/**
 * Avisos al entrar, juntos: recompensa diaria, misiones pendientes y Navidad dejan su aviso aquí y sale un solo bloque
 * (encabezado y una viñeta por aviso) unos segundos después. Sin avisos, no sale nada.
 */
final class JoinDigest {

    private final NetworkLobby plugin;
    private final Map<UUID, List<Component>> pending = new ConcurrentHashMap<>();

    JoinDigest(NetworkLobby plugin) {
        this.plugin = plugin;
    }

    void add(Player p, String key, String... pairs) {
        boolean first = pending.get(p.getUniqueId()) == null;
        pending.computeIfAbsent(p.getUniqueId(), k -> new ArrayList<>()).add(Msg.get(key, pairs));
        if (first) {
            long wait = Math.max(20L, plugin.getConfig().getLong("entrada.espera-segundos", 8) * 20L);
            Bukkit.getScheduler().runTaskLater(plugin, () -> flush(p), wait);
        }
    }

    private void flush(Player p) {
        List<Component> lines = pending.remove(p.getUniqueId());
        if (lines == null || lines.isEmpty() || !p.isOnline()) {
            return;
        }
        p.sendMessage(Msg.get("digest-header"));
        for (Component line : lines) {
            p.sendMessage(Msg.get("digest-bullet").append(line));
        }
    }

    void forget(UUID id) {
        pending.remove(id);
    }
}
