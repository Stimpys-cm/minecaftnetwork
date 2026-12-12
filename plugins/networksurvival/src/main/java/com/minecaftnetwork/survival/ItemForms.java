package com.minecaftnetwork.survival;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.geysermc.cumulus.form.ModalForm;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.floodgate.api.FloodgateApi;

import java.util.List;

/** /mejorar y /accesorios con formularios de Bedrock. Solo se carga si Floodgate está instalado. */
final class ItemForms {

    private ItemForms() {}

    private static String legacy(String mini) {
        return ShopForms.legacy(mini);
    }

    static void confirm(NetworkSurvival plugin, Player p, String tool, String what, String cost, Runnable yes) {
        ModalForm f = ModalForm.builder()
                .title(legacy("<dark_green>Mejorar"))
                .content(legacy("<white>" + tool + "\n<gray>" + what + "\n\n<gray>Cuesta: <gold>" + cost))
                .button1(legacy("<dark_green>Mejorar"))
                .button2(legacy("Cancelar"))
                .validResultHandler(r -> Bukkit.getScheduler().runTask(plugin, () -> {
                    if (r.clickedFirst()) {
                        yes.run();
                    }
                }))
                .build();
        FloodgateApi.getInstance().sendForm(p.getUniqueId(), f);
    }

    static void accessories(NetworkSurvival plugin, Items items, Player p) {
        List<String> ids = items.accessoryIds();
        StringBuilder content = new StringBuilder("<gray>Se fabrican con esencias y dinero. Se usan puestos en las ranuras de /accesorios.\n<gray>Tus esencias: ");
        for (String e : Items.ESSENCES) {
            content.append("\n<white>").append(Botanic.MM.stripTags(items.essenceName(e))).append(": ").append(items.count(p, e));
        }
        SimpleForm.Builder form = SimpleForm.builder()
                .title(legacy("<dark_green>Accesorios Botanic"))
                .content(legacy(content.toString()));
        for (String id : ids) {
            form.button(legacy("<black>" + Botanic.MM.stripTags(items.accessoryName(id))) + "\n"
                    + legacy("<dark_gray>" + Botanic.MM.stripTags(items.accessoryCost(p, id))));
        }
        form.validResultHandler(r -> Bukkit.getScheduler().runTask(plugin, () -> {
            int i = r.clickedButtonId();
            if (i >= 0 && i < ids.size()) {
                items.craftAccessory(p, ids.get(i));
            }
        }));
        FloodgateApi.getInstance().sendForm(p.getUniqueId(), form.build());
    }
}
