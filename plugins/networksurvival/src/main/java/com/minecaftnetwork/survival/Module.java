package com.minecaftnetwork.survival;

/**
 * Parte del plugin que se puede recargar sola con {@code /ns reload <nombre>}.
 * {@code enable} y {@code disable} son opcionales: las partes antiguas solo saben recargarse.
 */
interface Module {

    /** Nombre corto en español para el comando (sin espacios, en minúsculas). */
    String name();

    default void enable() {}

    default void disable() {}

    /** Vuelve a leer su parte de config.yml. Se llama con la config ya recargada del disco. */
    void reload();

    /** Módulo que solo sabe recargarse; sirve para envolver las clases que ya existían. */
    static Module of(String name, Runnable reload) {
        return new Module() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public void reload() {
                reload.run();
            }
        };
    }
}
