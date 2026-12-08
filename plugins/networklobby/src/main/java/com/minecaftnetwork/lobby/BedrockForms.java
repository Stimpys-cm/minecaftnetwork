package com.minecaftnetwork.lobby;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.geysermc.cumulus.form.CustomForm;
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

    /** Perfil: información en el texto y botones a cosméticos, ajustes y parkour. */
    static void profile(NetworkLobby plugin, Player p) {
        Menus menus = plugin.menus();
        String[] pk = menus.parkour(p);
        Cosmetics.Trail trail = plugin.cosmetics().active(p);
        String content = Msg.legacy("<gray>Rango: " + menus.rank(p)) + "\n"
                + Msg.legacy("<gray>Plataforma: <white>Bedrock") + "\n"
                + Msg.legacy("<gray>Tiempo jugado: <white>" + menus.playtime(p)) + "\n"
                + Msg.legacy("<gray>Parkour: <white>" + (pk == null ? "sin terminar" : pk[0] + " (#" + pk[1] + ")")) + "\n"
                + Msg.legacy("<gray>Estela: " + (trail == null ? "<white>ninguna" : trail.name())) + "\n"
                + Msg.legacy("<gray>En la network: <green>" + plugin.link().total() + " <gray>jugadores");
        SimpleForm form = SimpleForm.builder()
                .title(Msg.legacy("<color:#F4C430>" + p.getName()))
                .content(content)
                .button(Msg.legacy("<color:#7EB8D4>Cosméticos"), FormImage.Type.PATH, "textures/blocks/ender_chest_front")
                .button(Msg.legacy("<color:#F4C430>Ajustes"), FormImage.Type.PATH, "textures/items/comparator")
                .button(Msg.legacy("<color:#7B5EA7>Ir al parkour"), FormImage.Type.PATH, "textures/items/feather")
                .validResultHandler(response -> Bukkit.getScheduler().runTask(plugin, () -> {
                    switch (response.clickedButtonId()) {
                        case 0 -> cosmetics(plugin, p);
                        case 1 -> settings(plugin, p);
                        case 2 -> plugin.parkour().teleportToStart(p);
                        default -> { }
                    }
                }))
                .build();
        FloodgateApi.getInstance().sendForm(p.getUniqueId(), form);
    }

    /** Estelas: un botón por estela (en uso, disponible o bloqueada) y otro para quitarla. */
    static void cosmetics(NetworkLobby plugin, Player p) {
        List<Cosmetics.Trail> trails = Cosmetics.all();
        Cosmetics.Trail active = plugin.cosmetics().active(p);
        SimpleForm.Builder form = SimpleForm.builder()
                .title(Msg.legacy("<color:#7EB8D4>Cosméticos"))
                .content(Msg.legacy("<gray>Elige una estela de partículas. Los rangos desbloquean más en <yellow>/tienda"));
        for (Cosmetics.Trail t : trails) {
            String state = t.equals(active) ? "<green>EN USO"
                    : plugin.cosmetics().unlocked(p, t) ? "<gray>Toca para usarla" : "<red>Bloqueada: " + t.rank();
            form.button(Msg.legacy(t.name()) + "\n" + Msg.legacy(state));
        }
        form.button(Msg.legacy("<red>Quitar estela"));
        form.validResultHandler(response -> Bukkit.getScheduler().runTask(plugin, () -> {
            int id = response.clickedButtonId();
            if (id >= 0 && id < trails.size()) {
                plugin.menus().chooseTrail(p, trails.get(id));
            } else if (id == trails.size()) {
                plugin.menus().chooseTrail(p, null);
            }
        }));
        FloodgateApi.getInstance().sendForm(p.getUniqueId(), form.build());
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
