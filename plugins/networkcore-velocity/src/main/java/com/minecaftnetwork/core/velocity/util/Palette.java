package com.minecaftnetwork.core.velocity.util;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Paleta de Botanic Network, igual en el proxy, el lobby y el Survival (en el Survival está en Botanic.java): los
 * colores básicos de MiniMessage se cambian por los de la marca antes de leer el texto, así que cualquier mensaje, también
 * de un config.json o config.yml anterior, sale con los mismos colores en toda la network. Bedrock muestra el color
 * básico más cercano. Las etiquetas {@code <cielo>}, {@code <dorado>}, {@code <crema>}, {@code <salvia>} y {@code <bosque>}
 * también se pueden usar directamente.
 */
public final class Palette {

    private static final Map<String, String> TAGS = new LinkedHashMap<>();

    static {
        TAGS.put("bosque", "#2E5E3A");
        TAGS.put("esmeralda", "#4A8B5C");
        TAGS.put("salvia", "#9CB89A");
        TAGS.put("crema", "#F5F0E6");
        TAGS.put("cielo", "#7EB8D4");
        TAGS.put("dorado", "#F4C430");
        TAGS.put("dark_green", "#2E5E3A");
        TAGS.put("green", "#4A8B5C");
        TAGS.put("gray", "#9CB89A");
        TAGS.put("grey", "#9CB89A");
        TAGS.put("white", "#F5F0E6");
        TAGS.put("gold", "#F4C430");
    }

    private static final Pattern TAG = Pattern.compile("<(/?)(" + String.join("|", TAGS.keySet()) + ")>");

    private Palette() {}

    /** Cambia {@code <green>} por {@code <color:#4A8B5C>} y {@code </green>} por {@code </color>}. */
    public static String apply(String text) {
        if (text == null || text.indexOf('<') < 0) {
            return text;
        }
        Matcher m = TAG.matcher(text);
        StringBuilder out = new StringBuilder(text.length() + 32);
        while (m.find()) {
            if (m.start() > 0 && text.charAt(m.start() - 1) == '\\') {
                m.appendReplacement(out, Matcher.quoteReplacement(m.group()));
                continue;
            }
            String repl = m.group(1).isEmpty() ? "<color:" + TAGS.get(m.group(2)) + ">" : "</color>";
            m.appendReplacement(out, Matcher.quoteReplacement(repl));
        }
        m.appendTail(out);
        return out.toString();
    }
}
