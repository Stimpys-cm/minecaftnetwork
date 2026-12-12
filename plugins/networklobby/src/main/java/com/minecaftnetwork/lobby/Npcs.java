package com.minecaftnetwork.lobby;

import io.papermc.paper.datacomponent.item.ResolvableProfile;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** NPCs de cada modo: al hacer clic (Java) o tocar (Bedrock) te mandan al servidor. */
public final class Npcs implements Listener {

    private record Spawned(LobbyData.Npc data, LivingEntity entity, Hologram hologram) {}

    private final NetworkLobby plugin;
    private final NamespacedKey tag;
    private final List<Spawned> spawned = new ArrayList<>();
    private final Map<UUID, Long> clicks = new HashMap<>();

    public Npcs(NetworkLobby plugin) {
        this.plugin = plugin;
        this.tag = new NamespacedKey(plugin, "npc");
    }

    public NamespacedKey tag() {
        return tag;
    }

    public boolean isNpc(Entity e) {
        return e.getPersistentDataContainer().has(tag, PersistentDataType.STRING);
    }

    /** Quita restos de un arranque anterior (por si el servidor se cerró mal). */
    public void purge(World world) {
        for (Entity e : world.getEntities()) {
            if (isNpc(e)) {
                e.remove();
            }
        }
    }

    public void despawnAll() {
        for (Spawned s : spawned) {
            s.entity().remove();
            s.hologram().remove();
        }
        spawned.clear();
    }

    public void spawnAll() {
        despawnAll();
        for (LobbyData.Npc n : plugin.data().npcs) {
            Mode mode = plugin.mode(n.mode());
            if (mode == null || n.location().getWorld() == null) {
                continue;
            }
            n.location().getChunk().addPluginChunkTicket(plugin);
            LivingEntity entity = spawnEntity(n, mode);
            Hologram h = new Hologram(tag, n.location().clone().add(0, 2.55, 0));
            spawned.add(new Spawned(n, entity, h));
        }
        refresh();
    }

    private LivingEntity spawnEntity(LobbyData.Npc n, Mode mode) {
        return spawnBody(n.location(), mode.id(), n.skin() != null ? n.skin() : mode.skin());
    }

    /** Un NPC quieto e invulnerable (Mannequin con skin o el tipo de npc.entity). id = qué hace al tocarlo. */
    public LivingEntity spawnBody(Location at, String id, String skin) {
        EntityType type;
        try {
            type = EntityType.valueOf(plugin.getConfig().getString("npc.entity", "MANNEQUIN").toUpperCase());
        } catch (IllegalArgumentException e) {
            type = EntityType.MANNEQUIN;
        }
        Class<? extends Entity> cls = type.getEntityClass();
        if (cls == null || !LivingEntity.class.isAssignableFrom(cls)) {
            cls = Mannequin.class;
        }
        Entity e = at.getWorld().spawn(at, cls, ent -> {
            ent.setPersistent(false);
            ent.setInvulnerable(true);
            ent.setSilent(true);
            ent.getPersistentDataContainer().set(tag, PersistentDataType.STRING, id);
            if (ent instanceof LivingEntity le) {
                le.setAI(false);
                le.setCollidable(false);
                le.setRemoveWhenFarAway(false);
            }
            if (ent instanceof Mannequin m) {
                m.setImmovable(true);
                m.setDescription(null);
                if (skin != null && !skin.isBlank()) {
                    m.setProfile(ResolvableProfile.resolvableProfile().name(skin).build());
                }
            }
            if (ent instanceof Villager v) {
                v.setProfession(Villager.Profession.LIBRARIAN);
            }
        });
        return (LivingEntity) e;
    }

    /** Actualiza los jugadores de cada modo en los hologramas. */
    public void refresh() {
        for (Spawned s : spawned) {
            Mode mode = plugin.mode(s.data().mode());
            if (mode == null) {
                continue;
            }
            Boolean online = plugin.link().online(mode.server());
            List<Component> lines = Boolean.FALSE.equals(online)
                    ? List.of(Msg.MM.deserialize(mode.name()), Msg.get("npc-offline"), Msg.get("npc-offline-hint"))
                    : List.of(
                    Msg.MM.deserialize(mode.name()),
                    Msg.get("players", "count", String.valueOf(plugin.link().count(mode.server()))),
                    Msg.get("click-to-play"));
            s.hologram().set(lines);
        }
    }

    /** Los NPCs giran la cabeza hacia el jugador más cercano. */
    public void lookAtPlayers() {
        if (!plugin.getConfig().getBoolean("npc.look-at-players", true)) {
            return;
        }
        for (Spawned s : spawned) {
            LivingEntity npc = s.entity();
            if (!npc.isValid()) {
                continue;
            }
            Player nearest = null;
            double best = 100;
            for (Player p : npc.getWorld().getPlayers()) {
                double d = p.getLocation().distanceSquared(npc.getLocation());
                if (d < best) {
                    best = d;
                    nearest = p;
                }
            }
            Location base = s.data().location();
            if (nearest == null) {
                npc.setRotation(base.getYaw(), 0);
                continue;
            }
            Location from = npc.getEyeLocation();
            Location to = nearest.getEyeLocation();
            double dx = to.getX() - from.getX();
            double dy = to.getY() - from.getY();
            double dz = to.getZ() - from.getZ();
            float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
            float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
            npc.setRotation(yaw, pitch);
        }
    }

    public LobbyData.Npc nearest(Location l, double max) {
        LobbyData.Npc best = null;
        double bestD = max * max;
        for (LobbyData.Npc n : plugin.data().npcs) {
            if (n.location().getWorld() == l.getWorld()) {
                double d = n.location().distanceSquared(l);
                if (d <= bestD) {
                    bestD = d;
                    best = n;
                }
            }
        }
        return best;
    }

    private void use(Player p, Entity clicked) {
        String id = clicked.getPersistentDataContainer().get(tag, PersistentDataType.STRING);
        if (id == null || "hologram".equals(id) || "pet".equals(id)) {
            return;
        }
        long now = System.currentTimeMillis();
        Long last = clicks.put(p.getUniqueId(), now);
        if (last != null && now - last < 700) {
            return;
        }
        if ("reward".equals(id)) {
            plugin.rewards().claim(p);
            return;
        }
        if ("boxes".equals(id)) {
            plugin.boxes().openMenu(p);
            return;
        }
        Mode mode = plugin.mode(id);
        if (mode != null) {
            plugin.join(p, mode);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEntityEvent e) {
        if (AuthGate.locked(e.getPlayer())) {
            return;
        }
        if (isNpc(e.getRightClicked())) {
            e.setCancelled(true);
            if (e.getHand() == org.bukkit.inventory.EquipmentSlot.HAND) {
                use(e.getPlayer(), e.getRightClicked());
            }
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onInteractAt(PlayerInteractAtEntityEvent e) {
        if (AuthGate.locked(e.getPlayer())) {
            return;
        }
        if (isNpc(e.getRightClicked())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onAttack(PrePlayerAttackEntityEvent e) {
        if (AuthGate.locked(e.getPlayer())) {
            return;
        }
        if (isNpc(e.getAttacked())) {
            e.setCancelled(true);
            use(e.getPlayer(), e.getAttacked());
        }
    }

    public void forget(UUID id) {
        clicks.remove(id);
    }

    public Component debugName(Mode m) {
        return Msg.MM.deserialize(m.name());
    }
}
