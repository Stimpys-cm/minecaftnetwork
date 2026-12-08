package com.minecaftnetwork.lobby;

import org.bukkit.Bukkit;
import org.bukkit.DyeColor;
import org.bukkit.Location;
import org.bukkit.entity.Ageable;
import org.bukkit.entity.Bee;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Sheep;
import org.bukkit.entity.Sittable;
import org.bukkit.entity.Tameable;
import org.bukkit.persistence.PersistentDataType;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Mascotas del lobby: un animal bebé que sigue a su dueño. Son invulnerables, no empujan
 * y nadie puede interactuar con ellas. Desaparecen al salir del lobby.
 */
public final class Pets {

    private static final Map<String, EntityType> TYPES = Map.of(
            "cerdito", EntityType.PIG,
            "pollito", EntityType.CHICKEN,
            "lobito", EntityType.WOLF,
            "gatito", EntityType.CAT,
            "panda", EntityType.PANDA,
            "loro", EntityType.PARROT,
            "oveja", EntityType.SHEEP,
            "snifflet", EntityType.SNIFFER,
            "abeja", EntityType.BEE);

    private record Spawned(String id, LivingEntity entity) {}

    private final NetworkLobby plugin;
    private final Map<UUID, Spawned> pets = new HashMap<>();

    public Pets(NetworkLobby plugin) {
        this.plugin = plugin;
    }

    /** Saca, cambia o quita la mascota según lo elegido. */
    public void update(Player p) {
        Cosmetics.Item want = plugin.cosmetics().active(p, Cosmetics.Category.PET);
        Spawned now = pets.get(p.getUniqueId());
        boolean allowed = want != null && p.getWorld().equals(plugin.world()) && !plugin.isBuilder(p)
                && p.getGameMode() != org.bukkit.GameMode.SPECTATOR;
        if (now != null && (!allowed || !now.id().equals(want.id()) || !now.entity().isValid())) {
            now.entity().remove();
            pets.remove(p.getUniqueId());
            now = null;
        }
        if (allowed && now == null) {
            LivingEntity e = spawn(p, want);
            if (e != null) {
                pets.put(p.getUniqueId(), new Spawned(want.id(), e));
                hideFromHiders(e, p);
            }
        }
    }

    private LivingEntity spawn(Player owner, Cosmetics.Item item) {
        EntityType type = TYPES.get(item.id());
        if (type == null || type.getEntityClass() == null) {
            return null;
        }
        Location at = owner.getLocation().add(owner.getLocation().getDirection().setY(0).normalize().multiply(-1.5));
        Entity e = owner.getWorld().spawn(at, type.getEntityClass(), ent -> {
            ent.setPersistent(false);
            ent.setInvulnerable(true);
            ent.setSilent(true);
            ent.getPersistentDataContainer().set(plugin.npcs().tag(), PersistentDataType.STRING, "pet");
            ent.customName(Msg.item(Msg.raw("pet-name").replace("<pet>", item.name()), "owner", owner.getName()));
            ent.setCustomNameVisible(false);
            if (ent instanceof LivingEntity le) {
                le.setCollidable(false);
                le.setRemoveWhenFarAway(false);
            }
            if (ent instanceof Ageable a) {
                a.setBaby();
                a.setAgeLock(true);
            }
            if (ent instanceof Tameable t) {
                t.setTamed(true);
                t.setOwner(owner);
            }
            if (ent instanceof Sittable s) {
                s.setSitting(false);
            }
            if (ent instanceof Sheep sh) {
                sh.setColor(DyeColor.PINK);
                // jeb_ hace que la oveja cambie de color (Java y Bedrock).
                sh.customName(net.kyori.adventure.text.Component.text("jeb_"));
            }
            if (ent instanceof Bee b) {
                b.setAnger(0);
                b.setHasStung(false);
                b.setCannotEnterHiveTicks(Integer.MAX_VALUE);
            }
        });
        return e instanceof LivingEntity le ? le : null;
    }

    /** Cada medio segundo: la mascota sigue a su dueño (y se teletransporta si se queda lejos). */
    public void tick() {
        var it = pets.entrySet().iterator();
        while (it.hasNext()) {
            var en = it.next();
            Player owner = Bukkit.getPlayer(en.getKey());
            LivingEntity pet = en.getValue().entity();
            if (owner == null || !owner.isOnline() || !pet.isValid() || !owner.getWorld().equals(pet.getWorld())) {
                pet.remove();
                it.remove();
                continue;
            }
            double d = pet.getLocation().distanceSquared(owner.getLocation());
            if (d > 14 * 14) {
                pet.teleport(owner.getLocation().add(owner.getLocation().getDirection().setY(0).normalize().multiply(-1.5)));
            } else if (d > 3 * 3 && pet instanceof Mob mob) {
                mob.getPathfinder().moveTo(owner.getLocation(), 1.35);
            }
        }
    }

    /** Quien tiene ocultos a los jugadores tampoco ve sus mascotas. */
    public void hideFromHiders(LivingEntity pet, Player owner) {
        for (Player viewer : owner.getWorld().getPlayers()) {
            if (!viewer.equals(owner) && plugin.hotbar().isHiding(viewer)
                    && !owner.hasPermission("networklobby.alwaysvisible")) {
                viewer.hideEntity(plugin, pet);
            }
        }
    }

    /** Al ocultar o mostrar jugadores se aplica también a las mascotas. */
    public void refreshVisibility(Player viewer) {
        boolean hiding = plugin.hotbar().isHiding(viewer);
        for (var en : pets.entrySet()) {
            if (en.getKey().equals(viewer.getUniqueId())) {
                continue;
            }
            Player owner = Bukkit.getPlayer(en.getKey());
            LivingEntity pet = en.getValue().entity();
            if (hiding && owner != null && !owner.hasPermission("networklobby.alwaysvisible")) {
                viewer.hideEntity(plugin, pet);
            } else {
                viewer.showEntity(plugin, pet);
            }
        }
    }

    public void remove(UUID owner) {
        Spawned s = pets.remove(owner);
        if (s != null) {
            s.entity().remove();
        }
    }

    public void removeAll() {
        pets.values().forEach(s -> s.entity().remove());
        pets.clear();
    }
}
