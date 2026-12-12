package com.minecaftnetwork.survival;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.floodgate.api.FloodgateApi;

import java.util.List;
import java.util.Map;

/** Misiones, recompensa diaria y rankings con formularios de Bedrock. Solo se carga si Floodgate está instalado. */
final class FunForms {

    private FunForms() {}

    private static String legacy(String mini) {
        return ShopForms.legacy(mini);
    }

    static void missions(NetworkSurvival plugin, Fun fun, Player p) {
        List<Fun.Mission> ms = fun.missions(p);
        PlayerStore.Data d = fun.data(p);
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < ms.size(); i++) {
            Fun.Mission m = ms.get(i);
            text.append(d.done.get(i) ? "<green>✔ " : "<yellow>• ").append(m.name()).append("\n")
                    .append(Fun.bar(d.progress.get(i), m.amount())).append(" <white>").append(d.progress.get(i)).append("/")
                    .append(m.amount()).append(" <gray>· <gold>").append(plugin.shop().money(m.reward())).append("\n\n");
        }
        Fun.Mission vm = fun.vocationMission(p);
        if (vm != null) {
            int[] st = fun.vocationState(p, vm);
            text.append(st[1] == 1 ? "<green>✔ " : "<gold>★ ").append("Vocación: ").append(vm.name()).append("\n")
                    .append(Fun.bar(st[0], vm.amount())).append(" <white>").append(st[0]).append("/").append(vm.amount())
                    .append(" <gray>· <gold>").append(plugin.shop().money(vm.reward())).append(" <gray>+ polvo\n\n");
        }
        text.append("<gray>Completadas en total: <white>").append(d.missionsDone);
        boolean can = fun.canClaimDaily(p);
        SimpleForm form = SimpleForm.builder()
                .title(legacy("<dark_green>Misiones de hoy"))
                .content(legacy(text.toString()))
                .button(legacy(can ? "<dark_green>Cobrar recompensa diaria\n<dark_gray>" + fun.rewardText(fun.nextStreak(d))
                        : "<dark_gray>Recompensa diaria cobrada\nRacha: " + d.streak + " día(s)"))
                .button(legacy("<black>Rankings"))
                .validResultHandler(r -> Bukkit.getScheduler().runTask(plugin, () -> {
                    if (r.clickedButtonId() == 0) {
                        if (fun.canClaimDaily(p)) {
                            fun.claimDaily(p);
                        }
                        missions(plugin, fun, p);
                    } else {
                        tops(plugin, fun, p);
                    }
                }))
                .build();
        FloodgateApi.getInstance().sendForm(p.getUniqueId(), form);
    }

    static void tops(NetworkSurvival plugin, Fun fun, Player p) {
        SimpleForm.Builder form = SimpleForm.builder().title(legacy("<gold>Rankings")).content(legacy("<gray>Elige uno"));
        for (Fun.Top t : fun.tops()) {
            form.button(legacy("<black>" + t.title()));
        }
        form.validResultHandler(r -> Bukkit.getScheduler().runTask(plugin, () -> {
            Fun.Top t = fun.tops().get(r.clickedButtonId());
            StringBuilder s = new StringBuilder();
            List<Map.Entry<String, Integer>> list = fun.ranking(t, 10);
            if (list.isEmpty()) {
                s.append("<gray>Todavía nadie.");
            }
            for (int i = 0; i < list.size(); i++) {
                s.append("<yellow>").append(i + 1).append(". <white>").append(list.get(i).getKey())
                        .append(" <gray>· ").append(list.get(i).getValue()).append("\n");
            }
            SimpleForm f = SimpleForm.builder().title(legacy("<gold>" + t.title())).content(legacy(s.toString()))
                    .button(legacy("<black>Volver"))
                    .validResultHandler(x -> Bukkit.getScheduler().runTask(plugin, () -> tops(plugin, fun, p)))
                    .build();
            FloodgateApi.getInstance().sendForm(p.getUniqueId(), f);
        }));
        FloodgateApi.getInstance().sendForm(p.getUniqueId(), form.build());
    }
}
