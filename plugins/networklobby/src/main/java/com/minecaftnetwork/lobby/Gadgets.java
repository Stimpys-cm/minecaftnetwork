package com.minecaftnetwork.lobby;

import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.FishHook;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowball;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Gadgets del lobby (casilla 3 de la hotbar): explosión de pétalos, pistola de pintura, gancho y fuegos artificiales.
 * La pintura solo cambia lo que ven los jugadores durante unos segundos: el mapa no se modifica.
 */
public final class Gadgets implements Listener {

    private static final Material[] PAINT = {
            Material.PINK_CONCRETE, Material.LIGHT_BLUE_CONCRETE, Material.LIME_CONCRETE, Material.YELLOW_CONCRETE,
            Material.ORANGE_CONCRETE, Material.MAGENTA_CONCRETE, Material.CYAN_CONCRETE, Material.PURPLE_CONCRETE};
    private static final Color[] COLORS = {
            Color.fromRGB(0xFF6B8B), Color.fromRGB(0x7EB8D4), Color.fromRGB(0x4A8B5C), Color.fromRGB(0xF4C430),
            Color.fromRGB(0x7B5EA7), Color.fromRGB(0xF5F0E6), Color.fromRGB(0xF4A030)};

    private final NetworkLobby plugin;
    private final NamespacedKey shot;
    private final Map<String, Long> cooldowns = new HashMap<>();

    public Gadgets(NetworkLobby plugin) {
        this.plugin = plugin;
        this.shot = new NamespacedKey(plugin, "gadget_shot");
    }

    /** El gancho es una caña de pescar normal: no se cancela el clic para poder lanzarla. */
    public boolean usesVanillaItem(Player p) {
        Cosmetics.Item g = plugin.cosmetics().active(p, Cosmetics.Category.GADGET);
        return g != null && g.id().equals("gancho");
    }

    private boolean ready(Player p, String gadget, long ms) {
        String key = p.getUniqueId() + ":" + gadget;
        long now = System.currentTimeMillis();
        Long until = cooldowns.get(key);
        if (until != null && until > now) {
            p.sendActionBar(Msg.get("gadget-cooldown", "seconds", String.format(java.util.Locale.ROOT, "%.1f", (until - now) / 1000.0)));
            return false;
        }
        cooldowns.put(key, now + ms);
        // cada uso cuenta para la misión y el logro de gadgets
        PlayerPrefs.Prefs pr = plugin.prefs().get(p.getUniqueId());
        pr.gadgetUses++;
        plugin.prefs().changed();
        plugin.missions().progress(p, "gadget", 1);
        if (pr.gadgetUses % 10 == 0) {
            plugin.achievements().check(p);
        }
        return true;
    }

    private long cooldown(String id, long def) {
        return Math.max(0, plugin.getConfig().getLong("gadgets.cooldown-ms." + id, def));
    }

    public void use(Player p) {
        Cosmetics.Item g = plugin.cosmetics().active(p, Cosmetics.Category.GADGET);
        if (g == null || plugin.parkour().isRunning(p) || plugin.pvp().inPvp(p)) {
            return;
        }
        switch (g.id()) {
            case "petalos" -> {
                if (!ready(p, g.id(), cooldown("petalos", 3000))) {
                    return;
                }
                Location at = p.getLocation().add(0, 1, 0);
                p.getWorld().spawnParticle(Particle.CHERRY_LEAVES, at, 60, 1.2, 1.0, 1.2, 0);
                p.getWorld().spawnParticle(Particle.END_ROD, at, 15, 0.5, 0.5, 0.5, 0.05);
                p.getWorld().playSound(at, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.8f, 1.4f);
                if (p.isOnGround()) {
                    p.setVelocity(p.getVelocity().setY(0.6));
                }
            }
            case "pintura" -> {
                if (!ready(p, g.id(), cooldown("pintura", 400))) {
                    return;
                }
                Snowball s = p.launchProjectile(Snowball.class);
                s.getPersistentDataContainer().set(shot, PersistentDataType.STRING, p.getUniqueId().toString());
                p.getWorld().playSound(p.getLocation(), Sound.ENTITY_SNOWBALL_THROW, 0.7f, 1.3f);
            }
            case "fuegos" -> {
                if (!ready(p, g.id(), cooldown("fuegos", 5000))) {
                    return;
                }
                launchFirework(p.getLocation().add(0, 1, 0));
            }
            default -> { }
        }
    }

