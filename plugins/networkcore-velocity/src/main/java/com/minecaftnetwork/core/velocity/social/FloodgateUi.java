package com.minecaftnetwork.core.velocity.social;

import com.minecaftnetwork.core.velocity.util.Text;
import com.velocitypowered.api.proxy.Player;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.geysermc.cumulus.form.CustomForm;
import org.geysermc.cumulus.form.ModalForm;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.floodgate.api.FloodgateApi;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/** Formularios de Bedrock con la API de Floodgate. Esta clase solo se carga si Floodgate está en el proxy. */
public final class FloodgateUi implements BedrockUi {

    private static String t(String mini) {
        return LegacyComponentSerializer.legacySection().serialize(Text.MM.deserialize(mini));
    }

    @Override
    public boolean isBedrock(Player p) {
        return FloodgateApi.getInstance().isFloodgatePlayer(p.getUniqueId());
    }

    @Override
    public void confirm(Player p, String title, String content, String yes, String no, Runnable onYes, Runnable onNo) {
        FloodgateApi.getInstance().sendForm(p.getUniqueId(), ModalForm.builder()
                .title(t(title))
                .content(t(content))
                .button1(t(yes))
                .button2(t(no))
                .validResultHandler(r -> {
                    if (r.clickedFirst()) {
                        onYes.run();
                    } else if (onNo != null) {
                        onNo.run();
                    }
                })
                .build());
    }

    @Override
    public void menu(Player p, String title, String content, List<String> buttons, IntConsumer onClick) {
        SimpleForm.Builder b = SimpleForm.builder().title(t(title)).content(t(content));
        for (String button : buttons) {
            b.button(t(button));
        }
        b.validResultHandler(r -> onClick.accept(r.clickedButtonId()));
        FloodgateApi.getInstance().sendForm(p.getUniqueId(), b.build());
    }

    @Override
    public void input(Player p, String title, String label, String placeholder, Consumer<String> onText) {
        FloodgateApi.getInstance().sendForm(p.getUniqueId(), CustomForm.builder()
                .title(t(title))
                .input(t(label), placeholder)
                .validResultHandler(r -> {
                    String v = r.asInput(0);
                    if (v != null && !v.isBlank()) {
                        onText.accept(v.trim());
                    }
                })
                .build());
    }

    @Override
    public void dropdown(Player p, String title, String label, List<String> options, IntConsumer onPick) {
        if (options.isEmpty()) {
            return;
        }
        FloodgateApi.getInstance().sendForm(p.getUniqueId(), CustomForm.builder()
                .title(t(title))
                .dropdown(t(label), options)
                .validResultHandler(r -> onPick.accept(r.asDropdown(0)))
                .build());
    }
}
