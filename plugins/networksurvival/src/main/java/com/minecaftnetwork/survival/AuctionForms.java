package com.minecaftnetwork.survival;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.geysermc.cumulus.form.ModalForm;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.floodgate.api.FloodgateApi;

import java.util.List;

/** Subastas con formularios de Bedrock. Solo se carga si Floodgate está instalado. */
final class AuctionForms {

    private AuctionForms() {}

    private static String legacy(String s) {
        return ShopForms.legacy(s);
    }

    static void list(NetworkSurvival plugin, Auctions a, Player p) {
        List<Auctions.Listing> all = a.active().stream().filter(x -> !x.seller.equals(p.getUniqueId())).limit(60).toList();
        SimpleForm.Builder f = SimpleForm.builder().title(legacy("<dark_purple>Subastas"))
                .content(legacy("<gray>Tu dinero: <gold>" + plugin.shop().money(plugin.shop().balance(p))
                        + "\n<gray>Para vender: ten el objeto en la mano y escribe <yellow>/subasta vender precio"));
        f.button(legacy("<dark_purple>Mis ventas y por recoger"));
        for (Auctions.Listing x : all) {
            f.button(legacy("<black>" + Auctions.name(x.item)) + "\n" + legacy("<dark_green>" + plugin.shop().money(x.price)
                    + " <dark_gray>· " + x.sellerName));
        }
        f.validResultHandler(r -> Bukkit.getScheduler().runTask(plugin, () -> {
            int id = r.clickedButtonId();
            if (id == 0) {
                mine(plugin, a, p);
            } else if (id - 1 < all.size()) {
                confirm(plugin, a, p, all.get(id - 1));
            }
        }));
        FloodgateApi.getInstance().sendForm(p.getUniqueId(), f.build());
    }

    static void confirm(NetworkSurvival plugin, Auctions a, Player p, Auctions.Listing x) {
        ModalForm f = ModalForm.builder().title(legacy("<dark_purple>¿Comprar?"))
                .content(legacy("<white>" + Auctions.name(x.item) + "\n<gray>Precio: <gold>" + plugin.shop().money(x.price)
                        + "\n<gray>Vendedor: <white>" + x.sellerName + "\n<gray>Termina en: <white>" + a.timeLeft(x)))
                .button1(legacy("<dark_green>Comprar"))
                .button2(legacy("Cancelar"))
                .validResultHandler(r -> Bukkit.getScheduler().runTask(plugin, () -> {
                    if (r.clickedFirst()) {
                        a.buy(p, x.id);
                    }
                    list(plugin, a, p);
                }))
                .build();
        FloodgateApi.getInstance().sendForm(p.getUniqueId(), f);
    }

    static void mine(NetworkSurvival plugin, Auctions a, Player p) {
        List<Auctions.Listing> own = a.of(p.getUniqueId());
        int n = a.claims(p.getUniqueId()).size();
        SimpleForm.Builder f = SimpleForm.builder().title(legacy("<dark_purple>Mis subastas"))
                .content(legacy("<gray>Toca una venta para quitarla."));
        f.button(legacy(n > 0 ? "<dark_green>Recoger " + n + " objeto(s)" : "<dark_gray>Nada por recoger"));
        for (Auctions.Listing x : own) {
            f.button(legacy("<black>" + Auctions.name(x.item)) + "\n" + legacy("<dark_gray>" + plugin.shop().money(x.price)
                    + " · " + a.timeLeft(x)));
        }
        f.validResultHandler(r -> Bukkit.getScheduler().runTask(plugin, () -> {
            int id = r.clickedButtonId();
            if (id == 0) {
                a.collect(p);
            } else if (id - 1 < own.size()) {
                a.cancel(p, own.get(id - 1).id);
            }
            mine(plugin, a, p);
        }));
        FloodgateApi.getInstance().sendForm(p.getUniqueId(), f.build());
    }
}
