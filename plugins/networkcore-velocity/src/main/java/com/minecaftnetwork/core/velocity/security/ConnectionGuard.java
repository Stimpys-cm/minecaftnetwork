package com.minecaftnetwork.core.velocity.security;

import com.minecaftnetwork.core.velocity.config.ConfigManager;
import com.minecaftnetwork.core.velocity.config.CoreConfig;
import com.velocitypowered.api.event.PostOrder;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PreLoginEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import net.kyori.adventure.text.Component;

import java.net.InetAddress;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Protección básica contra bots: limita intentos de conexión por IP y cuentas simultáneas por IP.
 * Complementa el login-ratelimit de Velocity sin afectar a jugadores normales.
 */
public final class ConnectionGuard {

    private final ProxyServer proxy;
    private final ConfigManager configs;
    private final Map<String, Deque<Long>> attempts = new ConcurrentHashMap<>();

    public ConnectionGuard(ProxyServer proxy, ConfigManager configs) {
        this.proxy = proxy;
        this.configs = configs;
    }

    @Subscribe(order = PostOrder.FIRST)
    public void onPreLogin(PreLoginEvent event) {
        CoreConfig.ConnectionGuard cfg = configs.get().connectionGuard;
        if (!cfg.enabled) {
            return;
        }
        InetAddress address = event.getConnection().getRemoteAddress().getAddress();
        if (cfg.exemptLocalAddresses && (address.isLoopbackAddress() || address.isSiteLocalAddress())) {
            return;
        }
        String ip = address.getHostAddress();
        long now = System.currentTimeMillis();
        Deque<Long> list = attempts.computeIfAbsent(ip, k -> new ArrayDeque<>());
        synchronized (list) {
            while (!list.isEmpty() && now - list.peekFirst() > cfg.loginWindowMillis) {
                list.pollFirst();
            }
            list.addLast(now);
            if (list.size() > cfg.maxLoginsPerIp) {
                event.setResult(PreLoginEvent.PreLoginComponentResult.denied(text("conn-too-fast")));
                return;
            }
        }
        long sameIp = proxy.getAllPlayers().stream()
                .map(Player::getRemoteAddress)
                .filter(a -> a.getAddress().getHostAddress().equals(ip))
                .count();
        if (sameIp >= cfg.maxAccountsPerIp) {
            event.setResult(PreLoginEvent.PreLoginComponentResult.denied(text("conn-too-many-accounts")));
        }
    }

    /** Limpia IPs sin intentos recientes (se llama cada pocos minutos). */
    public void cleanup() {
        long now = System.currentTimeMillis();
        long window = configs.get().connectionGuard.loginWindowMillis;
        attempts.entrySet().removeIf(e -> {
            synchronized (e.getValue()) {
                return e.getValue().isEmpty() || now - e.getValue().peekLast() > window;
            }
        });
    }

    private Component text(String key) {
        String template = configs.get().messages.getOrDefault(key, key);
        return com.minecaftnetwork.core.velocity.util.Text.MM.deserialize(template);
    }
}
