package com.minecaftnetwork.survival;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Botanic NPCs: aldeanos quietos con nombre que, al hacerles clic, ejecutan un comando como el jugador (abrir el
 * banco, las misiones, las mazmorras…). Son entidades normales, así que se ven igual en Java y Bedrock.
 *
 * <p>Se definen en config (npcs:) o con /ns npc crear &lt;id&gt; &lt;comando&gt; donde estás parado. Cada 5 minutos se
 * revisa que existan (si el chunk está cargado); los que sobran (borrados de la config) se quitan.
 */
final class Npcs implements Listener {

    private final NetworkSurvival plugin;
    private final NamespacedKey key;
    private BukkitTask task;

    Npcs(NetworkSurvival plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "npc");
    }

    void start() {
        stop();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::ensureAll, 100L, 6000L);
        life = Bukkit.getScheduler().runTaskTimer(plugin, this::life, 60L, 60L);
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        if (life != null) {
            life.cancel();
            life = null;
        }
    }

    private BukkitTask life;
    private long lifeTicks;
    private final java.util.Map<java.util.UUID, Location> patrols = new java.util.HashMap<>();
    private final java.util.Map<java.util.UUID, Integer> patrolRadius = new java.util.HashMap<>();

    /** Clave del vendedor: primero aldeanos-plaza.lista.<id> (se puede cambiar después), luego npcs.<id>. */
    private String listValue(ConfigurationSection n, String k) {
        String v = plugin.getConfig().getString("aldeanos-plaza.lista." + n.getName() + "." + k, "");
        return v.isEmpty() ? n.getString(k, "") : v;
    }

    private int patrol(ConfigurationSection n) {
        if (type(n) != org.bukkit.entity.EntityType.IRON_GOLEM) {
            return 0;
        }
        String v = listValue(n, "patrulla");
        try {
            return v.isEmpty() ? 0 : Math.max(0, Integer.parseInt(v.trim()));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Sonido propio del NPC (sonido: clave de sonido de Minecraft), o vacío. */
    private String soundOf(Entity e) {
        if (e.getScoreboardTags().contains(Shop.NPC_TAG)) {
            return plugin.getConfig().getString("menu-comerciante.sonido", "");
        }
        String id = idOf(e);
        ConfigurationSection sec = section();
        ConfigurationSection n = id == null || sec == null ? null : sec.getConfigurationSection(id);
        return n == null ? "" : listValue(n, "sonido");
    }

    private void play(Entity e, String sound, float volume) {
        if (!sound.isEmpty()) {
            e.getWorld().playSound(e.getLocation(), sound.toLowerCase(Locale.ROOT), volume,
                    0.9f + java.util.concurrent.ThreadLocalRandom.current().nextFloat() * 0.2f);
        }
    }

    /** Cada 3 s: los guardias vuelven si se alejan de su puesto; de vez en cuando cada vendedor hace su sonido. */
    private void life() {
        for (java.util.Iterator<java.util.Map.Entry<java.util.UUID, Location>> it = patrols.entrySet().iterator(); it.hasNext(); ) {
            java.util.Map.Entry<java.util.UUID, Location> en = it.next();
            Entity e = Bukkit.getEntity(en.getKey());
            if (!(e instanceof org.bukkit.entity.Mob m) || !e.isValid()) {
                it.remove();
                continue;
            }
            Location home = en.getValue();
            int r = patrolRadius.getOrDefault(en.getKey(), 8);
            if (!home.getWorld().equals(e.getWorld()) || home.distanceSquared(e.getLocation()) > (r + 12.0) * (r + 12.0)) {
                e.teleport(home);
            } else if (home.distanceSquared(e.getLocation()) > (double) r * r) {
                m.setTarget(null);
                m.getPathfinder().moveTo(home, 0.8);
            }
        }
        ConfigurationSection cfg = plugin.getConfig().getConfigurationSection("aldeanos-plaza.sonidos");
        long every = Math.max(3, cfg == null ? 12 : cfg.getLong("cada-segundos", 12));
        lifeTicks += 3;
        if (lifeTicks % every >= 3 && every > 3) {
            return;
        }
        double chance = cfg == null ? 0.35 : cfg.getDouble("probabilidad", 0.35);
        double radius = cfg == null ? 8 : cfg.getDouble("radio", 8);
        float volume = (float) (cfg == null ? 0.5 : cfg.getDouble("volumen", 0.5));
        for (Player p : Bukkit.getOnlinePlayers()) {
            for (Entity e : p.getNearbyEntities(radius, radius, radius)) {
                if ((idOf(e) != null || e.getScoreboardTags().contains(Shop.NPC_TAG))
                        && java.util.concurrent.ThreadLocalRandom.current().nextDouble() < chance / Math.max(1, Bukkit.getOnlinePlayers().size())) {
                    play(e, soundOf(e), volume);
                }
            }
        }
    }

    /** Clic a un NPC (vendedor, guardia o Comerciante): suena lo suyo en vez del aldeano. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onClickSound(PlayerInteractEntityEvent e) {
        Entity t = e.getRightClicked();
        if (e.getHand() == org.bukkit.inventory.EquipmentSlot.HAND && (idOf(t) != null || t.getScoreboardTags().contains(Shop.NPC_TAG))) {
            play(t, soundOf(t), 0.8f);
        }
    }

    /** Los guardias nunca atacan a jugadores (solo a monstruos). */
    @EventHandler(ignoreCancelled = true)
    public void onTarget(org.bukkit.event.entity.EntityTargetLivingEntityEvent e) {
        if (e.getTarget() instanceof Player && idOf(e.getEntity()) != null) {
            e.setCancelled(true);
        }
    }

    private ConfigurationSection section() {
        return plugin.getConfig().getConfigurationSection("npcs");
    }

    String idOf(Entity e) {
        return e.getPersistentDataContainer().get(key, PersistentDataType.STRING);
    }

    private Location location(ConfigurationSection n) {
        World w = Bukkit.getWorld(n.getString("mundo", ""));
        return w == null ? null : new Location(w, n.getDouble("x"), n.getDouble("y"), n.getDouble("z"), (float) n.getDouble("yaw"), 0);
    }

    /**
     * Aldeanos de la plaza (aldeanos-plaza.lista): la primera vez que hay pueblo, cada uno se agrega a npcs: en un
     * círculo alrededor de la fuente (entre la fuente y los bancos), mirando hacia fuera. Los ya colocados se anotan en
     * aldeanos-plaza.colocados, así que si el staff mueve o quita uno con /ns npc, no vuelve a aparecer.
     */
    void placePlaza() {
        Village.Placed v = plugin.placedVillage();
        ConfigurationSection list = plugin.getConfig().getConfigurationSection("aldeanos-plaza.lista");
        World w = v == null ? null : Bukkit.getWorld(v.world());
        if (w == null || list == null) {
            return;
        }
        List<String> done = new java.util.ArrayList<>(plugin.getConfig().getStringList("aldeanos-plaza.colocados"));
        double radius = plugin.getConfig().getDouble("aldeanos-plaza.radio", 7.0);
        List<String> ids = List.copyOf(list.getKeys(false));
        boolean changed = false;
        for (int i = 0; i < ids.size(); i++) {
            String id = ids.get(i);
            ConfigurationSection n = list.getConfigurationSection(id);
            if (n == null || done.contains(id)) {
                continue;
            }
            int bx, bz;
            float yaw;
            List<Integer> pos = n.getIntegerList("pos");
            if (pos.size() >= 2) {
                // posición relativa al centro del pueblo (la fuente), como en el mapa del pueblo
                bx = v.cx() + pos.get(0);
                bz = v.cz() + pos.get(1);
                yaw = switch (n.getString("mirando", "south").toLowerCase(Locale.ROOT)) {
                    case "north" -> 180f;
                    case "east" -> -90f;
                    case "west" -> 90f;
                    default -> 0f;
                };
            } else {
                double a = Math.toRadians(n.getDouble("angulo", 22.5 + i * 45.0));
                bx = (int) Math.floor(v.cx() + 0.5 + Math.cos(a) * radius);
                bz = (int) Math.floor(v.cz() + 0.5 + Math.sin(a) * radius);
                yaw = (float) Math.toDegrees(Math.atan2(-Math.cos(a), Math.sin(a)));   // mirando hacia fuera
            }
            int y = standY(w, bx, v.ground() + 1, bz);
            if (y == Integer.MIN_VALUE) {
                plugin.getLogger().warning("Aldeano " + id + ": no hay sitio libre en el pueblo (" + bx + ", " + bz + ").");
                continue;
            }
            String base = "npcs." + id;
            plugin.getConfig().set(base, null);
            for (String k : List.of("nombre", "comando", "dice", "profesion", "tipo", "texto", "opciones")) {
                if (n.isSet(k)) {
                    plugin.getConfig().set(base + "." + k, n.get(k));
                }
            }
            if (!n.isSet("nombre")) {
                plugin.getConfig().set(base + ".nombre", id);
            }
            plugin.getConfig().set(base + ".mundo", w.getName());
            plugin.getConfig().set(base + ".x", bx + 0.5);
            plugin.getConfig().set(base + ".y", (double) y);
            plugin.getConfig().set(base + ".z", bz + 0.5);
            plugin.getConfig().set(base + ".yaw", (double) yaw);
            done.add(id);
            changed = true;
        }
        if (changed) {
            plugin.getConfig().set("aldeanos-plaza.colocados", done);
            plugin.saveConfig();
            plugin.getLogger().info("Aldeanos de la plaza colocados: " + done + ".");
        }
    }

    /** Altura donde se puede parar un aldeano cerca de y (suelo sólido debajo y dos bloques libres), o MIN_VALUE. */
    private static int standY(World w, int x, int y, int z) {
        for (int dy : new int[]{0, 1, -1, 2, -2, 3}) {
            org.bukkit.block.Block feet = w.getBlockAt(x, y + dy, z);
            if (feet.getRelative(0, -1, 0).getType().isSolid() && feet.isPassable() && !feet.isLiquid()
                    && feet.getRelative(0, 1, 0).isPassable() && !feet.getRelative(0, 1, 0).isLiquid()) {
                return y + dy;
            }
        }
        return Integer.MIN_VALUE;
    }

    /**
     * Carteles flotantes del pueblo (carteles-pueblo): {pos: [x, y, z] relativa a la fuente y al suelo, lineas}.
     * Se crean si faltan, se les pone el texto de la config y se quitan los que ya no están.
     */
    private void ensureSigns() {
        Village.Placed v = plugin.placedVillage();
        World w = v == null ? null : Bukkit.getWorld(v.world());
        ConfigurationSection sec = plugin.getConfig().getConfigurationSection("carteles-pueblo");
        if (w == null) {
            return;
        }
        declutter(w, v);
        NamespacedKey signKey = new NamespacedKey(plugin, "cartel");
        Set<String> present = new HashSet<>();
        for (org.bukkit.entity.TextDisplay d : w.getEntitiesByClass(org.bukkit.entity.TextDisplay.class)) {
            String id = d.getPersistentDataContainer().get(signKey, PersistentDataType.STRING);
            if (id == null) {
                continue;
            }
            ConfigurationSection n = sec == null ? null : sec.getConfigurationSection(id);
            if (n == null || present.contains(id)) {
                d.remove();
                continue;
            }
            present.add(id);
            d.text(Village.lines(n.getStringList("lineas")));
            List<Double> at = n.getDoubleList("pos");
            if (at.size() >= 3) {   // se movió en la config: va a su nuevo sitio
                Location to = new Location(w, v.cx() + at.get(0), v.ground() + at.get(1), v.cz() + at.get(2));
                if (to.distanceSquared(d.getLocation()) > 0.01) {
                    d.teleport(to);
                }
            }
        }
        if (sec == null) {
            return;
        }
        for (String id : sec.getKeys(false)) {
            ConfigurationSection n = sec.getConfigurationSection(id);
            List<Double> pos = n == null ? List.of() : n.getDoubleList("pos");
            if (present.contains(id) || pos.size() < 3) {
                continue;
            }
            Location l = new Location(w, v.cx() + pos.get(0), v.ground() + pos.get(1), v.cz() + pos.get(2));
            if (!l.isChunkLoaded()) {
                continue;
            }
            org.bukkit.entity.TextDisplay d = Village.hologram(l, n.getStringList("lineas"));
            d.removeScoreboardTag(Village.TAG);   // no es del mapa: lo maneja la config, no la reconstrucción del pueblo
            d.getPersistentDataContainer().set(signKey, PersistentDataType.STRING, id);
        }
    }

    /** Crea los NPC que falten (solo si su chunk está cargado) y quita los que ya no están en la config. */
    private int modelTried;
    private int modelOk;
    private String lastSummary = "";

    void ensureAll() {
        placePlaza();
        ensureSigns();
        modelTried = 0;
        modelOk = 0;
        ConfigurationSection sec = section();
        Set<String> present = new HashSet<>();
        for (World w : Bukkit.getWorlds()) {
            for (org.bukkit.entity.Mob v : w.getEntitiesByClass(org.bukkit.entity.Mob.class)) {
                if (v instanceof Villager vi && v.getScoreboardTags().contains(Shop.NPC_TAG)) {
                    vi.setRecipes(List.of());   // el comerciante del Mercado abre la tienda, no tiene tratos
                    v.setSilent(true);
                    String sm = plugin.getConfig().getString("menu-comerciante.modelo", "");
                    if (!sm.isEmpty() && plugin.models() != null && plugin.models().attach(v, sm)) {
                        nameTag(v, plugin.getConfig().getString("menu-comerciante.nombre", "<green><bold>Comerciante</bold></green> <gray>· Mercado"));
                    }
                }
                String id = idOf(v);
                if (id == null) {
                    continue;
                }
                ConfigurationSection n = sec == null ? null : sec.getConfigurationSection(id);
                if (n == null || present.contains(id) || v.getType() != type(n)) {
                    v.remove();
                    continue;
                }
                present.add(id);
                if (v instanceof Villager vi) {
                    // Nunca leer getRecipes(): si el aldeano no tiene tratos, Minecraft los inventa en ese momento y
                    // el cartógrafo busca una mansión en el hilo principal (el servidor se congela segundos).
                    Villager.Profession want = profession(n);
                    if (want != null && vi.getProfession() != want) {
                        vi.setProfession(want);
                        vi.setVillagerLevel(5);
                    }
                    vi.setRecipes(List.of());
                }
                v.setSilent(true);   // sin ruido de aldeano: cada uno tiene su sonido (sonido:)
                Location l = location(n);
                int r = patrol(n);
                v.setAI(r > 0);
                if (r > 0 && l != null) {
                    patrols.put(v.getUniqueId(), l);   // guardia que patrulla: life() lo regresa si se aleja
                    patrolRadius.put(v.getUniqueId(), r);
                } else if (l != null && (!l.getWorld().equals(v.getWorld()) || l.distanceSquared(v.getLocation()) > 1.0)) {
                    v.teleport(l);   // se movió en la config (o lo empujaron): vuelve a su sitio
                }
                model(v, n);
            }
        }
        String summary = "Vendedores: " + present.size() + " NPC, " + modelTried + " con modelo en la config, " + modelOk
                + " con modelo puesto (proveedor " + (plugin.models() == null ? "ninguno" : plugin.models().providerId()) + ").";
        if (!summary.equals(lastSummary)) {   // solo cuando cambia, para no llenar el log cada 5 min
            lastSummary = summary;
            plugin.getLogger().info(summary);
        }
        if (sec == null) {
            return;
        }
        for (String id : sec.getKeys(false)) {
            ConfigurationSection n = sec.getConfigurationSection(id);
            if (n == null || present.contains(id)) {
                continue;
            }
            Location l = location(n);
            if (l != null && l.isChunkLoaded()) {
                spawn(id, n, l);
            }
        }
    }

    /**
     * Profesión del aldeano. El cartógrafo se cambia por flechero: sus tratos de mapas buscan estructuras lejanas y
     * congelan el servidor cada vez que Minecraft se los genera.
     */
    private static Villager.Profession profession(ConfigurationSection n) {
        String prof = n.getString("profesion", "librarian").toLowerCase(Locale.ROOT);
        if (prof.equals("cartographer")) {
            prof = "fletcher";
        }
        return Registry.VILLAGER_PROFESSION.get(NamespacedKey.minecraft(prof));
    }

    private static org.bukkit.entity.EntityType type(ConfigurationSection n) {
        return "iron_golem".equalsIgnoreCase(n.getString("tipo", "")) ? org.bukkit.entity.EntityType.IRON_GOLEM
                : org.bukkit.entity.EntityType.VILLAGER;
    }

    private void spawn(String id, ConfigurationSection n, Location l) {
        if (type(n) == org.bukkit.entity.EntityType.IRON_GOLEM) {
            // guardia: gólem en una salida del pueblo (patrulla: bloques que se aleja; 0 = quieto)
            int r = patrol(n);
            org.bukkit.entity.IronGolem golem = l.getWorld().spawn(l, org.bukkit.entity.IronGolem.class, g -> {
                g.getPersistentDataContainer().set(key, PersistentDataType.STRING, id);
                g.customName(Botanic.MM.deserialize(n.getString("nombre", id)));
                g.setCustomNameVisible(true);
                g.setInvulnerable(true);
                g.setSilent(true);
                g.setPersistent(true);
                g.setRemoveWhenFarAway(false);
                g.setCollidable(false);
                g.setPlayerCreated(true);
            });
            golem.setAI(r > 0);
            if (r > 0) {
                patrols.put(golem.getUniqueId(), l);
                patrolRadius.put(golem.getUniqueId(), r);
            }
            model(golem, n);
            return;
        }
        Villager spawned = l.getWorld().spawn(l, Villager.class, v -> {
            v.getPersistentDataContainer().set(key, PersistentDataType.STRING, id);
            v.customName(Botanic.MM.deserialize(n.getString("nombre", id)));
            v.setCustomNameVisible(true);
            v.setAI(false);
            v.setInvulnerable(true);
            v.setSilent(true);
            v.setPersistent(true);
            v.setRemoveWhenFarAway(false);
            v.setCollidable(false);
            Villager.Profession p = profession(n);
            if (p != null) {
                v.setProfession(p);
            }
            v.setVillagerLevel(5);
            // Sin tratos: si no, Minecraft los genera al guardar el chunk y el cartógrafo busca estructuras
            // cargando chunks justo mientras se descargan (error "Cannot update ticket level while unloading chunks").
            v.setRecipes(List.of());
        });
        model(spawned, n);
    }

    /**
     * Modelo 3D del vendedor (aldeanos-plaza.lista.<id>.modelo, en BetterModel). Si no hay plugin de modelos o falta
     * ese modelo, se queda el aldeano vanilla (Bedrock y quien no tenga el pack lo ven así). Se puede llamar muchas
     * veces: BetterModel reutiliza el modelo que ya tiene puesto.
     */
    static final String NAME_TAG = "mcn_npc_nombre";

    /**
     * Hologramas del pueblo (carteles, proyectos, tops, nombres): solo se ven de cerca, para que los lejanos no se
     * encimen con los que tienes enfrente. aldeanos-plaza.distancia-hologramas: 1.0 = 64 bloques (lo de Minecraft).
     */
    private void declutter(World w, Village.Placed v) {
        float range = (float) plugin.getConfig().getDouble("aldeanos-plaza.distancia-hologramas", 0.35);
        Location center = new Location(w, v.cx(), v.ground(), v.cz());
        for (org.bukkit.entity.TextDisplay d : w.getEntitiesByClass(org.bukkit.entity.TextDisplay.class)) {
            float want = d.getScoreboardTags().contains(NAME_TAG) ? Math.min(range, 0.3f) : range;
            if (d.getViewRange() > want + 0.001f && d.getLocation().distanceSquared(center) < 200.0 * 200.0) {
                d.setViewRange(want);
            }
        }
    }

    /**
     * Letrero con el nombre encima del vendedor: el modelo 3D oculta al aldeano y con él su nombre. Va montado en el
     * aldeano (lo sigue si se mueve) y no se guarda en el mundo: se vuelve a poner cada vez que se revisan los NPC.
     */
    private void nameTag(Entity v, String mini) {
        net.kyori.adventure.text.Component text = Botanic.MM.deserialize(mini + "\n<gray>▸ Clic derecho");
        for (Entity p : v.getPassengers()) {
            if (p instanceof org.bukkit.entity.TextDisplay d && p.getScoreboardTags().contains(NAME_TAG)) {
                d.text(text);
                return;
            }
        }
        org.bukkit.entity.TextDisplay d = v.getWorld().spawn(v.getLocation(), org.bukkit.entity.TextDisplay.class, t -> {
            t.text(text);
            t.setBillboard(org.bukkit.entity.Display.Billboard.CENTER);
            t.setShadowed(true);
            t.setPersistent(false);
            t.setViewRange(0.3f);
            t.addScoreboardTag(NAME_TAG);
            t.setTransformation(new org.bukkit.util.Transformation(new org.joml.Vector3f(0f, v instanceof org.bukkit.entity.IronGolem ? 0.9f : 0.3f, 0f),
                    new org.joml.AxisAngle4f(), new org.joml.Vector3f(0.85f, 0.85f, 0.85f), new org.joml.AxisAngle4f()));
        });
        v.addPassenger(d);
    }

    private void model(Entity v, ConfigurationSection n) {
        // n es npcs.<id> (copiado al colocarlo); el modelo vive en aldeanos-plaza.lista.<id>, que se puede cambiar después
        String m = n.getString("modelo", "");
        if (m.isEmpty()) {
            m = plugin.getConfig().getString("aldeanos-plaza.lista." + n.getName() + ".modelo", "");
        }
        if (!m.isEmpty() && plugin.models() != null) {
            modelTried++;
            if (plugin.models().attach(v, m)) {
                modelOk++;
                nameTag(v, n.getString("nombre", n.getName()));
            }
        }
    }

    @EventHandler
    public void onLoad(EntitiesLoadEvent e) {
        // al cargar un chunk con NPC, revisar en el siguiente tick (por si falta o sobra alguno)
        for (Entity en : e.getEntities()) {
            if (idOf(en) != null) {
                Bukkit.getScheduler().runTask(plugin, this::ensureAll);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(PlayerInteractEntityEvent e) {
        String id = idOf(e.getRightClicked());
        if (id == null) {
            return;
        }
        e.setCancelled(true);
        if (e.getHand() != org.bukkit.inventory.EquipmentSlot.HAND) {
            return;   // el clic llega una vez por cada mano
        }
        ConfigurationSection sec = section();
        ConfigurationSection n = sec == null ? null : sec.getConfigurationSection(id);
        if (n == null) {
            return;
        }
        if (plugin.tutorial() != null) {
            plugin.tutorial().event(e.getPlayer(), "npc:" + id);   // T2.8: pasos de "habla con…"
        }
        // el menú se lee de aldeanos-plaza.lista (así un cambio de textos u opciones no obliga a recolocarlos)
        ConfigurationSection menu = plugin.getConfig().getConfigurationSection("aldeanos-plaza.lista." + id);
        if (!NpcMenu.hasMenu(menu)) {
            menu = n;
        }
        if (NpcMenu.hasMenu(menu)) {
            plugin.npcMenu().open(e.getPlayer(), menu);
            return;
        }
        String cmd = n.getString("comando", "");
        if (!cmd.isEmpty()) {
            e.getPlayer().performCommand(cmd.startsWith("/") ? cmd.substring(1) : cmd);
        }
        String say = n.getString("dice", "");
        if (!say.isEmpty()) {
            e.getPlayer().sendMessage(Botanic.MM.deserialize(n.getString("nombre", id) + "<gray>: " + say));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (idOf(e.getEntity()) != null) {
            e.setCancelled(true);
        }
    }

    /** /ns npc crear <id> <comando...> */
    void create(Player p, String id, String command, String name) {
        String base = "npcs." + id;
        Location l = p.getLocation();
        plugin.getConfig().set(base + ".nombre", name);
        plugin.getConfig().set(base + ".comando", command);
        plugin.getConfig().set(base + ".mundo", l.getWorld().getName());
        plugin.getConfig().set(base + ".x", Math.floor(l.getX()) + 0.5);
        plugin.getConfig().set(base + ".y", l.getY());
        plugin.getConfig().set(base + ".z", Math.floor(l.getZ()) + 0.5);
        plugin.getConfig().set(base + ".yaw", Math.round(l.getYaw() / 45f) * 45f);
        plugin.saveConfig();
        ensureAll();
    }

    boolean remove(String id) {
        if (section() == null || !section().isConfigurationSection(id)) {
            return false;
        }
        plugin.getConfig().set("npcs." + id, null);
        plugin.saveConfig();
        ensureAll();
        return true;
    }

    List<String> ids() {
        ConfigurationSection sec = section();
        return sec == null ? List.of() : List.copyOf(sec.getKeys(false));
    }
}
