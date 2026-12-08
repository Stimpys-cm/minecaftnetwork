package com.minecaftnetwork.core.velocity.social;

import com.velocitypowered.api.proxy.Player;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/** Formularios nativos de Bedrock (los implementa FloodgateUi si Floodgate está en el proxy). */
public interface BedrockUi {

    BedrockUi NONE = new BedrockUi() {
        @Override
        public boolean isBedrock(Player p) {
            return false;
        }

        @Override
        public void confirm(Player p, String title, String content, String yes, String no, Runnable onYes, Runnable onNo) {
        }

        @Override
        public void menu(Player p, String title, String content, List<String> buttons, IntConsumer onClick) {
        }

        @Override
        public void input(Player p, String title, String label, String placeholder, Consumer<String> onText) {
        }

        @Override
        public void dropdown(Player p, String title, String label, List<String> options, IntConsumer onPick) {
        }
    };

    boolean isBedrock(Player p);

    /** Textos con MiniMessage; se convierten a colores de Bedrock. */
    void confirm(Player p, String title, String content, String yes, String no, Runnable onYes, Runnable onNo);

    void menu(Player p, String title, String content, List<String> buttons, IntConsumer onClick);

    void input(Player p, String title, String label, String placeholder, Consumer<String> onText);

    void dropdown(Player p, String title, String label, List<String> options, IntConsumer onPick);
}
