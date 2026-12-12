package com.minecaftnetwork.survival;

import java.util.List;
import java.util.function.Consumer;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/**
 * Menú que se escribe una vez y se ve en las dos versiones: {@link ChestMenu} en Java y {@link FloodgateForm} en
 * Bedrock (T0.5). Se abre con {@code plugin.menus().open(jugador, menu)}. Textos en MiniMessage.
 */
abstract class Menu {

    /** Un botón: en Java es un ítem del cofre; en Bedrock, un botón del formulario. */
    record Button(String label, Material icon, List<String> description, Consumer<Player> action) {}

    abstract String title();

    /** Líneas de explicación (libro arriba en Java, texto del formulario en Bedrock). */
    List<String> text(Player viewer) {
        return List.of();
    }

    /** Hasta 7 botones. */
    abstract List<Button> buttons(Player viewer);
}
