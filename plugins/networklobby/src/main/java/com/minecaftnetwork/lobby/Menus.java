package com.minecaftnetwork.lobby;

import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/** Perfil, cosméticos y ajustes. En Bedrock se abren como formularios nativos (BedrockForms). */
public final class Menus {

    private static final LegacyComponentSerializer AMP = LegacyComponentSerializer.builder()
            .character('&').hexColors().build();

    private final NetworkLobby plugin;
    private Method papiSet;
    private boolean papiChecked;

    public Menus(NetworkLobby plugin) {
        this.plugin = plugin;
    }

    // ------------------------------------------------------------------ datos del perfil

    /** Prefijo de LuckPerms en MiniMessage (o "Jugador" si no tiene). */
    public String rank(Player p) {
        String prefix = "";
        if (Bukkit.getPluginManager().isPluginEnabled("LuckPerms")) {
            try {
                prefix = RankInfo.prefix(p);
            } catch (RuntimeException | LinkageError ignored) {
                prefix = "";
            }
        }
        String visible = prefix.replaceAll("(?i)&#[0-9a-f]{6}|&[0-9a-fk-or]", "").strip();
        if (visible.isEmpty()) {
            return "<gray>Jugador";
        }
        return Msg.MM.serialize(AMP.deserialize(prefix.strip()));
    }

    public boolean bedrock(Player p) {
        return plugin.floodgate() && BedrockForms.isBedrock(p.getUniqueId());
    }

