package com.minecaftnetwork.survival;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.geysermc.cumulus.form.CustomForm;
import org.geysermc.floodgate.api.FloodgateApi;

/** Banco con formulario de Bedrock. Solo se carga si Floodgate está instalado. */
final class BankForms {

    private BankForms() {}

    static void open(NetworkSurvival plugin, Bank bank, Player p, double balance) {
        CustomForm form = CustomForm.builder()
                .title(ShopForms.legacy("<dark_green>Banco"))
                .label(ShopForms.legacy("<gray>En el banco: <white>" + plugin.shop().money(balance)
                        + "\n<gray>En el bolsillo: <white>" + plugin.shop().money(plugin.shop().balance(p))))
                .dropdown("Operación", "Depositar", "Retirar")
                .input("Cantidad (o \"todo\")", "100")
                .validResultHandler(r -> Bukkit.getScheduler().runTask(plugin, () -> {
                    int op = r.asDropdown(1);
                    String amount = r.asInput(2);
                    if (amount == null || amount.isBlank()) {
                        return;
                    }
                    if (op == 0) {
                        bank.deposit(p, amount.trim());
                    } else {
                        bank.withdraw(p, amount.trim());
                    }
                }))
                .build();
        FloodgateApi.getInstance().sendForm(p.getUniqueId(), form);
    }
}
