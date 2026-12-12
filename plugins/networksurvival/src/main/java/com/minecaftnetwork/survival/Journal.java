package com.minecaftnetwork.survival;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.entity.minecart.StorageMinecart;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.LootGenerateEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

/**
 * Bitácora del Explorador (T2.7). Páginas de lore ({@code bitacora.capitulos}) que salen en cofres de estructuras
 * (con {@code bitacora.probabilidad-cofre}). La página es un papel con clave en el PDC; clic derecho la guarda en la
 * tabla {@code journal_pages} y la gasta (si ya la tenía, se queda el papel para regalarlo). Completar un capítulo da
 * su título. /bitacora abre el menú (cofre en Java, formulario en Bedrock).
 */
final class Journal implements Listener, TabExecutor {

    record Page(String id, String chapter, String title, String text) {}

    private final NetworkSurvival plugin;
    private final NamespacedKey pageKey;
    private final Map<UUID, Set<String>> found = new ConcurrentHashMap<>();
    private final Set<UUID> busy = new HashSet<>();

    Journal(NetworkSurvival plugin) {
        this.plugin = plugin;
        this.pageKey = new NamespacedKey(plugin, "journal_page");
    }

    private AsyncDb db() {
        return plugin.dataLayer() == null ? null : plugin.dataLayer().db();
    }

    private boolean enabled() {
        return plugin.getConfig().getBoolean("bitacora.activo", true) && db() != null;
    }

    void start() {
        Bukkit.getOnlinePlayers().forEach(p -> load(p.getUniqueId()));
    }

    // ------------------------------------------------------------------ config

    /** capítulo → sus páginas, en orden. */
    Map<String, List<Page>> chapters() {
        Map<String, List<Page>> out = new java.util.LinkedHashMap<>();
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("bitacora.capitulos");
        if (s == null) {
            return out;
        }
        for (String ch : s.getKeys(false)) {
            List<Page> pages = new ArrayList<>();
            ConfigurationSection ps = s.getConfigurationSection(ch + ".paginas");
            if (ps != null) {
                for (String id : ps.getKeys(false)) {
                    pages.add(new Page(id, ch, ps.getString(id + ".titulo", id), ps.getString(id + ".texto", "")));
                }
            }
            out.put(ch, pages);
        }
        return out;
    }

    private Page page(String id) {
        for (List<Page> l : chapters().values()) {
            for (Page p : l) {
                if (p.id().equals(id)) {
                    return p;
                }
            }
        }
        return null;
    }

    private String chapterName(String ch) {
        return plugin.getConfig().getString("bitacora.capitulos." + ch + ".nombre", ch);
    }

    int foundCount(Player p) {
        return found.getOrDefault(p.getUniqueId(), Set.of()).size();
    }

    // ------------------------------------------------------------------ cargar

