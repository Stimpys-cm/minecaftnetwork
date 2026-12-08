package com.minecaftnetwork.core.velocity.util;

import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.cacheddata.CachedMetaData;
import net.luckperms.api.model.group.Group;
import net.luckperms.api.model.user.User;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Lectura de prefijos, colores y peso de rango desde LuckPerms. */
public final class Ranks {

    private final LuckPerms lp;

    public Ranks() {
        this.lp = LuckPermsProvider.get();
    }

    /** group es el grupo principal de LuckPerms (owner, admin, vip, default...). */
    public record Info(String prefix, String suffix, String nameColor, String rankName, int weight, String group) {
        public static final Info EMPTY = new Info("", "", "&7", "Jugador", 0, "default");
    }

    /** Datos de un jugador conectado (LuckPerms ya lo tiene en memoria). */
    public Info info(UUID uuid) {
        User user = lp.getUserManager().getUser(uuid);
        return user == null ? Info.EMPTY : fromUser(user);
    }

    /** Peso de cualquier jugador, conectado o no (carga desde la base de datos si hace falta). */
    public CompletableFuture<Integer> weightOf(String name) {
        return lp.getUserManager().lookupUniqueId(name).thenCompose(uuid -> {
            if (uuid == null) {
                return CompletableFuture.completedFuture(0);
            }
            User online = lp.getUserManager().getUser(uuid);
            if (online != null) {
                return CompletableFuture.completedFuture(fromUser(online).weight());
            }
            return lp.getUserManager().loadUser(uuid).thenApply(u -> fromUser(u).weight());
        });
    }

    private Info fromUser(User user) {
        CachedMetaData meta = user.getCachedData().getMetaData();
        String primary = user.getPrimaryGroup();
        Group group = lp.getGroupManager().getGroup(primary);
        int weight = group == null ? 0 : group.getWeight().orElse(0);
        String rankName = group == null ? primary : group.getFriendlyName();
        String nameColor = Optional.ofNullable(meta.getMetaValue("name-color")).orElse("&7");
        return new Info(
                Optional.ofNullable(meta.getPrefix()).orElse(""),
                Optional.ofNullable(meta.getSuffix()).orElse(""),
                nameColor,
                rankName,
                weight,
                primary == null ? "default" : primary);
    }
}
