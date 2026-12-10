package com.minecaftnetwork.survival;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.floodgate.api.FloodgateApi;

import java.util.List;

/** Cajas con formularios de Bedrock. Solo se carga si Floodgate está instalado. */
final class CrateForms {

    private CrateForms() {}

    static void list(NetworkSurvival plugin, Crates crates, Player p) {
        List<Crates.Crate> all = crates.all();
        SimpleForm.Builder f = SimpleForm.builder().title(ShopForms.legacy("<dark_green>Cajas"))
                .content(ShopForms.legacy("<gray>Llaves: racha de 7 días con /diario, todas las misiones del día y eventos."));
        for (Crates.Crate c : all) {
            StringBuilder odds = new StringBuilder();
            for (Crates.Prize pr : c.prizes()) {
                if (odds.length() > 0) {
                    odds.append(", ");
                }
                odds.append(pr.name());
            }
            f.button(ShopForms.legacy(c.name() + " <dark_gray>(" + crates.keys(p.getUniqueId(), c.id()) + " llaves)")
                    + "\n" + ShopForms.legacy("<dark_gray>" + (odds.length() > 60 ? odds.substring(0, 57) + "..." : odds)));
        }
        f.validResultHandler(r -> Bukkit.getScheduler().runTask(plugin, () -> {
            int id = r.clickedButtonId();
            if (id < all.size()) {
                crates.open(p, all.get(id).id());
            }
        }));
        FloodgateApi.getInstance().sendForm(p.getUniqueId(), f.build());
    }
}
