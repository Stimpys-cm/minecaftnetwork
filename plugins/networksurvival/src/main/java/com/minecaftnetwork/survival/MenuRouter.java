package com.minecaftnetwork.survival;

import java.util.function.BiConsumer;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Decide cómo se muestra un menú: formulario nativo para Bedrock, cofre para Java.
 * Si no se puede saber (Floodgate no está) o el formulario falla, se usa el cofre, que Bedrock también ve con Geyser.
 * Genérico y sin Bukkit para poder probarlo sin servidor.
 */
final class MenuRouter<P, M> {

    enum Kind { CHEST, FORM }

    private final Predicate<P> bedrock;
    private final BiConsumer<P, M> chest;
    private final BiConsumer<P, M> form;
    private final Logger log;

    MenuRouter(Predicate<P> bedrock, BiConsumer<P, M> chest, BiConsumer<P, M> form, Logger log) {
        this.bedrock = bedrock;
        this.chest = chest;
        this.form = form;
        this.log = log;
    }

    Kind kindFor(P player) {
        try {
            return bedrock.test(player) ? Kind.FORM : Kind.CHEST;
        } catch (RuntimeException | LinkageError e) {
            return Kind.CHEST;
        }
    }

    /** @return cómo se mostró al final */
    Kind open(P player, M menu) {
        if (kindFor(player) == Kind.FORM) {
            try {
                form.accept(player, menu);
                return Kind.FORM;
            } catch (RuntimeException | LinkageError e) {
                log.log(Level.WARNING, "No se pudo mandar el formulario de Bedrock; se abre el cofre.", e);
            }
        }
        chest.accept(player, menu);
        return Kind.CHEST;
    }
}
