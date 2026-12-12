package com.minecaftnetwork.survival;

/** Reglas puras del título en el chat (/titulo). Sin Bukkit. */
final class TitleRules {

    private TitleRules() {}

    /** ¿Cabe en el chat? (texto sin colores, no vacío, hasta max letras) */
    static boolean fits(String plain, int max) {
        return plain != null && !plain.isBlank() && plain.strip().length() <= max;
    }

    static int pages(int total, int per) {
        return Math.max(1, (total + per - 1) / per);
    }

    /** Página válida (0 si se pasa o es negativa). */
    static int page(int total, int page, int per) {
        return page < 0 || page >= pages(total, per) ? 0 : page;
    }
}
