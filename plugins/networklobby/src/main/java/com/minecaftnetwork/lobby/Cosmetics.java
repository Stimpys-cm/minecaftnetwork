package com.minecaftnetwork.lobby;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Cosméticos del lobby: estelas, sombreros, mascotas y gadgets.
 * Se desbloquean con el rango (VIP, MVP, MVP+), con networklobby.cosmetic.<id> o comprándolos con pétalos.
 * Los de nivel "gratis" los tiene todo el mundo.
 */
public final class Cosmetics {

    public enum Category {
        TRAIL("trail", "Estelas", Material.BLAZE_POWDER, "<color:#F4A030>"),
        HAT("hat", "Sombreros", Material.CARVED_PUMPKIN, "<color:#F4C430>"),
        PET("pet", "Mascotas", Material.BONE, "<color:#4A8B5C>"),
        GADGET("gadget", "Gadgets", Material.FIREWORK_ROCKET, "<color:#7B5EA7>");

        public final String key;
        public final String title;
        public final Material icon;
        public final String color;

        Category(String key, String title, Material icon, String color) {
            this.key = key;
            this.title = title;
            this.icon = icon;
            this.color = color;
        }

        public static Category of(String key) {
            for (Category c : values()) {
                if (c.key.equalsIgnoreCase(key) || c.name().equalsIgnoreCase(key)) {
                    return c;
                }
            }
            return null;
        }
    }

    /** Un cosmético. tier: "" (gratis), "VIP", "MVP", "MVP+" o "Navidad" (premio del evento). */
    public record Item(String id, Category category, String name, Material icon, String tier, String description) {
        public String key() {
            return category.key + ":" + id;
        }

        public String permission() {
            return "networklobby.cosmetic." + id;
        }

        public boolean free() {
            return tier.isEmpty();
        }
    }

    /** Partículas de una estela. */
    public record TrailFx(Particle particle, int count, double spread, double speed) {}

    /** Nivel de los cosméticos que solo se ganan en el evento de Navidad (no se venden ni vienen con rango). */
    public static final String EVENT_TIER = "Navidad";

    private static final Map<String, Item> ITEMS = new LinkedHashMap<>();
    private static final Map<String, TrailFx> FX = new HashMap<>();