    private void launchFirework(Location at) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        FireworkEffect.Type[] types = FireworkEffect.Type.values();
        at.getWorld().spawn(at, Firework.class, fw -> {
            FireworkMeta m = fw.getFireworkMeta();
            m.addEffect(FireworkEffect.builder()
                    .with(types[r.nextInt(types.length)])
                    .withColor(COLORS[r.nextInt(COLORS.length)], COLORS[r.nextInt(COLORS.length)])
                    .withFade(COLORS[r.nextInt(COLORS.length)])
                    .trail(true)
                    .flicker(r.nextBoolean())
                    .build());
            m.setPower(1);
            fw.setFireworkMeta(m);
            fw.getPersistentDataContainer().set(shot, PersistentDataType.STRING, "firework");
        });
    }

    // ------------------------------------------------------------------ gancho

    @EventHandler(priority = EventPriority.HIGH)
    public void onFish(PlayerFishEvent e) {
        Player p = e.getPlayer();
        if (!p.getWorld().equals(plugin.world())) {
            return;
        }
        switch (e.getState()) {
            case CAUGHT_ENTITY, CAUGHT_FISH, BITE -> e.setCancelled(true);
            case IN_GROUND, REEL_IN -> {
                if (usesVanillaItem(p) && stuck(e.getHook()) && ready(p, "gancho", cooldown("gancho", 1500))) {
                    pull(p, e.getHook().getLocation());
                }
            }
            default -> { }
        }
    }

    private boolean stuck(FishHook hook) {
        if (hook == null) {
            return false;
        }
        if (hook.isOnGround()) {
            return true;
        }
        Block b = hook.getLocation().getBlock();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (b.getRelative(dx, dy, dz).getType().isSolid()) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private void pull(Player p, Location to) {
        Vector v = to.toVector().subtract(p.getLocation().toVector());
        double dist = v.length();
        if (dist < 1.5) {
            return;
        }
        double max = plugin.getConfig().getDouble("gadgets.hook-power", 2.4);
        v.multiply(Math.min(max, 0.35 + dist * 0.12) / dist);
        v.setY(Math.max(v.getY(), 0) + 0.45);
        p.setVelocity(v);
        p.setFallDistance(0);
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_FISHING_BOBBER_RETRIEVE, 0.9f, 0.8f);
        p.getWorld().spawnParticle(Particle.CLOUD, p.getLocation(), 8, 0.2, 0.1, 0.2, 0.02);
    }

    // ------------------------------------------------------------------ pintura

    @EventHandler
    public void onHit(ProjectileHitEvent e) {
        if (!(e.getEntity() instanceof Snowball s) || !s.getPersistentDataContainer().has(shot, PersistentDataType.STRING)) {
            return;
        }
        Block center = e.getHitBlock() != null ? e.getHitBlock() : s.getLocation().getBlock().getRelative(0, -1, 0);
        paint(center);
    }

    private void paint(Block center) {
        Material color = PAINT[ThreadLocalRandom.current().nextInt(PAINT.length)];
        BlockData fake = color.createBlockData();
        List<Location> changed = new ArrayList<>();
        int r = 2;
        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -r; dy <= r; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (dx * dx + dy * dy + dz * dz > r * r + 1) {
                        continue;
                    }
                    Block b = center.getRelative(dx, dy, dz);
                    if (b.getType().isOccluding() && ThreadLocalRandom.current().nextInt(10) < 8) {
                        changed.add(b.getLocation());
                    }
                }
            }
        }
        if (changed.isEmpty()) {
            return;
        }
        List<UUID> viewers = new ArrayList<>();
        for (Player v : center.getWorld().getPlayers()) {
            if (v.getLocation().distanceSquared(center.getLocation()) < 80 * 80) {
                viewers.add(v.getUniqueId());
                for (Location l : changed) {
                    v.sendBlockChange(l, fake);
                }
            }
        }
        center.getWorld().playSound(center.getLocation(), Sound.ENTITY_SLIME_SQUISH, 0.7f, 1.4f);
        long ticks = Math.max(20, plugin.getConfig().getLong("gadgets.paint-seconds", 4) * 20);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            for (UUID id : viewers) {
                Player v = Bukkit.getPlayer(id);
                if (v != null && v.getWorld().equals(center.getWorld())) {
                    for (Location l : changed) {
                        v.sendBlockChange(l, l.getBlock().getBlockData());
                    }
                }
            }
        }, ticks);
    }

    public void forget(UUID id) {
        cooldowns.keySet().removeIf(k -> k.startsWith(id.toString()));
    }
}
