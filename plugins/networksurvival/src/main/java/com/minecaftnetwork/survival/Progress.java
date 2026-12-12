package com.minecaftnetwork.survival;

import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Botanic Skills: habilidades, profesiones, logros y temporadas. Los datos van en PlayerStore (MariaDB + YAML).
 *
 * <ul>
 *   <li><b>Habilidades</b> (minería, tala, agricultura, pesca, combate, excavación): se sube haciendo la actividad, con
 *   bloques naturales (no los puestos por jugadores) y monstruos que no salen de jaulas. Cada nivel da más probabilidad
 *   de doble botín (no con toque de seda) o más daño contra monstruos.</li>
 *   <li><b>Profesión</b>: una a la vez; +50 % de experiencia en su habilidad y, minero y cazador, +10 % de dinero de
 *   venta de minerales y de monstruos. Cambiarla espera 7 días.</li>
 *   <li><b>Logros</b>: metas en config (logros:) que pagan dinero una vez.</li>
 *   <li><b>Temporadas</b>: puntos por misiones, diario, niveles y logros; al terminar se premia a los primeros.</li>
 * </ul>
 */
final class Progress implements Listener, CommandExecutor, TabCompleter {

    static final Map<String, String> SKILLS = new LinkedHashMap<>();
    static final Map<String, String> PROFESSIONS = new LinkedHashMap<>();   // profesión → habilidad

    static {
        SKILLS.put("mineria", "Minería");
        SKILLS.put("tala", "Tala");
        SKILLS.put("agricultura", "Agricultura");
        SKILLS.put("pesca", "Pesca");
        SKILLS.put("combate", "Combate");
        SKILLS.put("excavacion", "Excavación");
        PROFESSIONS.put("minero", "mineria");
        PROFESSIONS.put("lenador", "tala");
        PROFESSIONS.put("granjero", "agricultura");
        PROFESSIONS.put("pescador", "pesca");
        PROFESSIONS.put("cazador", "combate");
        PROFESSIONS.put("explorador", "excavacion");
        PROFESSIONS.put("artesano", null);   // T2.6: sin habilidad; descuento en mejoras y accesorios
    }

    static final int MAX_LEVEL = 50;

    private final NetworkSurvival plugin;
    private final Set<String> doubleDrops = new HashSet<>();
    private final File seasonFile;
    private final SkillSync sync;
    private BukkitTask task;

    Progress(NetworkSurvival plugin) {
        this.plugin = plugin;
        this.seasonFile = new File(plugin.getDataFolder(), "temporadas.yml");
        this.sync = new SkillSync(plugin);
    }

