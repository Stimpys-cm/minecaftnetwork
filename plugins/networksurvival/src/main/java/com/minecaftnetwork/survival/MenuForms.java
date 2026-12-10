package com.minecaftnetwork.survival;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.floodgate.api.FloodgateApi;

import java.util.List;

/** /menu con formulario nativo de Bedrock. Solo se carga si Floodgate está instalado. */
final class MenuForms {

    private MenuForms() {}

    static void list(NetworkSurvival plugin, MainMenu menu, Player p) {
        List<MainMenu.Button> buttons = menu.buttons();
        SimpleForm.Builder form = SimpleForm.builder()
                .title(ShopForms.legacy("<dark_green>Botanic Survival"))
                .content(ShopForms.legacy("<gray>Dinero: <gold>" + plugin.shop().money(plugin.shop().balance(p)) + "\n<gray>Elige a dónde ir."));
        for (MainMenu.Button b : buttons) {
            form.button(ShopForms.legacy("<black>" + Botanic.MM.stripTags(b.name()))
                    + (b.description().isEmpty() ? "" : "\n" + ShopForms.legacy("<dark_gray>" + Botanic.MM.stripTags(b.description().split("\\|")[0]))));
        }
        form.validResultHandler(r -> Bukkit.getScheduler().runTask(plugin, () -> {
            int i = r.clickedButtonId();
            if (i >= 0 && i < buttons.size()) {
                if (!plugin.spawnRules().deny(p, buttons.get(i).command())) {
                    p.performCommand(buttons.get(i).command());
                }
            }
        }));
        FloodgateApi.getInstance().sendForm(p.getUniqueId(), form.build());
    }
}