    static {
        trail("corazones", "<color:#FF6B8B>Corazones", Material.RED_DYE, "VIP", Particle.HEART, 1, 0.3, 0);
        trail("notas", "<color:#7EB8D4>Notas musicales", Material.NOTE_BLOCK, "VIP", Particle.NOTE, 1, 0.4, 1);
        trail("felicidad", "<color:#4A8B5C>Felicidad", Material.EMERALD, "MVP", Particle.HAPPY_VILLAGER, 3, 0.3, 0);
        trail("nubes", "<color:#F5F0E6>Nubes", Material.WHITE_WOOL, "MVP", Particle.CLOUD, 2, 0.15, 0.01);
        trail("llamas", "<color:#F4A030>Llamas", Material.BLAZE_POWDER, "MVP", Particle.FLAME, 3, 0.15, 0.01);
        trail("cerezo", "<color:#F4B6C8>Pétalos de cerezo", Material.CHERRY_LEAVES, "MVP+", Particle.CHERRY_LEAVES, 3, 0.4, 0);
        trail("magia", "<color:#7B5EA7>Magia", Material.AMETHYST_SHARD, "MVP+", Particle.WITCH, 4, 0.3, 0);
        trail("estrellas", "<color:#F5F0E6>Estrellas", Material.END_ROD, "MVP+", Particle.END_ROD, 2, 0.2, 0.01);
        trail("nieve", "<color:#BFE6FF>Copos de nieve", Material.SNOWBALL, "MVP+", Particle.SNOWFLAKE, 3, 0.3, 0.01);
        trail("almas", "<color:#5FD7E0>Fuego de almas", Material.SOUL_LANTERN, "MVP+", Particle.SOUL_FIRE_FLAME, 3, 0.15, 0.01);
        trail("navidad", "<gradient:#E04848:#4A8B5C>Espíritu navideño</gradient>", Material.SPRUCE_SAPLING, EVENT_TIER,
                Particle.TOTEM_OF_UNDYING, 3, 0.3, 0.05);

        add("calabaza", Category.HAT, "<color:#F4A030>Calabaza", Material.CARVED_PUMPKIN, "", "Un clásico de otoño.");
        add("creeper", Category.HAT, "<color:#4A8B5C>Cabeza de creeper", Material.CREEPER_HEAD, "", "Sssss...");
        add("zombi", Category.HAT, "<color:#5FA05F>Cabeza de zombi", Material.ZOMBIE_HEAD, "VIP", "Cerebrooos.");
        add("esqueleto", Category.HAT, "<color:#E0E0E0>Calavera", Material.SKELETON_SKULL, "VIP", "Huesos con estilo.");
        add("piglin", Category.HAT, "<color:#F4C430>Cabeza de piglin", Material.PIGLIN_HEAD, "MVP", "Le encanta el oro.");
        add("dragon", Category.HAT, "<color:#7B5EA7>Cabeza de dragón", Material.DRAGON_HEAD, "MVP+", "El jefe final.");

        add("cerdito", Category.PET, "<color:#FFB6C1>Cerdito", Material.PORKCHOP, "", "Un cerdito bebé que te sigue.");
        add("pollito", Category.PET, "<color:#F5F0E6>Pollito", Material.FEATHER, "", "Pío, pío.");
        add("lobito", Category.PET, "<color:#E0E0E0>Lobito", Material.BONE, "VIP", "Tu fiel compañero.");
        add("gatito", Category.PET, "<color:#F4C430>Gatito", Material.STRING, "VIP", "Ronronea a tu lado.");
        add("panda", Category.PET, "<color:#F5F0E6>Panda", Material.BAMBOO, "MVP", "Un panda bebé dormilón.");
        add("loro", Category.PET, "<color:#4A8B5C>Loro", Material.WHEAT_SEEDS, "MVP", "Vuela a tu alrededor.");
        add("oveja", Category.PET, "<gradient:#FF6B8B:#7EB8D4>Oveja arcoíris</gradient>", Material.PINK_WOOL, "MVP+", "Cambia de color sin parar.");
        add("snifflet", Category.PET, "<color:#C46A4A>Sniffer bebé", Material.TORCHFLOWER_SEEDS, "MVP+", "Olfatea semillas antiguas.");
        add("abeja", Category.PET, "<color:#F4C430>Abejita", Material.HONEYCOMB, "MVP+", "Zzz... polinizando el lobby.");

        add("petalos", Category.GADGET, "<color:#F4B6C8>Explosión de pétalos", Material.PINK_PETALS, "", "Lluvia de pétalos y un saltito.");
        add("pintura", Category.GADGET, "<color:#7EB8D4>Pistola de pintura", Material.DIAMOND_HOE, "VIP", "Pinta los bloques de colores unos segundos.");
        add("gancho", Category.GADGET, "<color:#F4C430>Gancho", Material.FISHING_ROD, "MVP", "Lánzalo a un bloque y sal volando hacia él.");
        add("fuegos", Category.GADGET, "<color:#FF6B8B>Fuegos artificiales", Material.FIREWORK_ROCKET, "MVP+", "Lanza un cohete de colores.");
    }

    private static void add(String id, Category c, String name, Material icon, String tier, String desc) {
        ITEMS.put(c.key + ":" + id, new Item(id, c, name, icon, tier, desc));
    }

    private static void trail(String id, String name, Material icon, String tier, Particle p, int count, double spread, double speed) {
        add(id, Category.TRAIL, name, icon, tier, "Partículas detrás de ti al caminar.");
        FX.put(id, new TrailFx(p, count, spread, speed));
    }

    public static List<Item> all(Category c) {
        List<Item> out = new ArrayList<>();
        for (Item i : ITEMS.values()) {
            if (i.category() == c) {
                out.add(i);
            }
        }
        return out;
    }

    public static Item find(Category c, String id) {
        return id == null || id.isEmpty() ? null : ITEMS.get(c.key + ":" + id);
    }

    private final NetworkLobby plugin;
    private final Map<UUID, Location> lastPos = new HashMap<>();

    public Cosmetics(NetworkLobby plugin) {
        this.plugin = plugin;
    }

    // ------------------------------------------------------------------ desbloqueo y compra

    private static String group(String tier) {
        return switch (tier) {
            case "VIP" -> "vip";
            case "MVP" -> "mvp";
            case "MVP+" -> "mvpplus";
            default -> null;
        };
    }

    /** ¿Lo tiene por rango o permiso? (sin contar lo comprado). */
    public boolean byRank(Player p, Item i) {
        if (i.free() || p.hasPermission("networklobby.cosmetic.*") || p.hasPermission(i.permission())) {
            return true;
        }
        String g = group(i.tier());
        return g != null && p.hasPermission("group." + g);
    }

