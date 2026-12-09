package com.minecaftnetwork.survival;

import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.geysermc.cumulus.form.CustomForm;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.floodgate.api.FloodgateApi;

import java.util.List;
import java.util.UUID;

/** Tienda con formularios nativos de Bedrock. Esta clase solo se carga si Floodgate está instalado. */
final class ShopForms {

    private ShopForms() {}

    static String legacy(String mini) {
        return LegacyComponentSerializer.legacySection().serialize(MiniMessage.miniMessage().deserialize(mini));
    }

    static boolean isBedrock(UUID id) {
        return FloodgateApi.getInstance().isFloodgatePlayer(id);
    }

    static void list(NetworkSurvival plugin, Shop shop, Player p) {
        List<Shop.Entry> entries = shop.entries();
        SimpleForm.Builder form = SimpleForm.builder()
                .title(legacy("<dark_green>Mercado · Minerales"))
                .content(legacy("<gray>Tu dinero: <gold>" + shop.money(shop.balance(p)) + "\n<gray>Toca un mineral para comprar o vender."));
        form.button(legacy("<dark_green>Vender todos mis minerales"));
        for (Shop.Entry e : entries) {
            form.button(legacy("<black>" + e.name()) + "\n" + legacy(
                    (e.buy() > 0 ? "<dark_gray>Compra " + shop.money(e.buy()) : "<dark_gray>-") + "  "
                            + (e.sell() > 0 ? "<dark_green>Vende " + shop.money(e.sell()) : "")));
        }
        form.validResultHandler(r -> Bukkit.getScheduler().runTask(plugin, () -> {
            int id = r.clickedButtonId();
            if (id == 0) {
                shop.sellAll(p);
                list(plugin, shop, p);
            } else if (id - 1 < entries.size()) {
                trade(plugin, shop, p, entries.get(id - 1));
            }
        }));
        FloodgateApi.getInstance().sendForm(p.getUniqueId(), form.build());
    }

    static void trade(NetworkSurvival plugin, Shop shop, Player p, Shop.Entry e) {
        int have = Shop.count(p, e.material());
        CustomForm form = CustomForm.builder()
                .title(legacy("<dark_green>" + e.name()))
                .label(legacy("<gray>Compra: <gold>" + (e.buy() > 0 ? shop.money(e.buy()) : "no se vende")
                        + "\n<gray>Vende: <green>" + (e.sell() > 0 ? shop.money(e.sell()) : "no se compra")
                        + "\n<gray>Tienes: <white>" + have + "\n<gray>Tu dinero: <gold>" + shop.money(shop.balance(p))))
                .dropdown(legacy("Qué quieres hacer"), "Vender", "Comprar")
                .slider(legacy("Cantidad"), 1, 64, 1, Math.max(1, Math.min(64, have)))
                .validResultHandler(r -> Bukkit.getScheduler().runTask(plugin, () -> {
                    int action = r.asDropdown(1);
                    int amount = (int) r.asSlider(2);
                    if (action == 0) {
                        shop.sell(p, e, amount, false);
                    } else {
                        shop.buy(p, e, amount);
                    }
                    list(plugin, shop, p);
                }))
                .build();
        FloodgateApi.getInstance().sendForm(p.getUniqueId(), form);
    }
}
