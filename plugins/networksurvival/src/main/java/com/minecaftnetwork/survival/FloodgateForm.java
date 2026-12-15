package com.minecaftnetwork.survival;

import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.floodgate.api.FloodgateApi;

/** Versión Bedrock de un {@link Menu}: formulario nativo. Solo se carga si Floodgate está instalado. */
final class FloodgateForm {

    private FloodgateForm() {}

    static void show(NetworkSurvival plugin, Player p, Menu menu) {
        StringBuilder content = new StringBuilder();
        for (String t : menu.text(p)) {
            content.append(ShopForms.legacy("<gray>" + t)).append('\n');
        }
        List<Menu.Button> buttons = menu.buttons(p);
        SimpleForm.Builder form = SimpleForm.builder()
                .title(ShopForms.legacy(Botanic.MM.stripTags(menu.title())))
                .content(content.toString());
        for (Menu.Button b : buttons) {
            String desc = b.description().isEmpty() ? ""
                    : "\n" + ShopForms.legacy("<dark_gray>" + Botanic.MM.stripTags(b.description().getFirst()));
            form.button(ShopForms.legacy("<black>" + Botanic.MM.stripTags(b.label())) + desc);
        }
        form.button(ShopForms.legacy("<dark_red>Cerrar"));
        // la respuesta llega fuera del main thread: la acción se ejecuta en el siguiente tick
        form.validResultHandler(r -> Bukkit.getScheduler().runTask(plugin, () -> {
            int i = r.clickedButtonId();
            if (i >= 0 && i < buttons.size()) {
                buttons.get(i).action().accept(p);
            }
        }));
        FloodgateApi.getInstance().sendForm(p.getUniqueId(), form.build());
    }
}
