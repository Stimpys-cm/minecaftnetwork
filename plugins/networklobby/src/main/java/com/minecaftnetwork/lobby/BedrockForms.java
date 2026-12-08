package com.minecaftnetwork.lobby;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.geysermc.cumulus.form.CustomForm;
import org.geysermc.cumulus.form.ModalForm;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.cumulus.util.FormImage;
import org.geysermc.floodgate.api.FloodgateApi;

import java.util.List;
import java.util.UUID;

/**
 * Menús nativos de Bedrock (formularios) mediante Floodgate.
 * Esta clase solo se carga si Floodgate está instalado.
 */
final class BedrockForms {

    private BedrockForms() {}

    static boolean isBedrock(UUID uuid) {
        return FloodgateApi.getInstance().isFloodgatePlayer(uuid);
    }

    static void selector(NetworkLobby plugin, Player p, List<Mode> modes) {
        SimpleForm.Builder form = SimpleForm.builder()
                .title(Msg.legacy(plugin.getConfig().getString("selector.title", "Selector")))
                .content(Msg.legacy("<gray>Elige un modo de juego"));
        for (Mode m : modes) {
            String text = Msg.legacy(m.name()) + "\n" + Msg.legacy(Msg.raw("players"),
                    "count", String.valueOf(plugin.link().count(m.server())));
            if (m.bedrockImage() == null || m.bedrockImage().isBlank()) {
                form.button(text);
            } else {
                form.button(text, FormImage.Type.PATH, m.bedrockImage());
            }
        }
        form.validResultHandler(response -> {
            int id = response.clickedButtonId();
            if (id >= 0 && id < modes.size()) {
                Bukkit.getScheduler().runTask(plugin, () -> plugin.join(p, modes.get(id)));
            }
        });
        FloodgateApi.getInstance().sendForm(p.getUniqueId(), form.build());
    }

    /** Perfil: información en el texto y botones a recompensa, cosméticos, ajustes, parkour, amigos y party. */
    static void profile(NetworkLobby plugin, Player p) {
        Menus menus = plugin.menus();
        PlayerPrefs.Prefs pr = plugin.prefs().get(p.getUniqueId());
        String[] pk = menus.parkour(p);
        String content = Msg.legacy("<gray>Rango: " + menus.rank(p)) + "\n"
                + Msg.legacy("<gray>Plataforma: <white>Bedrock") + "\n"
                + Msg.legacy("<gray>Tiempo jugado: <white>" + menus.playtime(p)) + "\n"
                + Msg.legacy("<gray>Pétalos: <light_purple>" + pr.petals) + "\n"
                + Msg.legacy("<gray>Racha diaria: <white>" + plugin.rewards().currentStreak(pr) + " <gray>(mejor " + pr.bestStreak + ")") + "\n"
                + Msg.legacy("<gray>Recompensa: " + menus.rewardState(p)) + "\n"
                + Msg.legacy("<gray>Parkour: <white>" + (pk == null ? "sin terminar" : pk[0] + " (#" + pk[1] + ")")) + "\n"
                + Msg.legacy("<gray>PvP del lobby: <white>" + pr.pvpKills + " bajas / " + pr.pvpDeaths + " muertes") + "\n"
                + Msg.legacy("<gray>En la network: <green>" + plugin.link().total() + " <gray>jugadores");
        SimpleForm form = SimpleForm.builder()
                .title(Msg.legacy("<color:#F4C430>" + p.getName()))
                .content(content)
                .button(Msg.legacy("<color:#F4C430>Recompensa diaria") + "\n" + Msg.legacy(menus.rewardState(p)),
                        FormImage.Type.PATH, "textures/items/minecart_chest")
                .button(Msg.legacy("<color:#7EB8D4>Cosméticos"), FormImage.Type.PATH, "textures/blocks/ender_chest_front")
                .button(Msg.legacy("<color:#F4C430>Ajustes"), FormImage.Type.PATH, "textures/items/comparator")
                .button(Msg.legacy("<color:#7B5EA7>Ir al parkour"), FormImage.Type.PATH, "textures/items/feather")
                .button(Msg.legacy("<color:#4A8B5C>Amigos"), FormImage.Type.PATH, "textures/items/book_writable")
                .button(Msg.legacy("<color:#FF6B8B>Party"), FormImage.Type.PATH, "textures/items/cake")
                .validResultHandler(response -> Bukkit.getScheduler().runTask(plugin, () -> {
                    switch (response.clickedButtonId()) {
                        case 0 -> plugin.rewards().claim(p);
                        case 1 -> cosmetics(plugin, p);
                        case 2 -> settings(plugin, p);
                        case 3 -> plugin.parkour().teleportToStart(p);
                        case 4 -> plugin.link().social(p, "friends");
                        case 5 -> plugin.link().social(p, "party");
                        default -> { }
                    }
                }))
                .build();
        FloodgateApi.getInstance().sendForm(p.getUniqueId(), form);
    }

