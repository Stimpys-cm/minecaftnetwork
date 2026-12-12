package com.minecaftnetwork.survival;

import java.util.Locale;
import java.util.Set;

/** Elección pura del proveedor de modelos (T4.1): lo pedido en config si está disponible; si no, vanilla. */
final class ModelSelect {

    static final String BETTERMODEL = "bettermodel";
    static final String MODELENGINE = "modelengine";
    static final String VANILLA = "vanilla";

    private ModelSelect() {}

    /**
     * @param wanted    modelos.proveedor del config (null o desconocido = bettermodel, el de por defecto)
     * @param available proveedores que de verdad funcionan ahora (plugin instalado y API encontrada)
     */
    static String choose(String wanted, Set<String> available) {
        String w = wanted == null ? BETTERMODEL : wanted.trim().toLowerCase(Locale.ROOT);
        if (!w.equals(BETTERMODEL) && !w.equals(MODELENGINE) && !w.equals(VANILLA)) {
            w = BETTERMODEL;
        }
        return w.equals(VANILLA) || !available.contains(w) ? VANILLA : w;
    }
}