    private void load(UUID id) {
        AsyncDb db = db();
        if (db == null) {
            return;
        }
        db.onMain(db.query(c -> {
            Set<String> out = new LinkedHashSet<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT page_id FROM journal_pages WHERE uuid = ? ORDER BY found_at")) {
                ps.setBytes(1, EconomyStore.bytes(id));
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(rs.getString(1));
                    }
                }
            }
            return out;
        }), set -> {
            if (Bukkit.getPlayer(id) != null) {
                Set<String> mine = ConcurrentHashMap.newKeySet();
                mine.addAll(set);
                found.put(id, mine);
            }
        }, "bitácora de " + id);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        load(e.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        found.remove(e.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ páginas como objeto

    ItemStack pageItem(Page pg) {
        ItemStack it = new ItemStack(Material.PAPER);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(Botanic.MM.deserialize("<!i><gold>Página de la Bitácora"));
        meta.lore(List.of(Botanic.MM.deserialize("<!i><gray>«" + Botanic.MM.escapeTags(pg.title()) + "»"),
                Botanic.MM.deserialize("<!i><dark_gray>" + Botanic.MM.stripTags(chapterName(pg.chapter()))),
                Component.empty(),
                Botanic.MM.deserialize("<!i><yellow>Clic derecho para guardarla en tu /bitacora")));
        meta.getPersistentDataContainer().set(pageKey, PersistentDataType.STRING, pg.id());
        meta.setEnchantmentGlintOverride(true);
        it.setItemMeta(meta);
        return it;
    }

    private String pageOf(ItemStack it) {
        if (it == null || it.getType() != Material.PAPER || !it.hasItemMeta()) {
            return null;
        }
        return it.getItemMeta().getPersistentDataContainer().get(pageKey, PersistentDataType.STRING);
    }

    /** Para otras recompensas (grietas): una página al azar como objeto, o null si no hay páginas. */
    ItemStack randomPageItem(Player p) {
        Page pg = randomPage(p);
        return pg == null ? null : pageItem(pg);
    }

    /** Una página al azar, mejor una que este jugador no tenga. */
    private Page randomPage(Player p) {
        List<Page> all = new ArrayList<>();
        chapters().values().forEach(all::addAll);
        if (all.isEmpty()) {
            return null;
        }
        Set<String> mine = p == null ? Set.of() : found.getOrDefault(p.getUniqueId(), Set.of());
        List<Page> missing = all.stream().filter(pg -> !mine.contains(pg.id())).toList();
        List<Page> from = missing.isEmpty() ? all : missing;
        return from.get(ThreadLocalRandom.current().nextInt(from.size()));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onLoot(LootGenerateEvent e) {
        if (e.isPlugin() || !plugin.getConfig().getBoolean("bitacora.activo", true)) {
            return;
        }
        InventoryHolder holder = e.getInventoryHolder();
        if (!(holder instanceof org.bukkit.block.Container) && !(holder instanceof StorageMinecart)) {
            return;
        }
        if (ThreadLocalRandom.current().nextDouble() >= plugin.getConfig().getDouble("bitacora.probabilidad-cofre", 0.10)) {
            return;
        }
        Page pg = randomPage(e.getEntity() instanceof Player p ? p : null);
        if (pg != null) {
            List<ItemStack> loot = new ArrayList<>(e.getLoot());
            loot.add(pageItem(pg));
            e.setLoot(loot);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onUse(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK)) {
            return;
        }
        Player p = e.getPlayer();
        ItemStack hand = p.getInventory().getItemInMainHand();
        String id = pageOf(hand);
        if (id == null) {
            return;
        }
        e.setCancelled(true);
        Page pg = page(id);
        Set<String> mine = found.get(p.getUniqueId());
        if (!enabled() || pg == null || mine == null) {
            plugin.send(p, "journal-cannot");
            return;
        }
        if (mine.contains(id)) {
            plugin.send(p, "journal-already", "page", pg.title());
            return;
        }
        if (!busy.add(p.getUniqueId())) {
            return;
        }
        UUID uid = p.getUniqueId();
        hand.setAmount(hand.getAmount() - 1);
        p.getInventory().setItemInMainHand(hand.getAmount() <= 0 ? null : hand);
        long now = System.currentTimeMillis();
        db().query(c -> {
            try (PreparedStatement ps = c.prepareStatement("INSERT IGNORE INTO journal_pages (uuid, page_id, found_at) VALUES (?, ?, ?)")) {
                ps.setBytes(1, EconomyStore.bytes(uid));
                ps.setString(2, id);
                ps.setTimestamp(3, new Timestamp(now));
                return ps.executeUpdate();
            }
        }).whenComplete((n, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            busy.remove(uid);
            if (err != null) {
                plugin.getLogger().warning("Bitácora: no se pudo guardar " + id + " de " + p.getName() + ": " + AsyncDb.unwrap(err).getMessage());
                giveBack(uid, pageItem(pg));
                if (p.isOnline()) {
                    plugin.send(p, "journal-cannot");
                }
                return;
            }
            mine.add(id);
            if (!p.isOnline()) {
                return;
            }
            p.playSound(p.getLocation(), Sound.ITEM_BOOK_PAGE_TURN, 1f, 1f);
            plugin.send(p, "journal-saved", "page", pg.title(), "found", String.valueOf(mine.size()));
            List<String> chapter = chapters().getOrDefault(pg.chapter(), List.of()).stream().map(Page::id).toList();
            if (BestiaryRules.chapterComplete(mine, chapter)) {
                plugin.titles().award(p, "capitulo:" + pg.chapter(),
                        plugin.getConfig().getString("bitacora.capitulos." + pg.chapter() + ".titulo", pg.chapter()));
            }
            plugin.progress().checkAchievements(p);
            readPage(p, pg, () -> open(p));
        }));
    }

    private void giveBack(UUID uid, ItemStack item) {
        Player p = Bukkit.getPlayer(uid);
        if (p == null) {
            plugin.mailbox().send(uid, item, "bitacora");
            return;
        }
        p.getInventory().addItem(item).values().forEach(left -> plugin.mailbox().send(uid, left, "bitacora"));
    }

    // ------------------------------------------------------------------ menús

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            plugin.send(sender, "only-players");
            return true;
        }
        open(p);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        return List.of();
    }

    void open(Player p) {
        if (!enabled()) {
            plugin.send(p, "journal-off");
            return;
        }
        if (!found.containsKey(p.getUniqueId())) {
            load(p.getUniqueId());
            plugin.send(p, "accessory-loading");
            return;
        }
        Map<String, List<Page>> chapters = chapters();
        List<String> ids = new ArrayList<>(chapters.keySet());
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<gold>Bitácora del Explorador";
            }

            @Override
            List<String> text(Player viewer) {
                int total = chapters.values().stream().mapToInt(List::size).sum();
                return List.of("Páginas encontradas: " + foundCount(viewer) + "/" + total + ".",
                        "Salen en cofres de estructuras. Completa un capítulo para ganar su título.");
            }

            @Override
            List<Button> buttons(Player viewer) {
                List<Button> out = new ArrayList<>();
                Set<String> mine = found.getOrDefault(viewer.getUniqueId(), Set.of());
                for (int i = 0; i < ids.size() && i < 7; i++) {
                    String ch = ids.get(i);
                    List<Page> pages = chapters.get(ch);
                    long have = pages.stream().filter(pg -> mine.contains(pg.id())).count();
                    boolean done = have == pages.size() && !pages.isEmpty();
                    out.add(new Button((done ? "<green>✔ " : "<white>") + Botanic.MM.stripTags(chapterName(ch)), Material.WRITABLE_BOOK,
                            List.of(have + "/" + pages.size() + " páginas", "Título: "
                                    + plugin.getConfig().getString("bitacora.capitulos." + ch + ".titulo", ch)),
                            v -> openChapter(v, ch, 0)));
                }
                return out;
            }
        });
    }

    private void openChapter(Player p, String ch, int page) {
        List<Page> pages = chapters().getOrDefault(ch, List.of());
        int per = 6;
        int from = page * per;
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<gold>" + Botanic.MM.stripTags(chapterName(ch));
            }

            @Override
            List<Button> buttons(Player viewer) {
                List<Button> out = new ArrayList<>();
                Set<String> mine = found.getOrDefault(viewer.getUniqueId(), Set.of());
                for (int i = from; i < pages.size() && i < from + per; i++) {
                    Page pg = pages.get(i);
                    boolean have = mine.contains(pg.id());
                    out.add(new Button(have ? "<white>" + pg.title() : "<dark_gray>Página " + (i + 1) + ": ???",
                            have ? Material.PAPER : Material.GRAY_DYE, List.of(have ? "Toca para leerla" : "Aún no la encuentras"),
                            v -> {
                                if (found.getOrDefault(v.getUniqueId(), Set.of()).contains(pg.id())) {
                                    readPage(v, pg, () -> openChapter(v, ch, page));
                                }
                            }));
                }
                if (pages.size() > from + per) {
                    out.add(new Button("<yellow>Más →", Material.ARROW, List.of(), v -> openChapter(v, ch, page + 1)));
                } else {
                    out.add(new Button("<gray>Volver", Material.BARRIER, List.of(), Journal.this::open));
                }
                return out;
            }
        });
    }

    private void readPage(Player p, Page pg, Runnable back) {
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<gold>" + pg.title();
            }

            @Override
            List<String> text(Player viewer) {
                return List.of(pg.text());
            }

            @Override
            List<Button> buttons(Player viewer) {
                return List.of(new Button("<gray>Volver", Material.ARROW, List.of(), v -> back.run()));
            }
        });
    }
}
