package com.minecaftnetwork.lobby;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.cumulus.util.FormImage;
import org.geysermc.floodgate.api.FloodgateApi;

import java.util.List;
import java.util.UUID;

/**
 * Menús nativos de Bedrock (formularios) mediante Floodgate.
 * Esta clase solo se carga si Floodgate está instalado.
 */
final class BedrockForms {

    private BedrockForms() {}

    static boolean isBedrock(UUID uuid) {
        return FloodgateApi.getInstance().isFloodgatePlayer(uuid);
    }

    static void selector(NetworkLobby plugin, Player p, List<Mode> modes) {
        SimpleForm.Builder form = SimpleForm.builder()
                .title(Msg.legacy(plugin.getConfig().getString("selector.title", "Selector")))
                .content(Msg.legacy("<gray>Elige un modo de juego"));
        for (Mode m : modes) {
            String text = Msg.legacy(m.name()) + "\n" + Msg.legacy(Msg.raw("players"),
                    "count", String.valueOf(plugin.link().count(m.server())));
            if (m.bedrockImage() == null || m.bedrockImage().isBlank()) {
                form.button(text);
            } else {
                form.button(text, FormImage.Type.PATH, m.bedrockImage());
            }
        }
        form.validResultHandler(response -> {
            int id = response.clickedButtonId();
            if (id >= 0 && id < modes.size()) {
                Bukkit.getScheduler().runTask(plugin, () -> plugin.join(p, modes.get(id)));
            }
        });
        FloodgateApi.getInstance().sendForm(p.getUniqueId(), form.build());
    }
}
