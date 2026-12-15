package com.minecaftnetwork.survival;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.Locale;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;

/**
 * Votos (T1.5): {@code /ns voto <jugador> <sitio>} (lo ejecuta un plugin de votos en la consola). Un premio por sitio,
 * por conexión y por día ({@code vote_log}); con el jugador conectado revisa el tiempo activo y suma la racha.
 */
final class Votes {

    private final NetworkSurvival plugin;
    private final NamespacedKey dayKey;
    private final NamespacedKey streakKey;

    Votes(NetworkSurvival plugin) {
        this.plugin = plugin;
        this.dayKey = new NamespacedKey(plugin, "voto-dia");
        this.streakKey = new NamespacedKey(plugin, "voto-racha");
    }

    /** args = ["voto", jugador, sitio] */
    void command(CommandSender s, String[] args) {
        if (args.length < 3 || !plugin.getConfig().getBoolean("votos.activo", true)) {
            s.sendMessage("Uso: /ns voto <jugador> <sitio>");
            return;
        }
        OfflinePlayer o = Bukkit.getOfflinePlayerIfCached(args[1]);
        AsyncDb db = plugin.dataLayer() == null ? null : plugin.dataLayer().db();
        if (o == null || db == null) {
            s.sendMessage("Voto ignorado: jugador desconocido o sin base de datos (" + args[1] + ").");
            return;
        }
        String site = args[2].toLowerCase(Locale.ROOT);
        site = site.length() > 32 ? site.substring(0, 32) : site;
        byte[] ip = plugin.antiAlt().ipHash(o.getUniqueId());
        byte[] key = ip != null ? ip : sha256(o.getUniqueId().toString());   // desconectado: límite por cuenta
        UUID id = o.getUniqueId();
        String siteName = site;
        LocalDate today = LocalDate.now();
        db.query(c -> {
            try (PreparedStatement ps = c.prepareStatement("INSERT IGNORE INTO vote_log (day, site, ip_hash, uuid, voted_at) VALUES (?, ?, ?, ?, ?)")) {
                ps.setDate(1, Date.valueOf(today));
                ps.setString(2, siteName);
                ps.setBytes(3, key);
                ps.setBytes(4, EconomyStore.bytes(id));
                ps.setTimestamp(5, new Timestamp(System.currentTimeMillis()));
                return ps.executeUpdate() == 1;
            }
        }).whenComplete((fresh, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (err != null) {
                plugin.getLogger().warning("Voto de " + o.getName() + " no guardado: " + AsyncDb.unwrap(err).getMessage());
                return;
            }
            if (!fresh) {
                plugin.send(Bukkit.getConsoleSender(), "vote-repeated", "jugador", String.valueOf(o.getName()), "sitio", siteName);
                return;
            }
            reward(o, siteName, today);
        }));
    }

    private void reward(OfflinePlayer o, String site, LocalDate today) {
        double money = plugin.getConfig().getDouble("votos.dinero", 250);
        Player p = o.getPlayer();
        if (p == null) {
            plugin.shop().payOffline(o, money, "voto", site);   // sin racha: se cuenta al votar conectado
            plugin.getLogger().info("Voto de " + o.getName() + " en " + site + ": pagado " + money + " (desconectado, sin racha).");
            return;
        }
        if (!plugin.antiAlt().faucet(p, true)) {
            return;
        }
        double paid = plugin.shop().pay(p, money, "voto", site);
        if (plugin.pass() != null) {
            plugin.pass().xp(p, "voto");   // T5.6
        }
        plugin.send(p, "vote-thanks", "sitio", site, "dinero", plugin.shop().money(paid));
        String crate = plugin.getConfig().getString("votos.llave", "");
        if (crate != null && !crate.isBlank()) {
            plugin.crates().giveKeys(p.getUniqueId(), crate, 1);
        }
        // racha: días seguidos con al menos un voto
        long day = today.toEpochDay();
        var pdc = p.getPersistentDataContainer();
        Long last = pdc.get(dayKey, PersistentDataType.LONG);
        int streak = pdc.getOrDefault(streakKey, PersistentDataType.INTEGER, 0);
        if (last == null || last != day) {
            streak = last != null && last == day - 1 ? streak + 1 : 1;
            pdc.set(dayKey, PersistentDataType.LONG, day);
            pdc.set(streakKey, PersistentDataType.INTEGER, streak);
            double bonus = plugin.getConfig().getDouble("votos.racha." + streak, 0);
            if (bonus > 0) {
                bonus = plugin.shop().pay(p, bonus, "voto-racha", streak + " días");
                plugin.send(p, "vote-streak", "dias", String.valueOf(streak), "dinero", plugin.shop().money(bonus));
            }
        }
    }

    private static byte[] sha256(String s) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