    public boolean unlocked(Player p, Item i) {
        return byRank(p, i) || plugin.prefs().get(p.getUniqueId()).owned.contains(i.key());
    }

    /** Precio en pétalos según el nivel (0 = solo con rango). */
    public long price(Item i) {
        if (i.free()) {
            return 0;
        }
        String g = group(i.tier());
        long def = switch (i.tier()) {
            case "VIP" -> 300;
            case "MVP" -> 800;
            default -> 0;
        };
        return Math.max(0, plugin.getConfig().getLong("shop.prices." + g, def));
    }

    public enum BuyResult { OK, ALREADY, NOT_FOR_SALE, NO_PETALS }

    public BuyResult buy(Player p, Item i) {
        PlayerPrefs.Prefs pr = plugin.prefs().get(p.getUniqueId());
        if (unlocked(p, i)) {
            return BuyResult.ALREADY;
        }
        long price = price(i);
        if (price <= 0) {
            return BuyResult.NOT_FOR_SALE;
        }
        if (pr.petals < price) {
            return BuyResult.NO_PETALS;
        }
        pr.petals -= price;
        pr.owned.add(i.key());
        plugin.prefs().changed();
        plugin.getLogger().info(p.getName() + " compró " + i.key() + " por " + price + " pétalos");
        return BuyResult.OK;
    }

    // ------------------------------------------------------------------ selección

    private static String selectedId(PlayerPrefs.Prefs pr, Category c) {
        return switch (c) {
            case TRAIL -> pr.trail;
            case HAT -> pr.hat;
            case PET -> pr.pet;
            case GADGET -> pr.gadget;
        };
    }

    /** El cosmético elegido de una categoría, si todavía lo tiene desbloqueado. */
    public Item active(Player p, Category c) {
        Item i = find(c, selectedId(plugin.prefs().get(p.getUniqueId()), c));
        return i != null && unlocked(p, i) ? i : null;
    }

    public void select(Player p, Category c, Item i) {
        PlayerPrefs.Prefs pr = plugin.prefs().get(p.getUniqueId());
        String id = i == null ? "" : i.id();
        switch (c) {
            case TRAIL -> pr.trail = id;
            case HAT -> pr.hat = id;
            case PET -> pr.pet = id;
            case GADGET -> pr.gadget = id;
        }
        plugin.prefs().changed();
        switch (c) {
            case HAT -> applyHat(p);
            case PET -> plugin.pets().update(p);
            case GADGET -> plugin.hotbar().giveGadget(p);
            default -> { }
        }
    }

    /** Pone (o quita) el sombrero. En el PvP del lobby se usa el casco de la armadura. */
    public void applyHat(Player p) {
        if (plugin.pvp().inPvp(p) || plugin.isBuilder(p)) {
            return;
        }
        Item hat = active(p, Category.HAT);
        if (hat == null) {
            p.getInventory().setHelmet(null);
            return;
        }
        ItemStack it = new ItemStack(hat.icon());
        ItemMeta meta = it.getItemMeta();
        meta.displayName(Msg.item(hat.name()));
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
        it.setItemMeta(meta);
        p.getInventory().setHelmet(it);
    }

    // ------------------------------------------------------------------ estelas

    /** Cada 3 ticks: partículas detrás de quien se movió. No se ven si el jugador está oculto o en el parkour. */
    public void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!p.getWorld().equals(plugin.world())) {
                continue;
            }
            Location now = p.getLocation();
            Location before = lastPos.put(p.getUniqueId(), now);
            Item t = active(p, Category.TRAIL);
            TrailFx fx = t == null ? null : FX.get(t.id());
            if (fx == null || before == null || !before.getWorld().equals(now.getWorld())
                    || before.distanceSquared(now) < 0.0025 || plugin.parkour().isRunning(p)
                    || p.isInvisible() || p.getGameMode() == org.bukkit.GameMode.SPECTATOR) {
                continue;
            }
            Location at = now.clone().add(0, 0.15, 0);
            for (Player viewer : p.getWorld().getPlayers()) {
                if (viewer.equals(p) || viewer.canSee(p)) {
                    viewer.spawnParticle(fx.particle(), at, fx.count(), fx.spread(), 0.1, fx.spread(), fx.speed());
                }
            }
        }
    }

    public void forget(UUID id) {
        lastPos.remove(id);
    }
}
