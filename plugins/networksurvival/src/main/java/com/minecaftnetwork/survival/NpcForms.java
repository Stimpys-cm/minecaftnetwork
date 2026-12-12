package com.minecaftnetwork.survival;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.floodgate.api.FloodgateApi;

import java.util.List;

/** Menú de un aldeano con formulario nativo de Bedrock. Solo se carga si Floodgate está instalado. */
final class NpcForms {

    private NpcForms() {}

    static void open(NetworkSurvival plugin, Player p, String name, List<String> text, List<NpcMenu.Option> opts) {
        StringBuilder content = new StringBuilder();
        for (String t : text) {
            content.append(ShopForms.legacy("<gray>" + t)).append('\n');
        }
        content.append('\n').append(ShopForms.legacy("<gray>Tu dinero: <gold>" + plugin.shop().money(plugin.shop().balance(p))));
        SimpleForm.Builder form = SimpleForm.builder()
                .title(ShopForms.legacy(Botanic.MM.stripTags(name)))
                .content(content.toString());
        for (NpcMenu.Option o : opts) {
            String desc = o.description().isEmpty() ? "" : "\n" + ShopForms.legacy("<dark_gray>" + Botanic.MM.stripTags(o.description().getFirst()));
            form.button(ShopForms.legacy("<black>" + Botanic.MM.stripTags(o.name())) + desc);
        }
        form.button(ShopForms.legacy("<dark_red>Cerrar"));
        form.validResultHandler(r -> Bukkit.getScheduler().runTask(plugin, () -> {
            int i = r.clickedButtonId();
            if (i >= 0 && i < opts.size()) {
                p.performCommand(opts.get(i).command());
            }
        }));
        FloodgateApi.getInstance().sendForm(p.getUniqueId(), form.build());
    }
}
