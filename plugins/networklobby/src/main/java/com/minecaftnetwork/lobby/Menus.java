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
    private static final int[] TRAIL_SLOTS = {11, 12, 13, 14, 15, 20, 21, 22, 23, 24};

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

    public void openProfile(Player p) {
        if (bedrock(p)) {
            BedrockForms.profile(plugin, p);
            return;
        }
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
                "<gray>En la network: <color:#4A8B5C>" + plugin.link().total() + " <gray>jugadores")));
        head.setItemMeta(sm);
        m.set(13, head, null);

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
        Cosmetics.Trail active = plugin.cosmetics().active(p);
        m.set(15, item(Material.ENDER_CHEST, "<color:#7EB8D4><bold>Cosméticos", List.of(
                "<gray>Estela: " + (active == null ? "<white>ninguna" : active.name()),
                "",
                "<yellow>Clic para elegir"), false), pl -> {
            click(pl);
            openCosmetics(pl);
        });
        m.set(22, item(Material.COMPARATOR, "<color:#F4C430><bold>Ajustes", List.of(
                "<gray>Velocidad, doble salto, jugadores y vuelo.",
                "",
                "<yellow>Clic para abrir"), false), pl -> {
            click(pl);
            openSettings(pl);
        });
        p.openInventory(m.getInventory());
        click(p);
    }

    // ------------------------------------------------------------------ cosméticos

    public void openCosmetics(Player p) {
        if (bedrock(p)) {
            BedrockForms.cosmetics(plugin, p);
            return;
        }
        Menu m = new Menu(4, Msg.raw("cosmetics-title")).fill(glass());
        List<Cosmetics.Trail> trails = Cosmetics.all();
        Cosmetics.Trail active = plugin.cosmetics().active(p);
        for (int i = 0; i < trails.size() && i < TRAIL_SLOTS.length; i++) {
            Cosmetics.Trail t = trails.get(i);
            boolean unlocked = plugin.cosmetics().unlocked(p, t);
            boolean using = t.equals(active);
            List<String> lore = new ArrayList<>();
            lore.add("<gray>Estela de partículas al caminar.");
            lore.add("");
            if (!unlocked) {
                lore.add("<red>Bloqueada: <gray>necesitas <white>" + t.rank());
                lore.add("<gray>Rangos en <color:#F4C430>/tienda");
            } else if (using) {
                lore.add("<green><bold>EN USO");
                lore.add("<yellow>Clic para quitarla");
            } else {
                lore.add("<yellow>Clic para usarla");
            }
            m.set(TRAIL_SLOTS[i], item(unlocked ? t.icon() : Material.GRAY_DYE, t.name(), lore, using), pl -> {
                chooseTrail(pl, t);
                openCosmetics(pl);
            });
        }
        m.set(31, item(Material.BARRIER, "<red><bold>Quitar estela", null, false), pl -> {
            chooseTrail(pl, null);
            openCosmetics(pl);
        });
        m.set(27, item(Material.ARROW, "<gray>Volver", null, false), pl -> {
            click(pl);
            openProfile(pl);
        });
        p.openInventory(m.getInventory());
    }

    /** Elige (o quita, si ya la usaba o es null) una estela. */
    public void chooseTrail(Player p, Cosmetics.Trail t) {
        if (t != null && !plugin.cosmetics().unlocked(p, t)) {
            Msg.send(p, "cosmetic-locked", "rank", t.rank());
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.6f, 1.0f);
            return;
        }
        if (t == null || t.equals(plugin.cosmetics().active(p))) {
            plugin.cosmetics().select(p, null);
            Msg.send(p, "cosmetic-removed");
        } else {
            plugin.cosmetics().select(p, t);
            Msg.send(p, "cosmetic-selected", "name", Msg.legacy(t.name()));
        }
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.6f, 1.4f);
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
