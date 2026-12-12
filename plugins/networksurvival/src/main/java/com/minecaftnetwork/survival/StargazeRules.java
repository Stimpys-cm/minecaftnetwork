package com.minecaftnetwork.survival;

/** T7.2: reglas puras de la lluvia de estrellas del Observatorio. */
final class StargazeRules {

    private StargazeRules() {}

    /** ¿Mira el cielo? Cabeza hacia arriba (pitch negativo en Minecraft) y nada encima. */
    static boolean gazing(float pitch, int playerY, int highestBlockY, double minUpPitch) {
        return pitch <= -Math.abs(minUpPitch) && playerY >= highestBlockY;
    }

    /**
     * Polvo por mirar: cada {@code every} revisiones mirando, 1 de polvo, hasta {@code max} por evento.
     *
     * @param looks revisiones mirando, contando esta
     * @param given polvo ya dado en este evento
     */
    static boolean reward(int looks, int given, int every, int max) {
        return every > 0 && looks > 0 && looks % every == 0 && given < max;
    }
}