    void start() {
        stop();
        loadCurve();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 600L, 600L);
        sync.start();
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        sync.stop();
    }

    private PlayerStore.Data data(Player p) {
        return plugin.fun().data(p);
    }

    /** Vocación del jugador ("" si no tiene). */
    String vocation(Player p) {
        return data(p).profession;
    }

    // ------------------------------------------------------------------ niveles

    /** Curva de XP (T2.2): habilidades.curva-base × nivel^habilidades.curva-exponente. */
    private static volatile SkillCurve curve = SkillCurve.DEFAULT;

    void loadCurve() {
        curve = new SkillCurve(plugin.getConfig().getDouble("habilidades.curva-base", 100),
                plugin.getConfig().getDouble("habilidades.curva-exponente", 1.6), MAX_LEVEL);
    }

    /** Experiencia para pasar del nivel l-1 al l. */
    static int need(int level) {
        return curve.need(level);
    }

    static int level(int xp) {
        return curve.level(xp);
    }

    /** Experiencia que lleva dentro del nivel actual. */
    static int into(int xp) {
        return (int) curve.into(xp);
    }

    int level(Player p, String skill) {
        return level(data(p).skills.getOrDefault(skill, 0));
    }

    void addXp(Player p, String skill, int base) {
        if (base <= 0 || !SKILLS.containsKey(skill) || !plugin.getConfig().getBoolean("habilidades.activado", true)) {
            return;
        }
        PlayerStore.Data d = data(p);
        int amount = base;
        if (skill.equals(PROFESSIONS.get(d.profession))) {
            amount = (int) Math.ceil(amount * 1.5);
        }
        if (plugin.boosters() != null) {
            amount = (int) Math.ceil(amount * plugin.boosters().multiplier("XP_HABILIDADES"));   // T6.2: booster global
        }
        if (plugin.tutorial() != null) {
            plugin.tutorial().event(p, "accion:habilidad");
        }
        if (plugin.guilds() != null) {
            plugin.guilds().count(p, skill);   // T5.2: Encargo de Gremio
        }
        int before = d.skills.getOrDefault(skill, 0);
        int after = before + amount;
        d.skills.put(skill, after);
        plugin.fun().store().changed();
        sync.changed(p.getUniqueId(), skill);
        int lb = level(before);
        int la = level(after);
        if (la > lb) {
            p.showTitle(Title.title(Botanic.MM.deserialize("<green>" + SKILLS.get(skill) + " " + la),
                    Botanic.MM.deserialize("<gray>¡Subiste de nivel!"), Title.Times.times(Duration.ofMillis(200), Duration.ofSeconds(2), Duration.ofMillis(500))));
            p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.8f, 1.2f);
            plugin.send(p, "skill-level-up", "skill", SKILLS.get(skill), "level", String.valueOf(la), "perk", perkText(skill, la));
            seasonPoints(p, 3 * (la - lb));
            checkAchievements(p);
            if (plugin.talents() != null) {
                for (int l = lb + 1; l <= la; l++) {
                    plugin.talents().levelUp(p, skill, l);   // T2.3: se abrió una elección
                }
            }
        } else if (ThreadLocalRandom.current().nextInt(4) == 0) {
            p.sendActionBar(Botanic.MM.deserialize("<green>+" + amount + " <gray>" + SKILLS.get(skill) + " · <white>"
                    + into(after) + "/" + need(Math.min(MAX_LEVEL, la + 1))));
        }
    }

    /** Probabilidad (0-1) de doble botín o bonus de daño según el nivel. */
    static double perk(int level) {
        return Math.min(0.25, level * 0.005);
    }

    static String perkText(String skill, int level) {
        double pct = Math.round(perk(level) * 1000) / 10.0;
        return skill.equals("combate") ? "+" + Math.round(Math.min(0.2, level * 0.004) * 1000) / 10.0 + "% de daño a monstruos"
                : pct + "% de doble botín";
    }

    // ------------------------------------------------------------------ llamadas desde Fun (bloques naturales)

    /** Bloque natural roto (Fun ya descartó los puestos por jugadores). */
    void naturalBreak(Player p, Block b) {
        Material m = b.getType();
        String id = m.getKey().getKey();
        String skill;
        int xp;
        if (id.endsWith("_ore") || m == Material.ANCIENT_DEBRIS) {
            skill = "mineria";
            xp = m == Material.ANCIENT_DEBRIS ? 40 : id.contains("diamond") || id.contains("emerald") ? 25 : 10;
        } else if (id.endsWith("_log") || id.endsWith("_stem")) {
            skill = "tala";
            xp = 4;
        } else if (m == Material.DIRT || m == Material.GRASS_BLOCK || m == Material.SAND || m == Material.RED_SAND
                || m == Material.GRAVEL || m == Material.CLAY || m == Material.MUD || m == Material.PODZOL || m == Material.SOUL_SAND) {
            skill = "excavacion";
            xp = 1;
        } else {
            return;
        }
        addXp(p, skill, xp);
        rollDouble(p, b, skill);
        plugin.items().roll(p, skill, b.getLocation());
    }

    /** Cosecha madura (Fun la detecta). */
    void harvest(Player p, Block b, boolean farm) {
        addXp(p, "agricultura", 3);
        if (!farm) {
            rollDouble(p, b, "agricultura");
            plugin.items().roll(p, "agricultura", b.getLocation());
        }
    }

    void kill(Player p, LivingEntity e) {
        if (e instanceof Enemy) {
            addXp(p, "combate", 8);
            plugin.items().roll(p, "combate", e.getLocation());
        }
    }

    void fish(Player p, Item caught) {
        addXp(p, "pesca", 15);
        plugin.events().fish(p);   // T5.3: torneo de pesca
        plugin.items().roll(p, "pesca", p.getLocation());
        if (ThreadLocalRandom.current().nextDouble() < perk(level(p, "pesca"))) {
            ItemStack extra = caught.getItemStack().clone();
            p.getInventory().addItem(extra).values().forEach(left -> p.getWorld().dropItemNaturally(p.getLocation(), left));
        }
    }

    private void rollDouble(Player p, Block b, String skill) {
        ItemStack tool = p.getInventory().getItemInMainHand();
        if (tool.containsEnchantment(Enchantment.SILK_TOUCH)) {
            return;
        }
        if (ThreadLocalRandom.current().nextDouble() < perk(level(p, skill))) {
            doubleDrops.add(key(b));
        } else if (skill.equals("mineria") && plugin.talents() != null && plugin.talents().has(p, "veta")
                && !tool.containsEnchantment(Enchantment.FORTUNE) && b.getType().getKey().getKey().endsWith("_ore")
                && ThreadLocalRandom.current().nextDouble() < 0.08) {
            doubleDrops.add(key(b));   // T2.3 Veta: 8 % de mineral extra, nunca con Fortuna
        }
    }

    private static String key(Block b) {
        return b.getWorld().getName() + ";" + b.getX() + ";" + b.getY() + ";" + b.getZ();
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDrop(BlockDropItemEvent e) {
        if (!doubleDrops.remove(key(e.getBlock()))) {
            return;
        }
        List<Item> extra = new ArrayList<>();
        for (Item it : e.getItems()) {
            extra.add(e.getBlock().getWorld().dropItem(it.getLocation(), it.getItemStack().clone()));
        }
        if (!extra.isEmpty()) {
            e.getPlayer().sendActionBar(Botanic.MM.deserialize("<gold>¡Doble botín!"));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (e.getDamager() instanceof Player p && e.getEntity() instanceof LivingEntity le && !(le instanceof Player)) {
            int l = level(p, "combate");
            if (l > 0) {
                e.setDamage(e.getDamage() * (1 + Math.min(0.2, l * 0.004)));
            }
        }
    }

    // ------------------------------------------------------------------ profesión

    /** Bonus de dinero de la profesión (1.10 si la profesión coincide; "" = de ninguna). */
    double moneyBonus(Player p, String profession) {
        return !profession.isEmpty() && isVocation(p, profession)
                ? 1 + plugin.getConfig().getDouble("profesiones.bonus-dinero", 10) / 100.0 : 1;
    }

    /** ¿Tiene esta vocación ahora? */
    boolean isVocation(Player p, String profession) {
        String mine = data(p).profession;
        return !mine.isEmpty() && mine.equals(profession);
    }

    private static final Map<String, String> VOCATION_NAMES = Map.of("minero", "Minero", "lenador", "Leñador",
            "granjero", "Granjero", "pescador", "Pescador", "cazador", "Cazador", "explorador", "Explorador", "artesano", "Artesano");
    private static final Map<String, Material> VOCATION_ICONS = Map.of("minero", Material.IRON_PICKAXE, "lenador", Material.IRON_AXE,
            "granjero", Material.WHEAT, "pescador", Material.FISHING_ROD, "cazador", Material.IRON_SWORD,
            "explorador", Material.COMPASS, "artesano", Material.ANVIL);

    static String vocationName(String id) {
        return VOCATION_NAMES.getOrDefault(id, id);
    }

    /** Ventaja de cada vocación en una línea (menú y mensajes). */
    private String perk(String id) {
        int money = (int) plugin.getConfig().getDouble("profesiones.bonus-dinero", 10);
        String skill = PROFESSIONS.get(id);
        return switch (id) {
            case "minero" -> "+50 % XP de Minería · +" + money + " % al vender minerales";
            case "lenador" -> "+50 % XP de Tala · +" + money + " % al vender madera";
            case "granjero" -> "+50 % XP de Agricultura · +" + money + " % al vender cosechas";
            case "pescador" -> "+50 % XP de Pesca · +" + money + " % al vender pescado";
            case "cazador" -> "+50 % XP de Combate · +" + money + " % por monstruos";
            case "explorador" -> "+50 % XP de Excavación · dinero en cofres de estructuras · +"
                    + (int) Math.round(plugin.getConfig().getDouble("profesiones.explorador.bonus-dano-jefes", 0.10) * 100) + " % de daño a jefes";
            case "artesano" -> "-" + plugin.getConfig().getInt("profesiones.descuento-artesano", 10) + " % de dinero en /mejorar y en accesorios";
            default -> skill == null ? "" : "+50 % XP de " + SKILLS.get(skill);
        };
    }

    private long changeWaitMs(Player p) {
        PlayerStore.Data d = data(p);
        if (p.hasPermission(Commands.ADMIN)) {
            return 0;
        }
        return VocationRules.msLeft(d.professionChanged, System.currentTimeMillis(),
                plugin.getConfig().getInt("profesiones.dias-para-cambiar", 7), !d.profession.isEmpty());
    }

    private void profession(Player p, String[] args) {
        PlayerStore.Data d = data(p);
        if (args.length < 2 || !args[0].equalsIgnoreCase("elegir")) {
            if (args.length == 0) {
                openVocations(p);
                return;
            }
            plugin.send(p, "profession-info", "profession", d.profession.isEmpty() ? "ninguna" : vocationName(d.profession),
                    "list", String.join(", ", PROFESSIONS.keySet()));
            return;
        }
        String choice = args[1].toLowerCase(Locale.ROOT).replace("ñ", "n");
        if (!PROFESSIONS.containsKey(choice)) {
            plugin.send(p, "profession-unknown", "list", String.join(", ", PROFESSIONS.keySet()));
            return;
        }
        choose(p, choice);
    }

    private void choose(Player p, String choice) {
        PlayerStore.Data d = data(p);
        if (choice.equals(d.profession)) {
            plugin.send(p, "profession-same");
            return;
        }
        long wait = changeWaitMs(p);
        if (wait > 0) {
            plugin.send(p, "profession-wait", "days", String.valueOf(VocationRules.daysShown(wait)));
            return;
        }
        d.profession = choice;
        d.professionChanged = System.currentTimeMillis();
        plugin.fun().store().saveSoon();
        plugin.send(p, "profession-chosen-v2", "profession", vocationName(choice), "perk", perk(choice),
                "days", String.valueOf(plugin.getConfig().getInt("profesiones.dias-para-cambiar", 7)));
    }

    /** /profesion sin nada: menú de vocaciones (cofre en Java, formulario en Bedrock). */
    void openVocations(Player p) {
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<dark_green>Vocaciones";
            }

            @Override
            List<String> text(Player viewer) {
                PlayerStore.Data d = data(viewer);
                long wait = changeWaitMs(viewer);
                List<String> out = new ArrayList<>();
                out.add("Tu vocación: " + (d.profession.isEmpty() ? "ninguna" : vocationName(d.profession)));
                out.add(wait > 0 ? "Podrás cambiarla en " + VocationRules.daysShown(wait) + " día(s)."
                        : "Puedes elegir una. Después hay que esperar "
                            + plugin.getConfig().getInt("profesiones.dias-para-cambiar", 7) + " días para cambiarla.");
                return out;
            }

            @Override
            List<Button> buttons(Player viewer) {
                List<Button> out = new ArrayList<>();
                String mine = data(viewer).profession;
                for (String id : PROFESSIONS.keySet()) {
                    boolean current = id.equals(mine);
                    out.add(new Button((current ? "<green>✔ " : "<white>") + vocationName(id), VOCATION_ICONS.getOrDefault(id, Material.BOOK),
                            List.of(perk(id), current ? "Es tu vocación actual" : "Toca para elegirla"),
                            v -> {
                                if (!id.equals(data(v).profession)) {
                                    confirmVocation(v, id);
                                }
                            }));
                }
                return out;
            }
        });
    }

    private void confirmVocation(Player p, String id) {
        if (changeWaitMs(p) > 0) {
            plugin.send(p, "profession-wait", "days", String.valueOf(VocationRules.daysShown(changeWaitMs(p))));
            return;
        }
        int days = plugin.getConfig().getInt("profesiones.dias-para-cambiar", 7);
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<dark_green>¿Ser " + vocationName(id) + "?";
            }

            @Override
            List<String> text(Player viewer) {
                return List.of(perk(id), "No podrás cambiarla durante " + days + " días.");
            }

            @Override
            List<Button> buttons(Player viewer) {
                return List.of(new Button("<green>Sí, ser " + vocationName(id), Material.LIME_DYE, List.of(), v -> choose(v, id)),
                        new Button("<red>Volver", Material.BARRIER, List.of(), Progress.this::openVocations));
            }
        });
    }

    // ------------------------------------------------------------------ logros

    private void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            checkAchievements(p);
        }
        seasonEnd();
    }

    private int value(Player p, String type) {
        PlayerStore.Data d = data(p);
        if (type.startsWith("nivel:")) {
            return level(d.skills.getOrDefault(type.substring(6), 0));
        }
        return switch (type) {
            case "minerales" -> d.ores;
            case "monstruos" -> d.kills;
            case "misiones" -> d.missionsDone;
            case "racha" -> d.bestStreak;
            case "cajas" -> d.cratesOpened;
            case "niveles" -> {
                int t = 0;
                for (int xp : d.skills.values()) {
                    t += level(xp);
                }
                yield t;
            }
            case "ciudad" -> (plugin.cities() != null && plugin.cities().cityOf(p.getUniqueId()) != null)
                    || (plugin.cityLands() != null && plugin.cityLands().isMember(p.getUniqueId())) ? 1 : 0;
            case "clan" -> plugin.clans() != null && plugin.clans().clanOf(p.getUniqueId()) != null ? 1 : 0;
            case "bestiario" -> plugin.bestiary() == null ? 0 : plugin.bestiary().rankSum(p);   // T2.7: rangos sumados
            case "paginas" -> plugin.journal() == null ? 0 : plugin.journal().foundCount(p);
            case "titulos" -> plugin.titles() == null ? 0 : plugin.titles().of(p).size();
            default -> 0;
        };
    }

    void checkAchievements(Player p) {
        ConfigurationSection sec = plugin.getConfig().getConfigurationSection("logros");
        if (sec == null) {
            return;
        }
        PlayerStore.Data d = data(p);
        for (String id : sec.getKeys(false)) {
            if (d.achievements.contains(id)) {
                continue;
            }
            ConfigurationSection a = sec.getConfigurationSection(id);
            if (a == null || value(p, a.getString("tipo", "")) < a.getInt("cantidad", 1)) {
                continue;
            }
            d.achievements.add(id);
            plugin.fun().store().saveSoon();
            double money = a.getDouble("dinero", 0);
            if (money > 0) {
                money = plugin.shop().pay(p, money, "logro", id);
            }
            p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.7f, 1f);
            plugin.send(p, "achievement-unlocked", "name", a.getString("nombre", id), "money", plugin.shop().money(money));
            seasonPoints(p, 15);
        }
    }

    private static final Map<String, String> CATEGORY_NAMES = new LinkedHashMap<>();
    private static final Map<String, Material> CATEGORY_ICONS = Map.of("oficios", Material.IRON_PICKAXE, "caza", Material.IRON_SWORD,
            "constancia", Material.CLOCK, "comunidad", Material.BELL, "exploracion", Material.COMPASS);

    static {
        CATEGORY_NAMES.put("oficios", "Oficios");
        CATEGORY_NAMES.put("caza", "Caza");
        CATEGORY_NAMES.put("constancia", "Constancia");
        CATEGORY_NAMES.put("comunidad", "Comunidad");
        CATEGORY_NAMES.put("exploracion", "Exploración");
    }

    private static String category(ConfigurationSection a) {
        String c = a.getString("categoria");
        return c != null && CATEGORY_NAMES.containsKey(c) ? c : BestiaryRules.category(a.getString("tipo", ""));
    }

    /** Puntos de logros (cada logro vale su "puntos", 10 si no lo dice). */
    int achievementPoints(Player p) {
        ConfigurationSection sec = plugin.getConfig().getConfigurationSection("logros");
        int pts = 0;
        if (sec != null) {
            for (String id : data(p).achievements) {
                ConfigurationSection a = sec.getConfigurationSection(id);
                if (a != null) {
                    pts += a.getInt("puntos", 10);
                }
            }
        }
        return pts;
    }

    /** /logros: categorías (cofre en Java, formulario en Bedrock) y en cada una sus logros. */
    private void achievements(Player p) {
        ConfigurationSection sec = plugin.getConfig().getConfigurationSection("logros");
        if (sec == null) {
            return;
        }
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<dark_green>Logros";
            }

            @Override
            List<String> text(Player viewer) {
                PlayerStore.Data d = data(viewer);
                int got = 0;
                for (String id : sec.getKeys(false)) {
                    if (d.achievements.contains(id)) {
                        got++;
                    }
                }
                List<String> out = new ArrayList<>();
                out.add("Completados: " + got + "/" + sec.getKeys(false).size() + " · Puntos: " + achievementPoints(viewer));
                if (plugin.titles() != null && !plugin.titles().of(viewer).isEmpty()) {
                    List<String> names = new ArrayList<>();
                    plugin.titles().of(viewer).forEach(t -> names.add(plugin.titles().name(t)));
                    out.add("Títulos: " + String.join(", ", names));
                }
                return out;
            }

            @Override
            List<Button> buttons(Player viewer) {
                List<Button> out = new ArrayList<>();
                PlayerStore.Data d = data(viewer);
                for (Map.Entry<String, String> c : CATEGORY_NAMES.entrySet()) {
                    List<String> ids = new ArrayList<>();
                    int got = 0;
                    for (String id : sec.getKeys(false)) {
                        ConfigurationSection a = sec.getConfigurationSection(id);
                        if (a != null && category(a).equals(c.getKey())) {
                            ids.add(id);
                            if (d.achievements.contains(id)) {
                                got++;
                            }
                        }
                    }
                    out.add(new Button("<white>" + c.getValue(), CATEGORY_ICONS.getOrDefault(c.getKey(), Material.BOOK),
                            List.of(got + "/" + ids.size() + " completados"), v -> achievementList(v, c.getValue(), ids, 0)));
                }
                return out;
            }
        });
    }

    private void achievementList(Player p, String title, List<String> ids, int page) {
        ConfigurationSection sec = plugin.getConfig().getConfigurationSection("logros");
        if (sec == null) {
            return;
        }
        int per = 6;
        int from = page * per;
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<dark_green>" + title;
            }

            @Override
            List<String> text(Player viewer) {
                return List.of(ids.isEmpty() ? "Aún no hay logros en esta categoría." : "Cada logro paga una vez y suma puntos.");
            }

            @Override
            List<Button> buttons(Player viewer) {
                List<Button> out = new ArrayList<>();
                PlayerStore.Data d = data(viewer);
                for (int i = from; i < ids.size() && i < from + per; i++) {
                    ConfigurationSection a = sec.getConfigurationSection(ids.get(i));
                    if (a == null) {
                        continue;
                    }
                    boolean done = d.achievements.contains(ids.get(i));
                    int need = a.getInt("cantidad", 1);
                    int now = Math.min(value(viewer, a.getString("tipo", "")), need);
                    out.add(new Button((done ? "<green>✔ " : "<white>") + Botanic.MM.escapeTags(a.getString("nombre", ids.get(i))),
                            done ? Material.LIME_DYE : Material.GRAY_DYE,
                            List.of(Botanic.MM.escapeTags(a.getString("descripcion", "")), done ? "Completado" : now + "/" + need,
                                    a.getInt("puntos", 10) + " puntos · " + plugin.shop().money(a.getDouble("dinero", 0))),
                            v -> { }));
                }
                if (ids.size() > from + per) {
                    out.add(new Button("<yellow>Más →", Material.ARROW, List.of(), v -> achievementList(v, title, ids, page + 1)));
                } else {
                    out.add(new Button("<gray>Volver", Material.BARRIER, List.of(), Progress.this::achievements));
                }
                return out;
            }
        });
    }

    // ------------------------------------------------------------------ temporadas

    String seasonName() {
        return plugin.getConfig().getString("temporada.nombre", "");
    }

    private boolean seasonActive() {
        if (!plugin.getConfig().getBoolean("temporada.activado", true) || seasonName().isEmpty()) {
            return false;
        }
        LocalDate today = LocalDate.ofEpochDay(plugin.fun().today());
        try {
            LocalDate start = LocalDate.parse(plugin.getConfig().getString("temporada.inicio", "2000-01-01"));
            LocalDate end = LocalDate.parse(plugin.getConfig().getString("temporada.fin", "2000-01-01"));
            return !today.isBefore(start) && today.isBefore(end);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Suma puntos de temporada (misiones, diario, niveles, logros). */
    void seasonPoints(Player p, int points) {
        if (points <= 0 || !seasonActive()) {
            return;
        }
        PlayerStore.Data d = data(p);
        if (!seasonName().equals(d.season)) {
            d.season = seasonName();
            d.seasonPoints = 0;
        }
        d.seasonPoints += points;
        plugin.fun().store().changed();
    }

    private List<Map.Entry<UUID, PlayerStore.Data>> seasonRanking() {
        String name = seasonName();
        List<Map.Entry<UUID, PlayerStore.Data>> list = new ArrayList<>();
        for (Map.Entry<UUID, PlayerStore.Data> e : plugin.fun().store().all()) {
            if (name.equals(e.getValue().season) && e.getValue().seasonPoints > 0) {
                list.add(e);
            }
        }
        list.sort((a, b) -> Integer.compare(b.getValue().seasonPoints, a.getValue().seasonPoints));
        return list;
    }

    /** Al terminar la temporada (fecha fin) se premia a los primeros, una sola vez por temporada. */
    private void seasonEnd() {
        String name = seasonName();
        if (name.isEmpty() || !plugin.getConfig().getBoolean("temporada.activado", true)) {
            return;
        }
        LocalDate end;
        try {
            end = LocalDate.parse(plugin.getConfig().getString("temporada.fin", "2000-01-01"));
        } catch (RuntimeException e) {
            return;
        }
        if (LocalDate.ofEpochDay(plugin.fun().today()).isBefore(end)) {
            return;
        }
        org.bukkit.configuration.file.YamlConfiguration y = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(seasonFile);
        if (y.getBoolean("premiadas." + name)) {
            return;
        }
        y.set("premiadas." + name, true);
        try {
            y.save(seasonFile);
        } catch (IOException e) {
            plugin.getLogger().severe("No se pudo guardar temporadas.yml; no se premia para no premiar dos veces: " + e.getMessage());
            return;
        }
        List<Map.Entry<UUID, PlayerStore.Data>> rank = seasonRanking();
        ConfigurationSection prizes = plugin.getConfig().getConfigurationSection("temporada.premios");
        for (int i = 0; i < rank.size() && prizes != null; i++) {
            ConfigurationSection pr = prizes.getConfigurationSection(String.valueOf(i + 1));
            if (pr == null) {
                break;
            }
            UUID id = rank.get(i).getKey();
            String pname = rank.get(i).getValue().name;
            double money = pr.getDouble("dinero", 0);
            if (money > 0) {
                plugin.shop().payOffline(Bukkit.getOfflinePlayer(id), money, "temporada", name + " puesto " + (i + 1));
            }
            ConfigurationSection keys = pr.getConfigurationSection("llaves");
            if (keys != null) {
                for (String crate : keys.getKeys(false)) {
                    plugin.crates().giveKeys(id, crate, keys.getInt(crate));
                }
            }
            for (Player o : Bukkit.getOnlinePlayers()) {
                plugin.send(o, "season-winner", "place", String.valueOf(i + 1), "player", pname, "season", name);
            }
        }
        plugin.fun().store().saveSoon();
        plugin.getLogger().info("Temporada " + name + " terminada y premiada.");
    }

    private void season(Player p) {
        String name = seasonName();
        if (name.isEmpty()) {
            plugin.send(p, "season-none");
            return;
        }
        PlayerStore.Data d = data(p);
        int mine = name.equals(d.season) ? d.seasonPoints : 0;
        plugin.send(p, "season-info", "season", name, "end", plugin.getConfig().getString("temporada.fin", "?"),
                "points", String.valueOf(mine), "state", seasonActive() ? "en curso" : "cerrada");
        List<Map.Entry<UUID, PlayerStore.Data>> rank = seasonRanking();
        for (int i = 0; i < Math.min(5, rank.size()); i++) {
            p.sendMessage(Botanic.MM.deserialize("<dark_gray>" + (i + 1) + ". <white>" + Botanic.MM.escapeTags(rank.get(i).getValue().name)
                    + " <gray>· " + rank.get(i).getValue().seasonPoints + " puntos"));
        }
    }

    // ------------------------------------------------------------------ /habilidades, /profesion, /logros, /temporada

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] args) {
        if (!(s instanceof Player p)) {
            plugin.send(s, "only-players");
            return true;
        }
        switch (cmd.getName().toLowerCase(Locale.ROOT)) {
            case "profesion" -> profession(p, args);
            case "logros" -> achievements(p);
            case "temporada" -> season(p);
            default -> skills(p);
        }
        return true;
    }

    private void skills(Player p) {
        PlayerStore.Data d = data(p);
        p.sendMessage(Botanic.MM.deserialize("<dark_green><bold>Habilidades</bold></dark_green> <gray>· profesión: <white>"
                + (d.profession.isEmpty() ? "ninguna (/profesion)" : vocationName(d.profession))));
        for (Map.Entry<String, String> sk : SKILLS.entrySet()) {
            int xp = d.skills.getOrDefault(sk.getKey(), 0);
            int l = level(xp);
            String bar = l >= MAX_LEVEL ? "<gold>MÁX" : Fun.bar(into(xp), need(l + 1)) + " <white>" + into(xp) + "/" + need(l + 1);
            p.sendMessage(Botanic.MM.deserialize("<dark_gray>» <white>" + sk.getValue() + " <green>" + l + " " + bar
                    + " <dark_gray>· <gray>" + perkText(sk.getKey(), l)));
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] args) {
        List<String> out = new ArrayList<>();
        if (cmd.getName().equalsIgnoreCase("profesion")) {
            if (args.length == 1) {
                out.add("elegir");
            } else if (args.length == 2) {
                out.addAll(PROFESSIONS.keySet());
            }
        }
        return out;
    }

}
