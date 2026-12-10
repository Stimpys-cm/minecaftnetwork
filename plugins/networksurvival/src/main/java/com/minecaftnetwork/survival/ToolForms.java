package com.minecaftnetwork.survival;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.floodgate.api.FloodgateApi;

import java.util.List;

/** /herramientas con formulario nativo de Bedrock. Solo se carga si Floodgate está instalado. */
final class ToolForms {

    private ToolForms() {}

    static void list(NetworkSurvival plugin, Tools tools, Player p) {
        List<String> ids = tools.available();
        SimpleForm.Builder form = SimpleForm.builder()
                .title(ShopForms.legacy("<dark_green>Herramientas Botanic"))
                .content(ShopForms.legacy("<gray>Tu dinero: <gold>" + plugin.shop().money(plugin.shop().balance(p))
                        + "\n<gray>Toca una herramienta para comprarla. En el pueblo y la mina pública funcionan como normales."));
        for (String id : ids) {
            List<String> d = tools.description(id);
            form.button(ShopForms.legacy("<black>" + Botanic.MM.stripTags(tools.name(id)) + " · <dark_green>"
                    + plugin.shop().money(tools.price(id))) + (d.isEmpty() ? "" : "\n" + ShopForms.legacy("<dark_gray>" + d.getFirst())));
        }
        form.validResultHandler(r -> Bukkit.getScheduler().runTask(plugin, () -> {
            int i = r.clickedButtonId();
            if (i >= 0 && i < ids.size()) {
                tools.buy(p, ids.get(i));
            }
        }));
        FloodgateApi.getInstance().sendForm(p.getUniqueId(), form.build());
    }
}