    /** Categorías de cosméticos. */
    static void cosmetics(NetworkLobby plugin, Player p) {
        Cosmetics.Category[] cats = Cosmetics.Category.values();
        SimpleForm.Builder form = SimpleForm.builder()
                .title(Msg.legacy("<color:#7EB8D4>Cosméticos"))
                .content(Msg.legacy("<gray>Pétalos: <light_purple>" + plugin.prefs().get(p.getUniqueId()).petals
                        + "\n<gray>Gánalos con la recompensa diaria. Los rangos tienen todo en <yellow>/tienda"));
        for (Cosmetics.Category c : cats) {
            Cosmetics.Item active = plugin.cosmetics().active(p, c);
            form.button(Msg.legacy(c.color + c.title) + "\n" + Msg.legacy(active == null ? "<gray>ninguno" : "<gray>En uso: " + active.name()));
        }
        form.validResultHandler(response -> Bukkit.getScheduler().runTask(plugin, () -> {
            int id = response.clickedButtonId();
            if (id >= 0 && id < cats.length) {
                category(plugin, p, cats[id]);
            }
        }));
        FloodgateApi.getInstance().sendForm(p.getUniqueId(), form.build());
    }

    /** Un botón por cosmético (en uso, disponible, a la venta o bloqueado) y otro para quitar. */
    static void category(NetworkLobby plugin, Player p, Cosmetics.Category c) {
        List<Cosmetics.Item> items = Cosmetics.all(c);
        Cosmetics.Item active = plugin.cosmetics().active(p, c);
        SimpleForm.Builder form = SimpleForm.builder()
                .title(Msg.legacy(c.color + c.title))
                .content(Msg.legacy("<gray>Pétalos: <light_purple>" + plugin.prefs().get(p.getUniqueId()).petals));
        for (Cosmetics.Item it : items) {
            long price = plugin.cosmetics().price(it);
            String state = it.equals(active) ? "<green>EN USO"
                    : plugin.cosmetics().unlocked(p, it) ? "<gray>Toca para usarlo"
                    : price > 0 ? "<light_purple>" + price + " pétalos <gray>o " + it.tier()
                    : "<red>Solo " + it.tier();
            form.button(Msg.legacy(it.name()) + "\n" + Msg.legacy(state));
        }
        form.button(Msg.legacy("<red>Quitar"));
        form.validResultHandler(response -> Bukkit.getScheduler().runTask(plugin, () -> {
            int id = response.clickedButtonId();
            if (id >= 0 && id < items.size()) {
                plugin.menus().choose(p, items.get(id));
            } else if (id == items.size()) {
                plugin.menus().remove(p, c);
            }
        }));
        FloodgateApi.getInstance().sendForm(p.getUniqueId(), form.build());
    }

    static void confirmBuy(NetworkLobby plugin, Player p, Cosmetics.Item it) {
        long price = plugin.cosmetics().price(it);
        ModalForm form = ModalForm.builder()
                .title(Msg.legacy("<color:#F4C430>Comprar"))
                .content(Msg.legacy(it.name()) + "\n" + Msg.legacy("<gray>" + it.description()) + "\n\n"
                        + Msg.legacy("<gray>Precio: <light_purple>" + price + " pétalos") + "\n"
                        + Msg.legacy("<gray>Tienes: <white>" + plugin.prefs().get(p.getUniqueId()).petals))
                .button1(Msg.legacy("<green>Comprar"))
                .button2(Msg.legacy("<red>Cancelar"))
                .validResultHandler(response -> Bukkit.getScheduler().runTask(plugin, () -> {
                    if (response.clickedFirst()) {
                        plugin.menus().buy(p, it);
                    }
                }))
                .build();
        FloodgateApi.getInstance().sendForm(p.getUniqueId(), form);
    }

    /** Ajustes con interruptores nativos de Bedrock. */
    static void settings(NetworkLobby plugin, Player p) {
        PlayerPrefs.Prefs prefs = plugin.prefs().get(p.getUniqueId());
        boolean canFly = p.hasPermission("networklobby.fly");
        CustomForm.Builder form = CustomForm.builder()
                .title(Msg.legacy("<color:#F4C430>Ajustes"))
                .toggle(Msg.legacy("Velocidad"), prefs.speed)
                .toggle(Msg.legacy("Doble salto"), prefs.doubleJump)
                .toggle(Msg.legacy("Ver a los demás jugadores"), !plugin.hotbar().isHiding(p));
        if (canFly) {
            form.toggle(Msg.legacy("Vuelo"), plugin.isFlying(p));
        }
        form.validResultHandler(response -> Bukkit.getScheduler().runTask(plugin, () -> {
            boolean speed = response.asToggle(0);
            boolean jump = response.asToggle(1);
            boolean visible = response.asToggle(2);
            PlayerPrefs.Prefs now = plugin.prefs().get(p.getUniqueId());
            if (speed != now.speed) {
                plugin.menus().setSpeed(p, speed);
            }
            if (jump != now.doubleJump) {
                plugin.menus().setDoubleJump(p, jump);
            }
            if (visible == plugin.hotbar().isHiding(p)) {
                plugin.hotbar().toggleVisibility(p);
            }
            if (canFly && response.asToggle(3) != plugin.isFlying(p)) {
                Msg.send(p, plugin.toggleFly(p) ? "fly-on" : "fly-off");
            }
        }));
        FloodgateApi.getInstance().sendForm(p.getUniqueId(), form.build());
    }
}
