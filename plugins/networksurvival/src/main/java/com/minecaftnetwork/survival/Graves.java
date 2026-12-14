package com.minecaftnetwork.survival;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Skull;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

/**
 * Tumbas: al morir, lo que se soltaría queda guardado en una cabeza del jugador donde murió (con un letrero encima).
 * Solo el dueño la abre (clic derecho o romperla) durante {@code tumbas.minutos-privada}; después cualquiera. A los
 * {@code tumbas.minutos-expira} las cosas salen al suelo. Si lo mató otro jugador (o se desconectó en combate) la
 * tumba es pública desde el principio, para que el PvP siga teniendo botín.
 * Los datos van en el bloque (PDC de la cabeza): nada de I/O ni SQL. Mazmorras, grietas y jefes ya vacían las cosas
 * soltadas antes (prioridad normal), así que ahí no hay tumba.
 * Supuesto: mover cosas a la tumba no pasa por el ledger, igual que una muerte vanilla.
 */
final class Graves implements Listener, Module {

    private record Grave(String world, int x, int y, int z, long created, boolean pub) {
        String key() {
            return world + ":" + x + ":" + y + ":" + z;
        }
    }

    private static final String TAG = "mcn_tumba";

    private final NetworkSurvival plugin;
    private final NamespacedKey ownerKey;
    private final NamespacedKey nameKey;
    private final NamespacedKey itemsKey;
    private final NamespacedKey xpKey;
    private final NamespacedKey createdKey;
    private final NamespacedKey publicKey;
    private final NamespacedKey holoKey;
    private final Map<String, Grave> graves = new HashMap<>();
    private final java.util.Set<UUID> combatLogged = new java.util.HashSet<>();
    private BukkitTask task;

    Graves(NetworkSurvival plugin) {
        this.plugin = plugin;
        ownerKey = new NamespacedKey(plugin, "tumba_dueno");
        nameKey = new NamespacedKey(plugin, "tumba_nombre");
        itemsKey = new NamespacedKey(plugin, "tumba_cosas");
        xpKey = new NamespacedKey(plugin, "tumba_xp");
        createdKey = new NamespacedKey(plugin, "tumba_creada");
        publicKey = new NamespacedKey(plugin, "tumba_publica");
        holoKey = new NamespacedKey(plugin, "tumba");
    }

    @Override
    public String name() {
        return "tumbas";
    }