    /** Tiempo jugado de NetworkCore-Paper (%mcn_playtime%) si PlaceholderAPI está instalado. */
    public String playtime(Player p) {
        if (!papiChecked) {
            papiChecked = true;
            if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
                try {
                    papiSet = Class.forName("me.clip.placeholderapi.PlaceholderAPI")
                            .getMethod("setPlaceholders", org.bukkit.OfflinePlayer.class, String.class);
                } catch (ReflectiveOperationException ignored) {
                    papiSet = null;
                }
            }
        }
        if (papiSet == null) {
            return "-";
        }
        try {
            String v = (String) papiSet.invoke(null, p, "%mcn_playtime%");
            return v == null || v.contains("%") ? "-" : v;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return "-";
        }
    }

    /** Mejor tiempo del parkour y puesto en el top, o null si nunca lo terminó. */
    public String[] parkour(Player p) {
        LobbyData.Record r = plugin.data().records.get(p.getUniqueId());
        if (r == null) {
            return null;
        }
        List<LobbyData.Record> all = plugin.data().top(Integer.MAX_VALUE);
        int pos = 1;
        for (LobbyData.Record o : all) {
            if (o.uuid().equals(p.getUniqueId())) {
                break;
            }
            pos++;
        }
        return new String[]{Parkour.format(r.millis()), String.valueOf(pos), String.valueOf(all.size())};
    }

    // ------------------------------------------------------------------ ítems

    private ItemStack item(Material mat, String name, List<String> lore, boolean glow) {
        ItemStack it = new ItemStack(mat);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(Msg.item(name));
        if (lore != null) {
            meta.lore(Msg.lore(lore));
        }
        if (glow) {
            meta.setEnchantmentGlintOverride(true);
        }
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
        it.setItemMeta(meta);
        return it;
    }

    private ItemStack glass() {
        return item(Material.BLACK_STAINED_GLASS_PANE, " ", null, false);
    }

    private static String onOff(boolean on) {
        return on ? "<green><bold>ACTIVADO" : "<red><bold>DESACTIVADO";
    }

    private void click(Player p) {
        p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.3f);
    }

    // ------------------------------------------------------------------ perfil

    public String rewardState(Player p) {
        Rewards r = plugin.rewards();
        if (!r.enabled()) {
            return "<gray>desactivada";
        }
        return r.canClaim(p) ? "<green><bold>¡LISTA!" : "<gray>vuelve en <white>" + r.timeLeft();
    }

    public void openProfile(Player p) {
        if (bedrock(p)) {
            BedrockForms.profile(plugin, p);
            return;
        }
        PlayerPrefs.Prefs pr = plugin.prefs().get(p.getUniqueId());
        Menu m = new Menu(3, Msg.raw("profile-title")).fill(glass());
        ItemStack head = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta sm = (SkullMeta) head.getItemMeta();
        sm.setOwningPlayer(p);
        sm.displayName(Msg.item("<color:#F4C430><bold>" + p.getName()));
        sm.lore(Msg.lore(List.of(
                "<gray>Rango: " + rank(p),
                "<gray>Plataforma: <white>" + (bedrock(p) ? "Bedrock" : "Java"),
                "<gray>Tiempo jugado: <white>" + playtime(p),
                "",
                "<gray>Pétalos: <color:#F4B6C8>" + pr.petals + " ❀",
                "<gray>Racha diaria: <white>" + plugin.rewards().currentStreak(pr) + " <dark_gray>(mejor: " + pr.bestStreak + ")",
                "<gray>PvP del lobby: <white>" + pr.pvpKills + " <gray>bajas, <white>" + pr.pvpDeaths + " <gray>muertes",
                "",
                "<gray>En la network: <color:#4A8B5C>" + plugin.link().total() + " <gray>jugadores")));
        head.setItemMeta(sm);
        m.set(13, head, null);

        boolean ready = plugin.rewards().canClaim(p);
        m.set(10, item(ready ? Material.CHEST_MINECART : Material.MINECART, "<color:#F4C430><bold>Recompensa diaria", List.of(
                "<gray>Estado: " + rewardState(p),
                "<gray>Racha: <white>" + plugin.rewards().currentStreak(pr) + " días",
                "<gray>Cada 7 días seguidos: <color:#F4B6C8>premio extra",
                "",
                ready ? "<yellow>Clic para reclamar" : "<dark_gray>Ya la reclamaste hoy"), ready), pl -> {
            plugin.rewards().claim(pl);
            openProfile(pl);
        });

        String[] pk = parkour(p);
        List<String> pkLore = new ArrayList<>();
        if (pk == null) {
            pkLore.add("<gray>Todavía no terminaste el tobogán.");
        } else {
            pkLore.add("<gray>Mejor tiempo: <white>" + pk[0]);
            pkLore.add("<gray>Puesto: <color:#F4C430>#" + pk[1] + " <dark_gray>de " + pk[2]);
        }
        if (plugin.course() != null && plugin.course().enabled() && plugin.course().number() > 0) {
            pkLore.add("<gray>Pista actual: <white>#" + plugin.course().number());
        }
        pkLore.add("");
        pkLore.add("<yellow>Clic para ir al parkour");
        m.set(11, item(Material.FEATHER, "<color:#7B5EA7><bold>Tobogán (parkour)", pkLore, false), pl -> {
            pl.closeInventory();
            plugin.parkour().teleportToStart(pl);
        });
        m.set(12, item(Material.CLOCK, "<color:#F4C430><bold>Misiones y logros", List.of(
                "<gray>Misiones de hoy: <white>" + plugin.missions().summary(p),
                "<gray>Logros: <white>" + plugin.achievements().unlockedCount(p) + "/" + plugin.achievements().total(),
                "<gray>Dan pétalos y cajas misteriosas.",
                "",
                "<yellow>Clic para ver"), false), pl -> plugin.missions().open(pl));
        m.set(14, item(Material.CHEST, "<color:#B57EDC><bold>Cajas misteriosas", List.of(
                "<gray>Tienes: <white>" + pr.boxes,
                "<gray>Pueden traer pétalos o cosméticos.",
                "",
                "<yellow>Clic para abrir"), pr.boxes > 0), pl -> plugin.boxes().openMenu(pl));
        m.set(15, item(Material.ENDER_CHEST, "<color:#7EB8D4><bold>Cosméticos", List.of(
                "<gray>Estelas, sombreros, mascotas y gadgets.",
                "<gray>Pétalos: <color:#F4B6C8>" + pr.petals + " ❀",
                "",
                "<yellow>Clic para abrir"), false), pl -> {
            click(pl);
            openCosmetics(pl);
        });
        m.set(16, item(Material.WRITABLE_BOOK, "<color:#4A8B5C><bold>Amigos", List.of(
                "<gray>Tu lista de amigos y dónde juegan.",
                "<gray>Comando: <white>/amigos",
                "",
                "<yellow>Clic para ver"), false), pl -> {
            pl.closeInventory();
            plugin.link().social(pl, "friends");
        });
        m.set(21, item(Material.COMPARATOR, "<color:#F4C430><bold>Ajustes", List.of(
                "<gray>Velocidad, doble salto, jugadores y vuelo.",
                "",
                "<yellow>Clic para abrir"), false), pl -> {
            click(pl);
            openSettings(pl);
        });
        m.set(23, item(Material.CAKE, "<color:#FF6B8B><bold>Party", List.of(
                "<gray>Juega con tus amigos: el líder entra",
                "<gray>a un modo y la party lo sigue.",
                "<gray>Comando: <white>/party",
                "",
                "<yellow>Clic para ver"), false), pl -> {
            pl.closeInventory();
            plugin.link().social(pl, "party");
        });
        p.openInventory(m.getInventory());
        click(p);
    }

    // ------------------------------------------------------------------ cosméticos

    private static final int[] CATEGORY_SLOTS = {10, 12, 14, 16};
    private static final int[] ITEM_SLOTS = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25, 28, 29, 30, 31, 32, 33, 34};

    private ItemStack petalsItem(Player p) {
        PlayerPrefs.Prefs pr = plugin.prefs().get(p.getUniqueId());
        return item(Material.PINK_PETALS, "<color:#F4B6C8><bold>" + pr.petals + " pétalos ❀", List.of(
                "<gray>Gánalos con la <color:#F4C430>recompensa diaria",
                "<gray>y úsalos para comprar cosméticos.",
                "<gray>Los rangos los tienen todos en <color:#F4C430>/tienda"), false);
    }

    public void openCosmetics(Player p) {
        if (bedrock(p)) {
            BedrockForms.cosmetics(plugin, p);
            return;
        }
        Menu m = new Menu(3, Msg.raw("cosmetics-title")).fill(glass());
        Cosmetics.Category[] cats = Cosmetics.Category.values();
        for (int i = 0; i < cats.length && i < CATEGORY_SLOTS.length; i++) {
            Cosmetics.Category c = cats[i];
            Cosmetics.Item active = plugin.cosmetics().active(p, c);
            List<Cosmetics.Item> all = Cosmetics.all(c);
            long have = all.stream().filter(it -> plugin.cosmetics().unlocked(p, it)).count();
            m.set(CATEGORY_SLOTS[i], item(c.icon, c.color + "<bold>" + c.title, List.of(
                    "<gray>Desbloqueados: <white>" + have + "/" + all.size(),
                    "<gray>En uso: " + (active == null ? "<white>ninguno" : active.name()),
                    "",
                    "<yellow>Clic para abrir"), active != null), pl -> {
                click(pl);
                openCategory(pl, c);
            });
        }
        m.set(22, petalsItem(p), null);
        m.set(18, item(Material.ARROW, "<gray>Volver", null, false), pl -> {
            click(pl);
            openProfile(pl);
        });
        p.openInventory(m.getInventory());
    }

    public List<String> itemLore(Player p, Cosmetics.Item it) {
        boolean unlocked = plugin.cosmetics().unlocked(p, it);
        boolean using = it.equals(plugin.cosmetics().active(p, it.category()));
        List<String> lore = new ArrayList<>();
        lore.add("<gray>" + it.description());
        lore.add("<gray>Nivel: " + (it.free() ? "<green>gratis" : "<white>" + it.tier()));
        lore.add("");
        if (using) {
            lore.add("<green><bold>EN USO");
            lore.add("<yellow>Clic para quitarlo");
        } else if (unlocked) {
            lore.add("<yellow>Clic para usarlo");
        } else {
            long price = plugin.cosmetics().price(it);
            if (price > 0) {
                lore.add("<gray>Precio: <color:#F4B6C8>" + price + " pétalos ❀");
                lore.add("<gray>o con el rango <white>" + it.tier() + " <gray>en <color:#F4C430>/tienda");
                lore.add("<yellow>Clic para comprar");
            } else if (Cosmetics.EVENT_TIER.equals(it.tier())) {
                lore.add("<red>Premio del evento de Navidad");
                lore.add("<gray>Encuentra todos los regalos escondidos.");
            } else {
                lore.add("<red>Exclusivo del rango <white>" + it.tier());
                lore.add("<gray>Rangos en <color:#F4C430>/tienda");
            }
        }
        return lore;
    }

    public void openCategory(Player p, Cosmetics.Category c) {
        if (bedrock(p)) {
            BedrockForms.category(plugin, p, c);
            return;
        }
        Menu m = new Menu(5, Msg.raw("cosmetics-title") + " <dark_gray>» " + c.title).fill(glass());
        List<Cosmetics.Item> items = Cosmetics.all(c);
        Cosmetics.Item active = plugin.cosmetics().active(p, c);
        for (int i = 0; i < items.size() && i < ITEM_SLOTS.length; i++) {
            Cosmetics.Item it = items.get(i);
            boolean unlocked = plugin.cosmetics().unlocked(p, it);
            m.set(ITEM_SLOTS[i], item(unlocked ? it.icon() : Material.GRAY_DYE, it.name(), itemLore(p, it), it.equals(active)), pl -> {
                if (!plugin.cosmetics().unlocked(pl, it) && plugin.cosmetics().price(it) > 0) {
                    confirmBuy(pl, it);
                    return;
                }
                choose(pl, it);
                openCategory(pl, c);
            });
        }
        m.set(40, item(Material.BARRIER, "<red><bold>Quitar", null, false), pl -> {
            remove(pl, c);
            openCategory(pl, c);
        });
        m.set(44, petalsItem(p), null);
        m.set(36, item(Material.ARROW, "<gray>Volver", null, false), pl -> {
            click(pl);
            openCosmetics(pl);
        });
        p.openInventory(m.getInventory());
    }

    /** Usar, quitar o (si está bloqueado y se vende) abrir la compra. */
    public void choose(Player p, Cosmetics.Item it) {
        if (!plugin.cosmetics().unlocked(p, it)) {
            if (plugin.cosmetics().price(it) > 0) {
                confirmBuy(p, it);
            } else if (Cosmetics.EVENT_TIER.equals(it.tier())) {
                Msg.send(p, "cosmetic-event-locked");
                p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.6f, 1.0f);
            } else {
                Msg.send(p, "cosmetic-locked", "rank", it.tier());
                p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.6f, 1.0f);
            }
            return;
        }
        if (it.equals(plugin.cosmetics().active(p, it.category()))) {
            remove(p, it.category());
            return;
        }
        plugin.cosmetics().select(p, it.category(), it);
        Msg.send(p, "cosmetic-selected", "name", Msg.legacy(it.name()));
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.6f, 1.4f);
    }

    public void remove(Player p, Cosmetics.Category c) {
        plugin.cosmetics().select(p, c, null);
        Msg.send(p, "cosmetic-removed", "category", c.title.toLowerCase());
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.6f, 0.9f);
    }

    public void confirmBuy(Player p, Cosmetics.Item it) {
        if (bedrock(p)) {
            BedrockForms.confirmBuy(plugin, p, it);
            return;
        }
        long price = plugin.cosmetics().price(it);
        Menu m = new Menu(3, Msg.raw("buy-title")).fill(glass());
        m.set(13, item(it.icon(), it.name(), List.of("<gray>" + it.description(), "",
                "<gray>Precio: <color:#F4B6C8>" + price + " pétalos ❀",
                "<gray>Tienes: <white>" + plugin.prefs().get(p.getUniqueId()).petals), false), null);
        m.set(11, item(Material.LIME_CONCRETE, "<green><bold>Comprar por " + price + " pétalos", null, false), pl -> {
            buy(pl, it);
            openCategory(pl, it.category());
        });
        m.set(15, item(Material.RED_CONCRETE, "<red><bold>Cancelar", null, false), pl -> {
            click(pl);
            openCategory(pl, it.category());
        });
        p.openInventory(m.getInventory());
    }

    public void buy(Player p, Cosmetics.Item it) {
        switch (plugin.cosmetics().buy(p, it)) {
            case OK -> {
                Msg.send(p, "buy-ok", "name", Msg.legacy(it.name()), "petals",
                        String.valueOf(plugin.prefs().get(p.getUniqueId()).petals));
                p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.6f, 1.4f);
                plugin.cosmetics().select(p, it.category(), it);
            }
            case ALREADY -> Msg.send(p, "buy-already");
            case NOT_FOR_SALE -> Msg.send(p, "cosmetic-locked", "rank", it.tier());
            case NO_PETALS -> {
                Msg.send(p, "buy-no-petals", "price", String.valueOf(plugin.cosmetics().price(it)),
                        "petals", String.valueOf(plugin.prefs().get(p.getUniqueId()).petals));
                p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.6f, 1.0f);
            }
        }
    }

    // ------------------------------------------------------------------ ajustes

    public void openSettings(Player p) {
        if (bedrock(p)) {
            BedrockForms.settings(plugin, p);
            return;
        }
        PlayerPrefs.Prefs prefs = plugin.prefs().get(p.getUniqueId());
        Menu m = new Menu(3, Msg.raw("settings-title")).fill(glass());
        m.set(10, item(Material.SUGAR, "<white><bold>Velocidad", List.of(onOff(prefs.speed), "",
                "<gray>Caminar más rápido por el lobby.", "<yellow>Clic para cambiar"), prefs.speed), pl -> {
            setSpeed(pl, !plugin.prefs().get(pl.getUniqueId()).speed);
            openSettings(pl);
        });
        m.set(12, item(Material.RABBIT_FOOT, "<white><bold>Doble salto", List.of(onOff(prefs.doubleJump), "",
                "<gray>Pulsa dos veces el salto en el aire.", "<yellow>Clic para cambiar"), prefs.doubleJump), pl -> {
            setDoubleJump(pl, !plugin.prefs().get(pl.getUniqueId()).doubleJump);
            openSettings(pl);
        });
        boolean visible = !plugin.hotbar().isHiding(p);
        m.set(14, item(visible ? Material.LIME_DYE : Material.GRAY_DYE, "<white><bold>Jugadores", List.of(
                visible ? "<green><bold>VISIBLES" : "<red><bold>OCULTOS", "",
                "<gray>Ver u ocultar a los demás jugadores.", "<yellow>Clic para cambiar"), false), pl -> {
            plugin.hotbar().toggleVisibility(pl);
            openSettings(pl);
        });
        boolean canFly = p.hasPermission("networklobby.fly");
        boolean flying = plugin.isFlying(p);
        m.set(16, item(canFly ? Material.ELYTRA : Material.BARRIER, "<white><bold>Vuelo", canFly
                ? List.of(onOff(flying), "", "<gray>Volar libremente por el lobby.", "<yellow>Clic para cambiar")
                : List.of("<red>Bloqueado: <gray>necesitas <white>MVP", "<gray>Rangos en <color:#F4C430>/tienda"),
                flying), pl -> {
            if (!pl.hasPermission("networklobby.fly")) {
                Msg.send(pl, "cosmetic-locked", "rank", "MVP");
                return;
            }
            Msg.send(pl, plugin.toggleFly(pl) ? "fly-on" : "fly-off");
            openSettings(pl);
        });
        m.set(22, item(Material.ARROW, "<gray>Volver", null, false), pl -> {
            click(pl);
            openProfile(pl);
        });
        p.openInventory(m.getInventory());
    }

    public void setSpeed(Player p, boolean on) {
        plugin.prefs().get(p.getUniqueId()).speed = on;
        plugin.prefs().changed();
        plugin.movement().prepare(p);
        Msg.send(p, on ? "speed-on" : "speed-off");
        click(p);
    }

    public void setDoubleJump(Player p, boolean on) {
        plugin.prefs().get(p.getUniqueId()).doubleJump = on;
        plugin.prefs().changed();
        if (!on && !plugin.isFlying(p) && p.getGameMode() != org.bukkit.GameMode.CREATIVE) {
            p.setFlying(false);
            p.setAllowFlight(false);
        }
        plugin.movement().prepare(p);
        Msg.send(p, on ? "double-jump-on" : "double-jump-off");
        click(p);
    }
}