    @Override
    public void enable() {
        for (World w : Bukkit.getWorlds()) {
            for (org.bukkit.Chunk c : w.getLoadedChunks()) {
                scan(c);
            }
        }
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 400L, 400L);
    }

    @Override
    public void disable() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    @Override
    public void reload() { }

    private boolean active() {
        return plugin.getConfig().getBoolean("tumbas.activo", true);
    }

    private long privateMs() {
        return plugin.getConfig().getLong("tumbas.minutos-privada", 15) * 60_000L;
    }

    private long expireMs() {
        return plugin.getConfig().getLong("tumbas.minutos-expira", 60) * 60_000L;
    }

    /** CombatTag avisa antes de matar al que se desconectó en combate: su tumba es pública. */
    void markCombatLogged(UUID id) {
        combatLogged.add(id);
    }

    // ---------- crear ----------

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDeath(PlayerDeathEvent e) {
        Player p = e.getEntity();
        boolean logged = combatLogged.remove(p.getUniqueId());
        if (!active() || e.getKeepInventory()) {
            return;
        }
        List<ItemStack> items = new ArrayList<>();
        for (ItemStack it : e.getDrops()) {
            if (it != null && !it.getType().isAir() && it.getAmount() > 0) {
                items.add(it);
            }
        }
        if (items.isEmpty() || plugin.getConfig().getStringList("tumbas.mundos-sin-tumba").contains(p.getWorld().getName())) {
            return;
        }
        Block b = spot(p.getLocation());
        if (b == null) {
            return;   // sin sitio: se sueltan como siempre
        }
        byte[] data;
        try {
            data = pack(items);
        } catch (IOException | RuntimeException ex) {
            plugin.getLogger().warning("Tumba de " + p.getName() + ": no se pudieron guardar las cosas (" + ex + "); se sueltan.");
            return;
        }
        boolean pub = logged || (p.getKiller() != null && !p.getKiller().equals(p)
                && plugin.getConfig().getBoolean("tumbas.pvp-publica", true));
        b.setType(Material.PLAYER_HEAD, false);
        if (!(b.getState() instanceof Skull skull)) {
            return;
        }
        skull.setOwningPlayer(p);
        long now = System.currentTimeMillis();
        PersistentDataContainer pdc = skull.getPersistentDataContainer();
        pdc.set(ownerKey, PersistentDataType.STRING, p.getUniqueId().toString());
        pdc.set(nameKey, PersistentDataType.STRING, p.getName());
        pdc.set(itemsKey, PersistentDataType.BYTE_ARRAY, data);
        pdc.set(xpKey, PersistentDataType.INTEGER, Math.max(0, e.getDroppedExp()));
        pdc.set(createdKey, PersistentDataType.LONG, now);
        pdc.set(publicKey, PersistentDataType.BYTE, (byte) (pub ? 1 : 0));
        skull.update(true, false);
        e.getDrops().clear();
        e.setDroppedExp(0);
        Grave g = new Grave(b.getWorld().getName(), b.getX(), b.getY(), b.getZ(), now, pub);
        graves.put(g.key(), g);
        hologram(b, p.getName(), pub, now);
        plugin.send(p, pub ? "grave-created-public" : "grave-created", "x", String.valueOf(b.getX()), "y", String.valueOf(b.getY()),
                "z", String.valueOf(b.getZ()), "minutos", String.valueOf(privateMs() / 60_000L));
    }

    /** Bloque libre (aire, agua, lava o reemplazable) en la muerte o un poco más arriba; null si no hay. */
    private static Block spot(Location at) {
        World w = at.getWorld();
        int y = Math.max(w.getMinHeight() + 1, Math.min(w.getMaxHeight() - 2, at.getBlockY()));
        for (int dy = 0; dy < 12 && y + dy < w.getMaxHeight() - 1; dy++) {
            Block b = w.getBlockAt(at.getBlockX(), y + dy, at.getBlockZ());
            if (b.isEmpty() || b.isLiquid() || b.isReplaceable()) {
                return b;
            }
        }
        return null;
    }

    private void hologram(Block b, String owner, boolean pub, long created) {
        Location l = b.getLocation().add(0.5, 1.15, 0.5);
        TextDisplay d = b.getWorld().spawn(l, TextDisplay.class, t -> {
            t.setBillboard(Display.Billboard.CENTER);
            t.setShadowed(true);
            t.setPersistent(true);
            t.setViewRange(0.25f);
            t.addScoreboardTag(TAG);
        });
        d.getPersistentDataContainer().set(holoKey, PersistentDataType.STRING, key(b));
        d.text(label(owner, pub, created));
    }

    private net.kyori.adventure.text.Component label(String owner, boolean pub, long created) {
        long left = Math.max(0, created + (pub ? expireMs() : privateMs()) - System.currentTimeMillis());
        String line = pub ? plugin.getConfig().getString("tumbas.letrero-publica", "<gray>Cualquiera puede abrirla · <white><min> min")
                : plugin.getConfig().getString("tumbas.letrero-privada", "<gray>Solo su dueño · <white><min> min");
        String top = plugin.getConfig().getString("tumbas.letrero", "<color:#9CB89A>✝ Tumba de <white><jugador>");
        return Botanic.MM.deserialize(top.replace("<jugador>", owner) + "\n" + line.replace("<min>", String.valueOf((left + 59_999) / 60_000)));
    }

    // ---------- abrir ----------

    @EventHandler(priority = EventPriority.HIGH)
    public void onClick(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null || e.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Skull s = grave(e.getClickedBlock());
        if (s == null) {
            return;
        }
        e.setCancelled(true);
        open(e.getPlayer(), s);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBreak(BlockBreakEvent e) {
        Skull s = grave(e.getBlock());
        if (s == null) {
            return;
        }
        e.setCancelled(true);   // nunca se rompe a mano: abrirla la quita
        open(e.getPlayer(), s);
    }

    private void open(Player p, Skull s) {
        PersistentDataContainer pdc = s.getPersistentDataContainer();
        String owner = pdc.getOrDefault(ownerKey, PersistentDataType.STRING, "");
        String name = pdc.getOrDefault(nameKey, PersistentDataType.STRING, "?");
        long created = pdc.getOrDefault(createdKey, PersistentDataType.LONG, 0L);
        boolean pub = pdc.getOrDefault(publicKey, PersistentDataType.BYTE, (byte) 0) == 1
                || System.currentTimeMillis() - created >= privateMs();
        boolean mine = owner.equals(p.getUniqueId().toString());
        if (!mine && !pub && !p.hasPermission(StaffMode.PERM)) {
            long left = Math.max(1, (created + privateMs() - System.currentTimeMillis() + 59_999) / 60_000);
            plugin.send(p, "grave-locked", "jugador", name, "minutos", String.valueOf(left));
            return;
        }
        List<ItemStack> items;
        try {
            items = unpack(pdc.get(itemsKey, PersistentDataType.BYTE_ARRAY));
        } catch (IOException | RuntimeException ex) {
            plugin.getLogger().warning("Tumba de " + name + " dañada (" + ex + "); se quita sin cosas.");
            items = List.of();
        }
        int xp = pdc.getOrDefault(xpKey, PersistentDataType.INTEGER, 0);
        Block b = s.getBlock();
        remove(b);
        for (ItemStack left : p.getInventory().addItem(items.toArray(ItemStack[]::new)).values()) {
            p.getWorld().dropItemNaturally(p.getLocation(), left);
        }
        if (xp > 0) {
            p.giveExp(xp, true);
        }
        p.playSound(p.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.8f, 0.8f);
        plugin.send(p, mine ? "grave-opened" : "grave-looted", "jugador", name);
        plugin.getLogger().info(p.getName() + " abrió la tumba de " + name + " en " + key(b) + " (" + items.size() + " pilas).");
    }

    // ---------- protección ----------

    @EventHandler(ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(b -> grave(b) != null);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(b -> grave(b) != null);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPiston(BlockPistonExtendEvent e) {
        if (e.getBlocks().stream().anyMatch(b -> grave(b) != null)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPiston(BlockPistonRetractEvent e) {
        if (e.getBlocks().stream().anyMatch(b -> grave(b) != null)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onFlow(BlockFromToEvent e) {
        if (grave(e.getToBlock()) != null) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onChange(EntityChangeBlockEvent e) {
        if (grave(e.getBlock()) != null) {
            e.setCancelled(true);
        }
    }

    // ---------- vencimiento ----------

    @EventHandler
    public void onChunk(ChunkLoadEvent e) {
        scan(e.getChunk());
    }

    private void scan(org.bukkit.Chunk c) {
        for (BlockState st : c.getTileEntities(b -> b.getType() == Material.PLAYER_HEAD || b.getType() == Material.PLAYER_WALL_HEAD, false)) {
            if (st instanceof Skull s && s.getPersistentDataContainer().has(ownerKey)) {
                PersistentDataContainer pdc = s.getPersistentDataContainer();
                Grave g = new Grave(s.getWorld().getName(), s.getX(), s.getY(), s.getZ(),
                        pdc.getOrDefault(createdKey, PersistentDataType.LONG, 0L),
                        pdc.getOrDefault(publicKey, PersistentDataType.BYTE, (byte) 0) == 1);
                graves.put(g.key(), g);
            }
        }
    }

    private void tick() {
        long now = System.currentTimeMillis();
        for (Iterator<Grave> it = graves.values().iterator(); it.hasNext(); ) {
            Grave g = it.next();
            World w = Bukkit.getWorld(g.world());
            if (w == null) {
                it.remove();
                continue;
            }
            if (!w.isChunkLoaded(g.x() >> 4, g.z() >> 4)) {
                continue;   // se revisa al cargar el chunk
            }
            Block b = w.getBlockAt(g.x(), g.y(), g.z());
            Skull s = grave(b);
            if (s == null) {
                it.remove();
                removeHologram(b);
                continue;
            }
            if (now - g.created() >= expireMs()) {
                it.remove();
                spill(s);
                continue;
            }
            for (Entity en : holograms(b)) {
                if (en instanceof TextDisplay d) {
                    d.text(label(s.getPersistentDataContainer().getOrDefault(nameKey, PersistentDataType.STRING, "?"),
                            g.pub() || now - g.created() >= privateMs(), g.created()));
                }
            }
        }
    }

    /** Venció: las cosas salen al suelo y la tumba desaparece. */
    private void spill(Skull s) {
        Block b = s.getBlock();
        List<ItemStack> items;
        try {
            items = unpack(s.getPersistentDataContainer().get(itemsKey, PersistentDataType.BYTE_ARRAY));
        } catch (IOException | RuntimeException ex) {
            items = List.of();
        }
        int xp = s.getPersistentDataContainer().getOrDefault(xpKey, PersistentDataType.INTEGER, 0);
        remove(b);
        Location l = b.getLocation().add(0.5, 0.5, 0.5);
        for (ItemStack it : items) {
            b.getWorld().dropItemNaturally(l, it);
        }
        if (xp > 0) {
            b.getWorld().spawn(l, org.bukkit.entity.ExperienceOrb.class, o -> o.setExperience(xp));
        }
    }

    // ---------- utilidades ----------

    private Skull grave(Block b) {
        if (b == null || (b.getType() != Material.PLAYER_HEAD && b.getType() != Material.PLAYER_WALL_HEAD)) {
            return null;
        }
        return b.getState(false) instanceof Skull s && s.getPersistentDataContainer().has(ownerKey) ? s : null;
    }

    private void remove(Block b) {
        graves.remove(b.getWorld().getName() + ":" + b.getX() + ":" + b.getY() + ":" + b.getZ());
        b.setType(Material.AIR, false);
        removeHologram(b);
    }

    private List<Entity> holograms(Block b) {
        String k = key(b);
        List<Entity> out = new ArrayList<>();
        for (Entity en : b.getWorld().getNearbyEntities(b.getLocation().add(0.5, 1.15, 0.5), 1.0, 1.0, 1.0)) {
            if (en instanceof TextDisplay && k.equals(en.getPersistentDataContainer().get(holoKey, PersistentDataType.STRING))) {
                out.add(en);
            }
        }
        return out;
    }

    private void removeHologram(Block b) {
        holograms(b).forEach(Entity::remove);
    }

    private static String key(Block b) {
        return b.getWorld().getName() + ":" + b.getX() + ":" + b.getY() + ":" + b.getZ();
    }

    static byte[] pack(List<ItemStack> items) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bos)) {
            out.writeInt(items.size());
            for (ItemStack it : items) {
                byte[] b = it.serializeAsBytes();
                out.writeInt(b.length);
                out.write(b);
            }
        }
        return bos.toByteArray();
    }

    static List<ItemStack> unpack(byte[] data) throws IOException {
        if (data == null) {
            return List.of();
        }
        List<ItemStack> out = new ArrayList<>();
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            int n = in.readInt();
            for (int i = 0; i < n; i++) {
                byte[] b = new byte[in.readInt()];
                in.readFully(b);
                out.add(ItemStack.deserializeBytes(b));
            }
        }
        return out;
    }
}
